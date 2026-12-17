package com.osproject.fileshare.sched;

import com.osproject.fileshare.copy.ChunkCopier;
import com.osproject.fileshare.copy.CopyPlan;
import com.osproject.fileshare.copy.FileTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Runs copy jobs the way an OS runs processes on a single CPU.
 *
 * <p>One dispatcher thread ({@code scheduler-cpu}) is the CPU. On each dispatch it picks a
 * job according to the {@link SchedulingPolicy} and lets it copy one quantum of bytes.
 * When consecutive quanta belong to different jobs, that is a <em>context switch</em>: the
 * job's progress (current file, byte offset) is saved in its control block ({@link Job}),
 * and the next job's saved progress is restored.
 *
 * <p>The ready queue and every job's state are guarded by one lock, so the UI thread can
 * submit, cancel and read snapshots while the dispatcher runs. File I/O itself happens
 * outside the lock.
 */
public final class TransferScheduler implements AutoCloseable {

    public static final long DEFAULT_QUANTUM = 4L * 1024 * 1024;

    /** Process-control-block equivalent for one copy job. Guarded by {@link #lock}. */
    private static final class Job {
        final int id;
        final CopyPlan plan;
        final long submitNanos;
        long firstRunNanos = -1;
        SchedulingPolicy policy; // the policy in force when the job was first dispatched
        long finishNanos = -1;
        JobState state = JobState.QUEUED;
        boolean directoriesCreated;
        int fileIndex;
        long fileOffset;
        long copied;
        final List<String> failures = new ArrayList<>();
        boolean cancelRequested;

        Job(int id, CopyPlan plan, long submitNanos) {
            this.id = id;
            this.plan = plan;
            this.submitNanos = submitNanos;
        }

        long remaining() {
            return Math.max(0, plan.totalBytes() - copied);
        }

        boolean allFilesHandled() {
            return fileIndex >= plan.files().size();
        }
    }

    private final long quantumBytes;
    private final Consumer<JobSnapshot> listener;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final List<Job> jobs = new ArrayList<>();
    private final Deque<Job> ready = new ArrayDeque<>();
    private final List<Integer> completionOrder = new ArrayList<>();
    private final List<Integer> dispatchLog = new ArrayList<>();
    private SchedulingPolicy policy;
    private Job current;    // non-preemptive policies: the job that keeps the CPU
    private Job executing;  // the job whose quantum is running right now (outside the lock)
    private int contextSwitches;
    private boolean paused = true;
    private boolean closed;
    private Thread cpu;

    public TransferScheduler(SchedulingPolicy policy, long quantumBytes, Consumer<JobSnapshot> listener) {
        if (quantumBytes <= 0) throw new IllegalArgumentException("quantum must be positive");
        this.policy = policy;
        this.quantumBytes = quantumBytes;
        this.listener = listener;
    }

    /**
     * Adds a job to the ready queue and returns its id (1, 2, 3, ...).
     *
     * @throws IllegalArgumentException if the job would write where a queued or running job writes
     */
    public int submit(CopyPlan plan) {
        JobSnapshot snap;
        lock.lock();
        try {
            if (closed) throw new IllegalStateException("scheduler is closed");
            Optional<String> conflict = conflictLocked(plan);
            if (conflict.isPresent()) throw new IllegalArgumentException(conflict.get());
            Job job = new Job(jobs.size() + 1, plan, System.nanoTime());
            jobs.add(job);
            ready.addLast(job);
            changed.signalAll();
            snap = snapshot(job);
        } finally {
            lock.unlock();
        }
        notifyListener(snap);
        return snap.id();
    }

    /**
     * Why {@code plan} cannot be queued now, if it cannot. Refused: writing where an active job
     * writes (the jobs would overwrite each other's files), writing where an active job reads
     * (its copies would mix old and new content), and reading where an active job writes.
     * Folders are compared by their canonical keys, so junction and short-name aliases count.
     */
    public Optional<String> conflictWith(CopyPlan plan) {
        lock.lock();
        try {
            return conflictLocked(plan);
        } finally {
            lock.unlock();
        }
    }

    private Optional<String> conflictLocked(CopyPlan plan) {
        for (Job job : jobs) {
            if (job.state != JobState.QUEUED && job.state != JobState.RUNNING) continue;
            CopyPlan active = job.plan;
            if (overlap(plan.targetKey(), active.targetKey())) {
                return Optional.of("Job " + job.id + " is already copying into " + active.targetRoot()
                        + ". Wait for it to finish.");
            }
            if (overlap(plan.targetKey(), active.sourceKey())) {
                return Optional.of("Job " + job.id + " is reading from " + active.source()
                        + ". Wait for it to finish before writing there.");
            }
            if (overlap(plan.sourceKey(), active.targetKey())) {
                return Optional.of("Job " + job.id + " is still writing " + active.targetRoot()
                        + ". Wait for it to finish before copying from there.");
            }
        }
        return Optional.empty();
    }

    private static boolean overlap(Path a, Path b) {
        return a.startsWith(b) || b.startsWith(a);
    }

    /** Starts (or resumes) dispatching. The scheduler is created paused. */
    public void start() {
        lock.lock();
        try {
            if (closed) return;
            paused = false;
            if (cpu == null) {
                cpu = new Thread(this::dispatchLoop, "scheduler-cpu");
                cpu.setDaemon(true);
                cpu.start();
            }
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** Stops dispatching after the quantum that is running now. */
    public void pause() {
        lock.lock();
        try {
            paused = true;
        } finally {
            lock.unlock();
        }
    }

    /** Takes effect from the next pick; a job already holding the CPU under FCFS/SJF keeps it. */
    public void setPolicy(SchedulingPolicy p) {
        lock.lock();
        try {
            policy = p;
        } finally {
            lock.unlock();
        }
    }

    public SchedulingPolicy policy() {
        lock.lock();
        try {
            return policy;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Cancels a job. A job that is not on the CPU right now is cancelled at once; the job
     * that is copying stops at the end of its current quantum. Its partial file is deleted.
     */
    public void cancel(int jobId) {
        JobSnapshot snap = null;
        lock.lock();
        try {
            Job job = find(jobId);
            if (job == null || job.state == JobState.DONE || job.state == JobState.CANCELLED) return;
            if (job == executing) {
                job.cancelRequested = true;
            } else {
                ready.remove(job);
                if (current == job) current = null;
                finishCancelled(job);
                changed.signalAll();
                snap = snapshot(job);
            }
        } finally {
            lock.unlock();
        }
        if (snap != null) notifyListener(snap);
    }

    public List<JobSnapshot> jobs() {
        lock.lock();
        try {
            return jobs.stream().map(this::snapshot).toList();
        } finally {
            lock.unlock();
        }
    }

    public List<Integer> completionOrder() {
        lock.lock();
        try {
            return List.copyOf(completionOrder);
        } finally {
            lock.unlock();
        }
    }

    /** The job id of every quantum dispatched so far, in order. */
    public List<Integer> dispatchLog() {
        lock.lock();
        try {
            return List.copyOf(dispatchLog);
        } finally {
            lock.unlock();
        }
    }

    /** How many times the CPU moved from one job to a different one. */
    public int contextSwitches() {
        lock.lock();
        try {
            return contextSwitches;
        } finally {
            lock.unlock();
        }
    }

    /** Waits until no job is queued or running; false if that did not happen in time. */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        long nanos = timeout.toNanos();
        lock.lock();
        try {
            while (current != null || executing != null || !ready.isEmpty()) {
                if (nanos <= 0) return false;
                nanos = changed.awaitNanos(nanos);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Stops the dispatcher; unfinished jobs are cancelled and their partial files deleted. */
    @Override
    public void close() {
        Thread t;
        lock.lock();
        try {
            if (closed) return;
            closed = true;
            changed.signalAll();
            t = cpu;
        } finally {
            lock.unlock();
        }
        if (t != null) {
            try {
                t.join(TimeUnit.SECONDS.toMillis(10));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lock.lock();
        try {
            for (Job job : jobs) {
                if (job.state == JobState.QUEUED || job.state == JobState.RUNNING) finishCancelled(job);
            }
            ready.clear();
            current = null;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    // ---------------------------------------------------------------- dispatcher

    private void dispatchLoop() {
        while (true) {
            Job job;
            QuantumState work;
            lock.lock();
            try {
                while (!closed && (paused || (current == null && ready.isEmpty()))) {
                    changed.awaitUninterruptibly();
                }
                if (closed) return;
                job = pick();
                if (!dispatchLog.isEmpty() && dispatchLog.get(dispatchLog.size() - 1) != job.id) {
                    contextSwitches++;
                }
                dispatchLog.add(job.id);
                if (job.firstRunNanos < 0) {
                    job.firstRunNanos = System.nanoTime();
                    job.policy = policy;
                }
                job.state = JobState.RUNNING;
                executing = job;
                work = new QuantumState(job); // restore the job's saved context
            } finally {
                lock.unlock();
            }

            try {
                runQuantum(job.plan, work);
            } catch (RuntimeException e) {
                // Never let one bad job kill the CPU thread: fail the rest of this job instead.
                work.failures.add("Internal error: " + e);
                work.fileIndex = job.plan.files().size();
            }

            JobSnapshot snap;
            lock.lock();
            try {
                work.saveTo(job); // save the job's context
                executing = null;
                if (job.cancelRequested) {
                    finishCancelled(job);
                } else if (job.allFilesHandled()) {
                    job.state = JobState.DONE;
                    job.finishNanos = System.nanoTime();
                    completionOrder.add(job.id);
                    if (current == job) current = null;
                } else if (policy == SchedulingPolicy.ROUND_ROBIN) {
                    current = null;
                    job.state = JobState.QUEUED; // preempted: back to the ready queue
                    ready.addLast(job);
                } else {
                    current = job;
                }
                if (job.state != JobState.RUNNING && current == job) current = null;
                changed.signalAll();
                snap = snapshot(job);
            } finally {
                lock.unlock();
            }
            notifyListener(snap);
        }
    }

    /** Chooses the next job. Caller holds the lock and has checked that one exists. */
    private Job pick() {
        if (current != null) return current;
        if (policy == SchedulingPolicy.SJF) {
            Job shortest = ready.stream()
                    .min(Comparator.comparingLong(Job::remaining).thenComparingInt(j -> j.id))
                    .orElseThrow();
            ready.remove(shortest);
            return shortest;
        }
        if (policy == SchedulingPolicy.FCFS) {
            // Earliest arrival, even if Round Robin rotated the queue before the policy changed.
            Job earliest = ready.stream().min(Comparator.comparingInt(j -> j.id)).orElseThrow();
            ready.remove(earliest);
            return earliest;
        }
        return ready.pollFirst();
    }

    /** Copies at most one quantum of bytes for a job, crossing file boundaries. Runs without the lock. */
    private void runQuantum(CopyPlan plan, QuantumState w) {
        if (!w.directoriesCreated) {
            for (Path dir : plan.directories()) {
                try {
                    Files.createDirectories(dir);
                } catch (IOException | RuntimeException e) {
                    w.failures.add(dir + ": " + e);
                }
            }
            w.directoriesCreated = true;
        }
        long budget = quantumBytes;
        List<FileTask> files = plan.files();
        while (budget > 0 && w.fileIndex < files.size()) {
            FileTask t = files.get(w.fileIndex);
            try {
                long n = ChunkCopier.copyChunk(t, w.fileOffset, budget);
                w.fileOffset += n;
                w.copied += n;
                budget -= n;
                // Done at end of file. Reaching the planned size is not enough: the file may
                // have grown since planning, so check its current size before finishing.
                boolean ended = n == 0
                        || (w.fileOffset >= t.size() && Files.size(t.source()) <= w.fileOffset);
                if (ended) {
                    if (w.fileOffset < t.size()) {
                        // The source ended early (it shrank or was truncated since planning).
                        w.copied += t.size() - w.fileOffset;
                    }
                    ChunkCopier.finish(t);
                    w.nextFile();
                }
            } catch (IOException | RuntimeException e) {
                ChunkCopier.abort(t);
                w.failures.add(t.source() + ": " + e);
                w.copied += Math.max(0, t.size() - w.fileOffset); // count the file as handled for progress
                w.nextFile();
            }
        }
    }

    /** Working copy of a job's context while its quantum runs outside the lock. */
    private static final class QuantumState {
        boolean directoriesCreated;
        int fileIndex;
        long fileOffset;
        long copied;
        final List<String> failures = new ArrayList<>();

        QuantumState(Job job) {
            directoriesCreated = job.directoriesCreated;
            fileIndex = job.fileIndex;
            fileOffset = job.fileOffset;
            copied = job.copied;
        }

        void nextFile() {
            fileIndex++;
            fileOffset = 0;
        }

        void saveTo(Job job) {
            job.directoriesCreated = directoriesCreated;
            job.fileIndex = fileIndex;
            job.fileOffset = fileOffset;
            job.copied = copied;
            job.failures.addAll(failures);
        }
    }

    // ---------------------------------------------------------------- helpers (lock held)

    private void finishCancelled(Job job) {
        if (!job.allFilesHandled()) ChunkCopier.abort(job.plan.files().get(job.fileIndex));
        job.state = JobState.CANCELLED;
        job.finishNanos = System.nanoTime();
    }

    private Job find(int id) {
        return id >= 1 && id <= jobs.size() ? jobs.get(id - 1) : null;
    }

    private JobSnapshot snapshot(Job j) {
        long now = System.nanoTime();
        long waiting = (j.firstRunNanos >= 0 ? j.firstRunNanos : (j.finishNanos >= 0 ? j.finishNanos : now)) - j.submitNanos;
        long turnaround = (j.finishNanos >= 0 ? j.finishNanos : now) - j.submitNanos;
        return new JobSnapshot(j.id, j.plan.source(), j.plan.targetRoot(), j.plan.totalBytes(), j.copied,
                j.state, j.failures, waiting / 1_000_000, turnaround / 1_000_000, j.policy);
    }

    private void notifyListener(JobSnapshot snap) {
        try {
            listener.accept(snap);
        } catch (RuntimeException e) {
            System.getLogger(TransferScheduler.class.getName())
                    .log(System.Logger.Level.WARNING, "Job listener failed", e);
        }
    }
}

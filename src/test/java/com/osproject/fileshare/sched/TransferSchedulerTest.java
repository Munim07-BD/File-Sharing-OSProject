package com.osproject.fileshare.sched;

import com.osproject.fileshare.copy.ChunkCopier;
import com.osproject.fileshare.copy.ConflictPolicy;
import com.osproject.fileshare.copy.CopyPlan;
import com.osproject.fileshare.copy.CopyPlanner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TransferSchedulerTest {

    private static final long MIB = 1_048_576;

    @TempDir Path tmp;
    Path dst;
    TransferScheduler s;

    @BeforeEach void setUp() throws IOException {
        dst = Files.createDirectories(tmp.resolve("dst"));
    }

    @AfterEach void tearDown() {
        if (s != null) s.close();
    }

    /** A source folder named {@code name} holding one file per given size. */
    private CopyPlan plan(String name, long... sizes) throws IOException {
        Path src = Files.createDirectories(tmp.resolve(name));
        for (int i = 0; i < sizes.length; i++) {
            Files.write(src.resolve("f" + i + ".bin"), new byte[(int) sizes[i]]);
        }
        return CopyPlanner.plan(src, dst, ConflictPolicy.SKIP);
    }

    private void runAB(SchedulingPolicy policy) throws Exception {
        s = new TransferScheduler(policy, MIB, snap -> {});
        assertEquals(1, s.submit(plan("a", 3 * MIB)));
        assertEquals(2, s.submit(plan("b", MIB)));
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
    }

    @Test void singleFileIsCopiedAcrossQuanta() throws Exception {
        byte[] data = new byte[(int) (3 * MIB + 123)];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 31);
        Path file = Files.write(Files.createDirectories(tmp.resolve("in")).resolve("movie.bin"), data);
        s = new TransferScheduler(SchedulingPolicy.ROUND_ROBIN, MIB, snap -> {});
        s.submit(CopyPlanner.plan(file, dst, ConflictPolicy.SKIP));
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertArrayEquals(data, Files.readAllBytes(dst.resolve("movie.bin")));
        assertEquals(JobState.DONE, s.jobs().get(0).state());
    }

    @Test void fileInsideFolderStillBeingWrittenIsRefused() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(plan("a", MIB)); // paused: job 1 will write dst\a
        Files.createDirectories(dst.resolve("a"));
        Path inside = Files.writeString(dst.resolve("a").resolve("f0.bin"), "partial");
        Path other = Files.createDirectories(tmp.resolve("other"));
        assertTrue(s.conflictWith(CopyPlanner.plan(inside, other, ConflictPolicy.SKIP)).isPresent());
    }

    @Test void fcfsFinishesInArrivalOrder() throws Exception {
        runAB(SchedulingPolicy.FCFS);
        assertEquals(List.of(1, 2), s.completionOrder());
        assertEquals(List.of(1, 1, 1, 2), s.dispatchLog());
        assertEquals(1, s.contextSwitches());
    }

    @Test void sjfFinishesSmallestFirst() throws Exception {
        runAB(SchedulingPolicy.SJF);
        assertEquals(List.of(2, 1), s.completionOrder());
        assertEquals(1, s.contextSwitches());
    }

    @Test void roundRobinInterleavesByQuantum() throws Exception {
        runAB(SchedulingPolicy.ROUND_ROBIN);
        assertEquals(List.of(1, 2, 1, 1), s.dispatchLog());
        assertEquals(List.of(2, 1), s.completionOrder());
        assertEquals(2, s.contextSwitches());
    }

    @Test void copiedFilesMatchSourcesAndJobsAreDone() throws Exception {
        runAB(SchedulingPolicy.ROUND_ROBIN);
        assertEquals(-1, Files.mismatch(tmp.resolve("a/f0.bin"), dst.resolve("a/f0.bin")));
        assertEquals(-1, Files.mismatch(tmp.resolve("b/f0.bin"), dst.resolve("b/f0.bin")));
        for (JobSnapshot j : s.jobs()) {
            assertEquals(JobState.DONE, j.state());
            assertEquals(j.totalBytes(), j.copiedBytes());
            assertTrue(j.failures().isEmpty());
        }
    }

    @Test void nothingRunsBeforeStart() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(plan("a", 1000));
        assertFalse(s.awaitIdle(Duration.ofMillis(200)));
        assertEquals(JobState.QUEUED, s.jobs().get(0).state());
        assertFalse(Files.exists(dst.resolve("a")));
    }

    @Test void vanishedFileIsReportedAndOthersCopied() throws Exception {
        CopyPlan p = plan("v", 100, 200, 300);
        Files.delete(tmp.resolve("v/f1.bin"));
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(p);
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        JobSnapshot j = s.jobs().get(0);
        assertEquals(JobState.DONE, j.state());
        assertEquals(1, j.failures().size());
        assertTrue(j.failures().get(0).contains("f1.bin"));
        assertEquals(-1, Files.mismatch(tmp.resolve("v/f0.bin"), dst.resolve("v/f0.bin")));
        assertEquals(-1, Files.mismatch(tmp.resolve("v/f2.bin"), dst.resolve("v/f2.bin")));
        assertNoPartFiles(dst.resolve("v"));
    }

    @Test void cancelledJobLeavesNoPartFiles() throws Exception {
        AtomicReference<TransferScheduler> ref = new AtomicReference<>();
        Consumer<JobSnapshot> cancelAfterFirstQuantum = snap -> {
            if (snap.state() == JobState.RUNNING && snap.copiedBytes() > 0) ref.get().cancel(snap.id());
        };
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, cancelAfterFirstQuantum);
        ref.set(s);
        s.submit(plan("c", 8 * MIB));
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertEquals(JobState.CANCELLED, s.jobs().get(0).state());
        assertFalse(Files.exists(dst.resolve("c/f0.bin")));
        assertNoPartFiles(dst.resolve("c"));
    }

    @Test void cancellingQueuedJobSkipsIt() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(plan("a", 1000));
        int b = s.submit(plan("b", 1000));
        s.cancel(b);
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertEquals(List.of(1), s.completionOrder());
        assertEquals(JobState.CANCELLED, s.jobs().get(1).state());
        assertFalse(Files.exists(dst.resolve("b/f0.bin")));
    }

    @Test void emptyFolderJobCompletes() throws Exception {
        Path src = Files.createDirectories(tmp.resolve("empty/inner"));
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(CopyPlanner.plan(src.getParent(), dst, ConflictPolicy.SKIP));
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertEquals(JobState.DONE, s.jobs().get(0).state());
        assertTrue(Files.isDirectory(dst.resolve("empty/inner")));
    }

    @Test void metricsAreConsistent() throws Exception {
        runAB(SchedulingPolicy.ROUND_ROBIN);
        for (JobSnapshot j : s.jobs()) {
            assertTrue(j.waitingMillis() >= 0, "waiting " + j);
            assertTrue(j.waitingMillis() <= j.turnaroundMillis(), "turnaround " + j);
        }
    }

    @Test void overlappingTargetIsRefusedWhileFirstJobIsActive() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.ROUND_ROBIN, MIB, snap -> {});
        CopyPlan p = plan("a", 8 * MIB);
        s.submit(p);
        assertTrue(s.conflictWith(p).isPresent());
        assertThrows(IllegalArgumentException.class, () -> s.submit(p));
        assertEquals(1, s.jobs().size());
    }

    @Test void targetInsideAnActiveTargetIsRefused() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(plan("a", 1000));
        Path inner = Files.createDirectories(dst.resolve("a"));
        Path other = Files.createDirectories(tmp.resolve("x"));
        Files.writeString(other.resolve("f.txt"), "x");
        CopyPlan nested = CopyPlanner.plan(other, inner, ConflictPolicy.SKIP); // targets dst/a/x
        assertTrue(s.conflictWith(nested).isPresent());
    }

    @Test void junctionAliasOfActiveTargetIsRefused() throws Exception {
        Path alias = tmp.resolve("dstLink");
        assumeTrue(com.osproject.fileshare.TestLinks.createLinkOrJunction(alias, dst), "cannot create links here");
        s = new TransferScheduler(SchedulingPolicy.ROUND_ROBIN, MIB, snap -> {});
        s.submit(plan("a", 8 * MIB));
        CopyPlan viaAlias = CopyPlanner.plan(tmp.resolve("a"), alias, ConflictPolicy.SKIP);
        assertTrue(s.conflictWith(viaAlias).isPresent());
    }

    @Test void writingIntoAnActiveSourceIsRefused() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(plan("a", 1000));                                  // reads tmp/a
        Path other = Files.createDirectories(tmp.resolve("x"));
        Files.writeString(other.resolve("f.txt"), "x");
        CopyPlan intoSource = CopyPlanner.plan(other, tmp.resolve("a"), ConflictPolicy.OVERWRITE); // writes tmp/a/x
        assertTrue(s.conflictWith(intoSource).isPresent());
    }

    @Test void readingFromAnActiveTargetIsRefused() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(plan("a", 1000));                                  // writes dst/a
        Path written = Files.createDirectories(dst.resolve("a"));
        Path elsewhere = Files.createDirectories(tmp.resolve("elsewhere"));
        CopyPlan fromTarget = CopyPlanner.plan(written, elsewhere, ConflictPolicy.SKIP);
        assertTrue(s.conflictWith(fromTarget).isPresent());
    }

    @Test void sameSourceToTwoDestinationsIsAllowed() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        CopyPlan first = plan("a", 1000);
        s.submit(first);
        Path second = Files.createDirectories(tmp.resolve("dst2"));
        assertTrue(s.conflictWith(CopyPlanner.plan(tmp.resolve("a"), second, ConflictPolicy.SKIP)).isEmpty());
    }

    @Test void jobRecordsThePolicyThatFirstDispatchedIt() throws Exception {
        AtomicReference<TransferScheduler> ref = new AtomicReference<>();
        s = new TransferScheduler(SchedulingPolicy.ROUND_ROBIN, MIB, snap -> {
            if (snap.id() == 1 && snap.copiedBytes() == MIB) ref.get().setPolicy(SchedulingPolicy.FCFS);
        });
        ref.set(s);
        s.submit(plan("a", 3 * MIB));
        s.submit(plan("b", MIB));
        assertNull(s.jobs().get(0).policy(), "not dispatched yet");
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertEquals(SchedulingPolicy.ROUND_ROBIN, s.jobs().get(0).policy());
        assertEquals(SchedulingPolicy.FCFS, s.jobs().get(1).policy());
    }

    @Test void sameTargetIsAllowedAfterFirstJobFinished() throws Exception {
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        CopyPlan p = plan("a", 1000);
        s.submit(p);
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertTrue(s.conflictWith(p).isEmpty());
        assertEquals(2, s.submit(p));
    }

    @Test void preemptedRoundRobinJobIsReadyNotRunning() throws Exception {
        List<JobSnapshot> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        s = new TransferScheduler(SchedulingPolicy.ROUND_ROBIN, MIB, seen::add);
        s.submit(plan("a", 3 * MIB));
        s.submit(plan("b", MIB));
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        JobSnapshot afterFirstQuantum = seen.stream()
                .filter(j -> j.id() == 1 && j.copiedBytes() == MIB).findFirst().orElseThrow();
        assertEquals(JobState.QUEUED, afterFirstQuantum.state());
    }

    @Test void fcfsAfterRoundRobinRunsEarliestJobFirst() throws Exception {
        AtomicReference<TransferScheduler> ref = new AtomicReference<>();
        s = new TransferScheduler(SchedulingPolicy.ROUND_ROBIN, MIB, snap -> {
            if (snap.id() == 1 && snap.copiedBytes() == MIB) ref.get().setPolicy(SchedulingPolicy.FCFS);
        });
        ref.set(s);
        s.submit(plan("a", 3 * MIB));
        s.submit(plan("b", MIB));
        s.submit(plan("c", MIB));
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertEquals(List.of(1, 2, 3), s.completionOrder());
    }

    @Test void sourceThatGrewAfterPlanningIsCopiedCompletely() throws Exception {
        CopyPlan p = plan("g", 10);
        byte[] grown = new byte[(int) (5 * MIB)];
        new java.util.Random(7).nextBytes(grown);
        Files.write(tmp.resolve("g/f0.bin"), grown);
        s = new TransferScheduler(SchedulingPolicy.FCFS, 4 * MIB, snap -> {});
        s.submit(p);
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertEquals(-1, Files.mismatch(tmp.resolve("g/f0.bin"), dst.resolve("g/f0.bin")));
    }

    @Test void unexpectedErrorInOneFileDoesNotStopTheScheduler() throws Exception {
        Path target = dst.resolve("bad");
        CopyPlan broken = new CopyPlan(tmp.resolve("bad"), target, List.of(target),
                List.of(new com.osproject.fileshare.copy.FileTask(null, target.resolve("x.bin"), 5)), 0, 5);
        s = new TransferScheduler(SchedulingPolicy.FCFS, MIB, snap -> {});
        s.submit(broken);
        s.submit(plan("ok", 1000));
        s.start();
        assertTrue(s.awaitIdle(Duration.ofSeconds(10)));
        assertEquals(1, s.jobs().get(0).failures().size());
        assertEquals(JobState.DONE, s.jobs().get(1).state());
        assertTrue(Files.exists(dst.resolve("ok/f0.bin")));
    }

    private static void assertNoPartFiles(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> files = Files.walk(dir)) {
            assertTrue(files.noneMatch(p -> p.toString().endsWith(ChunkCopier.PART_SUFFIX)));
        }
    }
}

# Java Class Responsibilities, Mapped to the CSE 323 Course Objectives

This document shows **which Java class implements which Operating System concept** from the CSE 323 course outline, and **how to demonstrate each one** in a live demo.

---

## 1. The app at a glance

```
            ┌──────────────── UI thread (Swing EDT) ────────────────┐
 user ───▶  │ MainWindow ── FolderPickerDialog ── SearchController   │
            └──────┬──────────────────────┬──────────────────────────┘
                   │ Share                │ every keystroke
                   ▼                      ▼
   ShareService → CopyValidator      SearchEngine ◀── FileIndex (+ LiveChanges)
               → CopyPlanner                ▲               ▲
                   │ CopyPlan               │               │
                   ▼                        │       IndexWatcher (OS file events)
   TransferScheduler  ("the CPU")     FileIndexBuilder (parallel drive crawl)
     ready queue + PCBs                     │
     FCFS / SJF / Round Robin         IndexStore (index cache on disk)
                   │ one quantum
                   ▼
   ChunkCopier (FileChannel.transferTo → .fileshare-part → atomic rename)
                   │
                   ▼
   MetricsLog (CSV: waiting, turnaround, context switches)
```

**The core idea:** each **copy job behaves like a process**. It waits in a **ready queue**. A single dispatcher thread acts as the **CPU** and gives it a **time slice (quantum)** of bytes, according to the **scheduling policy**. Moving from one job to another is a **context switch**: the job's progress is saved in its **control block** and later restored.

---

## 2. The threads (the app's concurrent "processes")

| Thread name | Created in | Job |
|---|---|---|
| Swing EDT | Java runtime | Draws the UI and handles clicks. It never does file I/O. |
| `scheduler-cpu` | `TransferScheduler.start()` | The single "CPU": runs one quantum of a copy job at a time |
| `index-builder` | `App.main()` | Loads the saved index, then starts the drive crawl |
| `index-crawler` (pool, one per CPU core) | `FileIndexBuilder.build()` | Crawl top-level folders in parallel |
| `index-watcher` | `IndexWatcher.start()` | Waits for file-created and file-deleted events from Windows |
| `picker-search` | `FolderPickerDialog` | Runs searches off the UI thread |
| ForkJoin common pool | `SearchEngine.search()` | Scans the index on all CPU cores (`parallel()` stream) |

---

## 3. Course objective → Java classes → how to demonstrate

### Objective 1: Basic construction and requirements of an OS

| OS idea | Java class | Where to look |
|---|---|---|
| Kernel-style layering (UI → services → scheduler → device I/O) | `App`, `MainWindow`, `ShareService`, `TransferScheduler`, `ChunkCopier` | See the diagram above |
| Process Control Block (PCB) | `TransferScheduler.Job` (private class) | Fields: `id`, `state`, `fileIndex`, `fileOffset`, `copied`, `firstRunNanos`, `finishNanos`, `policy` |
| Process table | `TransferScheduler.jobs` list | `jobs()` returns an immutable snapshot of each one (`JobSnapshot`) |
| File-system directory structure (tree) | `FileIndex` | Each entry stores its **parent id**; `pathOf(id)` walks up the tree, like inode → parent links |

**Demo:** open `TransferScheduler.java` and show the `Job` class. Explain that it is the PCB: it holds the job's state and its saved "program counter" (`fileIndex` + `fileOffset`).

---

### Objective 2: How the OS creates, manages, schedules and resolves conflicts between processes

This is the **main objective** of the project.

| OS idea | Java class / method | What it does |
|---|---|---|
| **Process creation** | `TransferScheduler.submit(CopyPlan)` | Creates a `Job` (PCB), state `QUEUED`, and adds it to the ready queue |
| **Process states** | `JobState` enum | `QUEUED` (Ready) → `RUNNING` → `DONE` or `CANCELLED` |
| **State transitions** | `TransferScheduler.dispatchLoop()` | Ready → Running at dispatch; Running → Ready when preempted (RR); Running → Done |
| **Ready queue** | `TransferScheduler.ready` (`ArrayDeque<Job>`) | Jobs waiting for the CPU |
| **Dispatcher / CPU** | `TransferScheduler.dispatchLoop()`, thread `scheduler-cpu` | Picks a job, runs one quantum, saves its context |
| **Scheduling policies** | `SchedulingPolicy` enum + `TransferScheduler.pick()` | `FCFS` (lowest id first), `SJF` (fewest remaining bytes, non-preemptive), `ROUND_ROBIN` (quantum, then back of the queue) |
| **Time quantum** | `TransferScheduler.DEFAULT_QUANTUM` = 4 MB | One "time slice" = up to 4 MB copied |
| **Context switch** | `QuantumState` (restore) and `QuantumState.saveTo(job)` (save) | Restores the job's file position before the quantum and saves it after |
| **Context switch counting** | `TransferScheduler.contextSwitches()`, `dispatchLog()` | Counts each time the CPU moves to a different job |
| **Preemption** | Round Robin branch in `dispatchLoop()` | After a quantum the job is set to `QUEUED` and goes to the back of the queue |
| **Process termination** | `cancel(jobId)`, `finishCancelled()` | Stops a job and deletes its partial file |
| **Scheduling metrics** | `JobSnapshot.waitingMillis()`, `turnaroundMillis()` | Waiting = first run − arrival; turnaround = finish − arrival |
| **Resolving conflicts (mutual exclusion)** | `TransferScheduler.lock` (`ReentrantLock`) + `changed` (`Condition`) | The ready queue and the PCBs are touched only while holding the lock. The CPU thread sleeps on the condition when the queue is empty. |
| **Resolving conflicts (resource conflict)** | `TransferScheduler.conflictWith(plan)` | Refuses a job that would write where another active job reads or writes, so two "processes" never corrupt the same files |
| **Starvation-free queue** | Round Robin, plus FCFS by id | Every job eventually gets the CPU |

**Demo:**
1. Tick **Pause queue**, share 3 folders of different sizes, choose **Round Robin**, then untick Pause.
2. Point at the table: jobs alternate **Running → Ready**, and the status bar shows **Context switches** going up.
3. Repeat with **SJF**: the smallest job finishes first, and average waiting time drops.
4. Click **Export metrics…** and show the CSV.
5. Try to share into a folder that a running job is writing to. The refusal message shows conflict resolution.

**Tests that prove it** (`mvn -o test -Dtest=TransferSchedulerTest`):

| Test | What it proves |
|---|---|
| `fcfsFinishesInArrivalOrder` | Completion order is `[1, 2]`, with 1 context switch |
| `sjfFinishesSmallestFirst` | Completion order is `[2, 1]` |
| `roundRobinInterleavesByQuantum` | Dispatch log is `[1, 2, 1, 1]`, with 2 context switches |
| `preemptedRoundRobinJobIsReadyNotRunning` | A preempted job goes back to the Ready state |
| `fcfsAfterRoundRobinRunsEarliestJobFirst` | Switching policy mid-run behaves correctly |
| `overlappingTargetIsRefusedWhileFirstJobIsActive`, `junctionAliasOfActiveTargetIsRefused` | Resource conflicts are prevented |
| `cancelledJobLeavesNoPartFiles` | Termination cleans up |
| `metricsAreConsistent` | 0 ≤ waiting ≤ turnaround |

---

### Objective 3: System-level communication between processes, through programming

| Communication scheme | Java class | Explanation |
|---|---|---|
| **Shared memory + lock** | `TransferScheduler` (`ReentrantLock`) | The UI thread and the CPU thread share the ready queue and PCBs; the lock gives mutual exclusion |
| **Condition variable (wait/signal)** | `TransferScheduler.changed` (`Condition`) | The CPU thread waits when there is no work; `submit()` / `start()` call `signalAll()`; `awaitIdle()` waits until the queue is empty |
| **Message passing (queue)** | `SearchController` → single-thread executor | Each keystroke posts a search "message"; results return to the UI with `SwingUtilities.invokeLater` |
| **Sequence numbers against stale messages** | `SearchController.queryChanged()` (`AtomicLong latest`) | An old search result ("s") can never overwrite a newer one ("sk") |
| **Lock-free shared data** | `LiveChanges` (`ConcurrentHashMap`, `AtomicLong`) | The watcher thread writes while search threads read at the same time |
| **Atomic publish (no torn reads)** | `App` (`AtomicReference<FileIndex>`) | A newly built index is swapped in with one atomic write; searches never see a half-built index |
| **Asynchronous OS events** | `IndexWatcher` (`WatchService`) | The OS kernel notifies the app when files are created or deleted, so nothing is polled |
| **Producer / consumer** | `IndexWatcher` (producer) → `LiveChanges` → `SearchEngine` (consumer) | File events flow into search results without a restart |

> **Note for the viva:** these are threads inside one process, so they communicate through shared memory, locks, condition variables and queues. This is the same model as POSIX threads (`pthread_mutex`, `pthread_cond`). The OS-to-app channel (`WatchService`) is real kernel-level event notification.

**Demo:**
1. While the app is open, create a new folder in Windows Explorer.
2. Search for it in the picker: it appears without restarting. That shows OS events delivered through the watcher thread.
3. Type quickly in the picker (`s`, `sk`, `ska`). The results always match the last text typed.

**Tests:** `IndexWatcherTest.createdFileIsReported`, `deletedFileIsReported`; `SearchControllerTest.staleResultIsDropped`; `LiveChangesTest.clearBeforeKeepsLaterChanges`.

---

### Objective 4: Memory management (main memory and secondary storage; user and system level)

| Memory idea | Java class | Explanation |
|---|---|---|
| **Compact in-memory structure** | `FileIndex` | Over a million files are stored as **parallel arrays** (`String[] names`, `int[] parents`, `BitSet directories`) instead of one object per file, and full paths are rebuilt only when needed. This saves memory. |
| **Bounded memory in search** | `SearchEngine.Top` (bounded `PriorityQueue`) | Each CPU core keeps only its best 1,000 matches, so a query matching a million files never holds a million results |
| **Memory-mapped I/O / no heap buffer** | `ChunkCopier.copyChunk()` → `FileChannel.transferTo` | Data does not pass through a buffer in the Java heap (on Windows the JDK uses a memory-mapped transfer) |
| **Buffer size effect** | `Benchmarks.benchCopy()` | Compares `transferTo` with 4 KB, 64 KB and 1 MB user-space buffers |
| **Secondary storage cache** | `IndexStore` | The index is saved to disk (`index.bin`) and loaded at start, much like paging data back in |
| **Protection against huge allocations** | `IndexStore.MAX_ENTRIES` | A damaged file cannot make the app allocate unbounded memory |
| **Safe write-then-rename** | `IndexStore.save()`, `ChunkCopier.finish()` | Data is written to a temporary file, then atomically renamed, so a crash never leaves a half-written file |

**Demo:**
1. Show `FileIndex.java` and explain the parallel arrays and `pathOf()`.
2. Run the benchmark and show `bench-copy.csv`: 4 KB buffers are slower than 64 KB and 1 MB buffers.

---

### Objective 5: Peripheral (storage device) management

| Device idea | Java class | Explanation |
|---|---|---|
| **Discovering devices (drives)** | `FileIndexBuilder.localDrives()` | Lists the readable drive roots (`C:\`, `D:\`, …) |
| **Reading the file system** | `FileIndexBuilder.build()` / `crawl()` | Walks each drive's directory tree with `Files.walkFileTree`, in parallel |
| **Junctions and links** | `FileIndexBuilder`, `CopyPlanner` | NTFS junctions and symbolic links are recorded but never followed, which avoids infinite loops (`Application Data` → itself) |
| **Device-level free space** | `ShareService.usableSpace()` → `FileStore.getUsableSpace()` | Asks the OS how much space is free on the destination drive |
| **Reserving device capacity** | `MainWindow.reservedBytesOnDriveOf()` + `ShareService.prepare(..., reservedBytes)` | Space still needed by queued jobs is not counted as free |
| **Chunked device I/O** | `ChunkCopier.copyChunk()` | Copies one byte range at a time, so I/O can be interleaved between jobs |
| **Device change notifications** | `IndexWatcher` | Windows `ReadDirectoryChangesW` (through `WatchService`, recursive) reports changes on the drive |
| **Handling device errors** | `TransferScheduler.runQuantum()` | A locked, missing or unreadable file is recorded as a failure, and the rest of the job continues |

**Demo:**
1. Try to share a large folder to a nearly full drive, such as a USB stick: the app shows "Not enough space: need X MB, Y MB free."
2. Delete one source file while a job is queued: the job finishes and lists that one file as failed.

**Tests:** `CopyValidatorTest.checkSpaceRejectsWhenTooSmall`, `ShareServiceTest.bytesReservedByQueuedJobsAreNotFree`, `FileIndexBuilderTest.doesNotDescendIntoLinks`, `TransferSchedulerTest.vanishedFileIsReportedAndOthersCopied`.

---

### Objective 6: OS management of privacy and security

| Protection idea | Java class | Explanation |
|---|---|---|
| **Access control respected** | `FileIndexBuilder.crawl()` (`visitFileFailed` → continue) | Folders the user may not read (access denied) are skipped, never forced |
| **System folders excluded** | `FileIndexBuilder.DEFAULT_EXCLUDED` | `$Recycle.Bin`, `System Volume Information` and `$WinREAgent` are not indexed |
| **Source is never modified** | `CopyValidator.validate()` | Refuses destinations inside the source or containing it, so a copy can never write into its own source |
| **Integrity of copies** | `ChunkCopier` (`.fileshare-part` + atomic rename) | A real file name appears only when the copy is complete |
| **Isolation between jobs** | `TransferScheduler.conflictWith()` | Compares canonical (`toRealPath`) paths, so junction or short-name (`ASHIKU~1`) tricks cannot make two jobs overwrite each other |
| **Local only** | whole app | Nothing is sent over the network; the index stays in the user's own profile folder |

**Demo:** pick a folder as the source and its own subfolder (or parent) as the destination: the app shows a clear refusal message.

**Tests:** `CopyValidatorTest.rejectsDestinationInsideSource`, `rejectsParentOfSourceAsDestination`, `ChunkCopierTest.targetAbsentUntilFinish`.

> **Honest scope:** the app relies on Windows' own permission system (NTFS ACLs). It does not add user accounts or encryption.

---

### Objective 7: Compare a recent OS (e.g. Android) with the baseline OS

This objective is covered in the **report**, not in code. Use these mappings as the comparison:

| This project | Android equivalent | Point of comparison |
|---|---|---|
| `TransferScheduler` (FCFS/SJF/RR, one CPU thread) | Linux **CFS/EEVDF** scheduler; Android cgroups (foreground vs background) | Fair share by virtual runtime vs fixed quantum; priority by app importance |
| Copy job = process; `JobState` | Android activity/process lifecycle (foreground, visible, cached), killed by the low-memory killer | Android may kill background processes to free memory |
| `FileIndex` + `SearchEngine` | **MediaStore** content provider (indexed media database) | Central OS-managed index vs app-private index |
| `IndexWatcher` (`WatchService`) | `FileObserver` (Linux **inotify**) | Same idea: kernel file-change events |
| Access-denied folders skipped | **Scoped Storage** (Android 10+), runtime permissions | Android limits which files an app can see at all |
| `ChunkCopier` `transferTo` | Linux `sendfile` / `copy_file_range` | On Linux the copy can stay inside the kernel |
| Queue of copy jobs | **WorkManager** / `JobScheduler` | The OS schedules background work under battery and network constraints |

---

## 4. Course Outcomes (COs) → project evidence

| CO | What it asks | Evidence in this project |
|---|---|---|
| **CO1** (Evaluate, 70%) | Judge which OS constructs suit a resource-constrained system | `bench-sched.csv`: FCFS vs SJF vs RR (SJF has the lowest average waiting time; RR has the most context switches). `bench-index.csv`: speed-up from more threads. `bench-copy.csv`: buffer size vs speed. |
| **CO2** (Create, 20%; project demo and report) | Build a system that uses the OS's system-level API to talk to hardware, and analyze the data | NIO system calls: `FileChannel.transferTo`, `WatchService` (`ReadDirectoryChangesW`), `FileStore.getUsableSpace`, `Files.walkFileTree`, `toRealPath`. The data is in the CSV exports and benchmarks. |
| **CO3** (Analyze, 10%) | Compare with a current OS (Android) | Section 3, Objective 7 table, written up in the report |

---

## 5. Every class, one line each

### `com.osproject.fileshare`
| Class | Responsibility |
|---|---|
| `App` | Entry point. Shows the window, loads the saved index, starts the watcher, crawls drives in the background, and swaps in the new index atomically. |

### `index`: file system indexing
| Class | Responsibility |
|---|---|
| `FileIndex` | Immutable, compact snapshot of every file and folder (parallel arrays, parent ids); `pathOf(id)` rebuilds a path |
| `FileIndexBuilder` | Parallel crawler: one thread per CPU core, skips links and junctions, skips excluded system folders |
| `IndexStore` | Saves and loads the index to `index.bin` (write temp file, then atomic rename; corrupt files are ignored) |
| `IndexWatcher` | Listens for OS file-create and file-delete events on whole drives (thread `index-watcher`) |
| `LiveChanges` | Thread-safe record of files added or removed since the last crawl, with `mark()` / `clearBefore()` |

### `search`: instant search
| Class | Responsibility |
|---|---|
| `SearchEngine` | Case-insensitive, multi-word search across all cores; names starting with the query rank first; keeps only the best N |
| `SearchHit` | One result: path plus whether it is a folder |
| `SearchResult` | The hits, the total match count, and the time taken |

### `copy`: copying files
| Class | Responsibility |
|---|---|
| `ShareService` | What the Share button does: validate, then plan, then check free space (including space reserved by queued jobs) |
| `CopyValidator` | Rejects bad source/destination pairs, and builds the "not enough space" message |
| `CopyPlanner` | Walks the source and builds a `CopyPlan`: folders to create, files to copy, conflict handling (Skip, Overwrite, Keep both), canonical keys |
| `CopyPlan` | Everything one Share needs, plus canonical `sourceKey` / `targetKey` for conflict checks |
| `FileTask` | One file to copy: source, target, size |
| `ConflictPolicy` | `SKIP`, `OVERWRITE`, `KEEP_BOTH` |
| `ChunkCopier` | Copies one byte range with `transferTo` into a `.fileshare-part` file; `finish()` renames it; `abort()` deletes it |

### `sched`: CPU scheduling of copy jobs
| Class | Responsibility |
|---|---|
| `TransferScheduler` | The "CPU": ready queue, PCBs (`Job`), dispatcher thread, FCFS/SJF/RR, quantum, context switches, cancel, conflict checks |
| `SchedulingPolicy` | `FCFS`, `SJF`, `ROUND_ROBIN` |
| `JobState` | Process states: `QUEUED` (Ready), `RUNNING`, `DONE`, `CANCELLED` |
| `JobSnapshot` | Immutable view of a job: bytes, state, failures, waiting time, turnaround time, policy |

### `metrics` and `bench`: performance analysis
| Class | Responsibility |
|---|---|
| `MetricsLog` | Writes per-job metrics as CSV (waiting, turnaround, throughput, failures, context switches, policy) |
| `Benchmarks` | Generates the report data: index threads, copy method and buffer size, scheduling policies |

### `ui`: user interface
| Class | Responsibility |
|---|---|
| `MainWindow` | Source and destination fields, Share, the policy chooser, Pause queue, the jobs table, Cancel, Export metrics, the status bar |
| `FolderPickerDialog` | Search-as-you-type picker over the whole PC; only folders can be selected |
| `SearchController` | Runs searches in the background and delivers only the newest result |
| `IndexChangeWatch` | Tells the picker when a new index has been swapped in, so it re-runs the search once |

---

## 6. Suggested 5-minute demo order

1. **Start the app** (`java -jar target\file-share-1.0.jar`). Point at the status bar: parallel indexing (**Objectives 4 and 5**).
2. **Picker:** type `s`, then `sk`. Instant search with background threads and no stale results (**Objective 3**).
3. **Pause queue**, share 3 folders, choose **Round Robin**, unpause. Show Ready ↔ Running and the context-switch count (**Objective 2**).
4. Repeat with **SJF**, then **Export metrics** and compare waiting times (**CO1**).
5. Try a bad share (a destination inside the source) and see the refusal (**Objective 6**).
6. Create a folder in Explorer and find it in the picker straight away: OS events (**Objective 3**).
7. Show `bench-results\*.csv` and the Android comparison table (**CO2, CO3, Objective 7**).

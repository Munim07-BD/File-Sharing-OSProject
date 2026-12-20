# File Share: an OS-Scheduled File Copy and Search App

[![File Share demo video](https://img.youtube.com/vi/beBJKBiG8y0/maxresdefault.jpg)](https://www.youtube.com/watch?v=beBJKBiG8y0)

▶ **[Watch the demo video on YouTube](https://www.youtube.com/watch?v=beBJKBiG8y0)**

**Course:** CSE 323, Operating System Design (North South University)
**Assessment:** Term Project and Presentation (20%), assessed by Demonstration and Report
**Platform:** Windows 10/11, Java 21, Maven 3.9

---

## 1. What this project is

File Share is a Windows desktop app that **searches every file on the PC instantly** and **copies folders between drives**. It is built so that the main ideas of an operating system run in the app itself:

- **Each copy job behaves like a process.** It has a control block (PCB), moves through process states, and waits in a **ready queue**.
- **A single dispatcher thread plays the CPU.** It gives each job a **time slice (quantum) of 4 MB** under the chosen policy: **FCFS**, **SJF** or **Round Robin**.
- **Moving from one job to another is a context switch.** The job's position (which file, which byte) is saved in its PCB and restored on its next turn. The app counts every switch.
- **Real operating-system interfaces** do the work: kernel file-change events, zero-copy file transfer, drive free-space queries, and a multi-threaded drive crawl.
- **Every job is measured.** Waiting time, turnaround time, throughput and context switches are exported to CSV for the report.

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

---

## 2. How the project meets the Course Outcomes (COs)

| CO | Weight | What the course asks | Evidence in this project |
|---|---|---|---|
| **CO1** (Evaluate) | 70% | Solve problems and judge which OS constructs (process or memory management) suit a resource-constrained system | The same workload is run under FCFS, SJF and Round Robin and compared on waiting time, turnaround time and context switches (`bench-sched.csv`). Thread count and copy buffer size are benchmarked against speed (`bench-index.csv`, `bench-copy.csv`). Section 6 shows how to read these results. |
| **CO2** (Create) | 20% | Design a system that communicates with hardware through the OS's system-level API, and analyze the data points. **Assessed by this project's demonstration and report.** | The app drives the storage hardware only through OS calls: `FileChannel.transferTo` (zero-copy transfer), `WatchService` (Windows `ReadDirectoryChangesW` events), `FileStore.getUsableSpace` (free space per drive), `Files.walkFileTree` (file-system traversal) and `toRealPath` (resolves junctions and short names). The data points come from **Export metrics…** and the benchmarks. |
| **CO3** (Analyze) | 10% | Compare OS design in a current platform (e.g. Android) with the theory | Section 7 maps each part of this app to its Android and Linux equivalent, ready for the report. |

---

## 3. How the project meets the Course Objectives

| # | Course objective | What the app does | Main classes |
|---|---|---|---|
| 1 | Basic construction and requirements of an OS | Layered design (UI → services → scheduler → device I/O). A PCB, a process table and a dispatcher. The file index is a parent-linked tree, like inodes. | `App`, `TransferScheduler`, `FileIndex` |
| 2 | How an OS creates, manages, schedules and resolves conflicts between processes | Job creation, the states `QUEUED` (Ready) → `RUNNING` → `DONE` / `CANCELLED`, a ready queue, FCFS / SJF / Round Robin, a 4 MB quantum, preemption, context switches, termination with clean-up, mutual exclusion on the ready queue, and refusal of jobs that would touch the same folders | `TransferScheduler`, `JobState`, `SchedulingPolicy`, `JobSnapshot` |
| 3 | System-level communication between processes, through programming | Shared memory guarded by a lock, a condition variable (wait/signal), a message queue between the UI and a search thread, sequence numbers that drop stale results, lock-free shared maps, atomic publishing of a new index, and producer/consumer for OS file events | `TransferScheduler`, `SearchController`, `LiveChanges`, `IndexWatcher`, `App` |
| 4 | Memory management in main memory and secondary storage | Over a million files are stored as compact parallel arrays instead of one object per file. Search memory is bounded (top 1,000 per core). Zero-copy transfer avoids heap buffers. The index is cached on disk and loaded at start, with a limit against huge allocations. | `FileIndex`, `SearchEngine`, `ChunkCopier`, `IndexStore` |
| 5 | Peripheral (storage device) management | Finds every drive, crawls them in parallel, never follows junctions or links (no infinite loops), checks free space while **reserving space for queued jobs**, copies in chunks, listens for device change events, and keeps going when one file is locked or missing | `FileIndexBuilder`, `ShareService`, `ChunkCopier`, `IndexWatcher` |
| 6 | OS management of privacy and security | Respects Windows access control (access-denied folders are skipped), excludes system folders, never writes into its own source, makes a file visible only when its copy is complete, isolates jobs by canonical path, and sends nothing over the network | `FileIndexBuilder`, `CopyValidator`, `ChunkCopier`, `TransferScheduler` |
| 7 | Compare a recent OS (Android) with the baseline OS | Covered in the report, using the mapping in Section 7 | — |

The full class-by-class map, with a demo for each objective, is in [CLASS_RESPONSIBILITIES.md](CLASS_RESPONSIBILITIES.md).

### Course summary topics

| Topic (from the course form) | Coverage | Where |
|---|---|---|
| Operating system structure | Yes | Layered design, Section 1 |
| Process state transition | Yes | `JobState`, `TransferScheduler.dispatchLoop()` |
| Context switching | Yes | `QuantumState` saves and restores a job's file position; `contextSwitches()` |
| Processor scheduling | Yes | FCFS, SJF (non-preemptive), Round Robin (4 MB quantum) |
| Mutual exclusion and monitors | Yes | `ReentrantLock` plus `Condition` around the ready queue: the monitor pattern |
| Asynchronism | Yes | OS file events arrive on their own thread; searches and crawls run in the background |
| Multi-processing | Yes | The drive crawl uses one thread per CPU core; search scans the index on all cores |
| Auxiliary storage management | Yes | Drive discovery, free-space checks and reservation, write-then-rename |
| Storage management (real memory) | Yes | Compact index, bounded search memory, zero-copy transfer |
| Computer systems performance | Yes | Per-job metrics CSV and three benchmarks |
| Security | Partly | Uses Windows permissions; adds no accounts or encryption |
| Interrupts | Partly | OS file-change events are delivered asynchronously. Preemption happens at the end of each quantum, not through a hardware timer interrupt. |
| Deadlocks | Partly | Jobs that would use the same folders are refused, so two jobs never compete for them. There is no Banker's algorithm or deadlock detector. |
| Virtual storage | No | Not simulated |
| Network | No | The app works only on the local PC |

---

## 4. How to run it

### What you need

| Tool | Version | Check with |
|---|---|---|
| Windows | 10 or 11 | — |
| Java (JDK) | 21 | `java -version` |
| Maven | 3.9 | `mvn -v` |

`mvn -v` must report **Java version: 21**. If it shows 17, set `JAVA_HOME` to your JDK 21 folder for this terminal, for example:

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-21.0.13.103-hotspot"
```

### Build and start

From the project folder:

```powershell
mvn package                          # builds the app and runs all 106 tests
java -jar target\file-share-1.0.jar  # starts the app
```

To build faster without the tests, use `mvn package -DskipTests`. You only need to build again after changing the code.

The **File Share — CSE 323** window opens. The status bar shows `Indexing… N items` while the first scan runs (a few minutes for a full C: drive), then `Index: N items · built in X s`. Later starts load the saved index straight away.

The step-by-step user guide is in [HOW_TO_RUN.md](HOW_TO_RUN.md).

---

## 5. Live demonstration (about 5 minutes)

| Step | What to do | What it shows |
|---|---|---|
| 1 | Start the app and point at the status bar | Parallel indexing on all cores (Objectives 4, 5) |
| 2 | Click **Search…** next to Source and type `s`, then `sk` | Instant search on background threads; an older result never replaces a newer one (Objective 3) |
| 3 | Tick **Pause queue**, share 3 folders of different sizes, choose **Round Robin**, untick Pause | Jobs alternate **Running ↔ Ready**; the context-switch count rises (Objective 2) |
| 4 | Repeat with **SJF**, then click **Export metrics…** | The smallest job finishes first and average waiting time drops (CO1) |
| 5 | Choose a destination inside the source folder | A clear refusal message (Objective 6) |
| 6 | Share into a folder that a running job is writing to | Refused: the two jobs would conflict (Objective 2, mutual exclusion) |
| 7 | Create a folder in File Explorer, then search for it | It appears without a restart: OS events reach the app (Objective 3) |
| 8 | Open `bench-results\*.csv` and the Android table | The data analysis and the comparison (CO2, CO3) |

---

## 6. Performance data for the report

### Per-job metrics

**Export metrics…** saves one row per job:

```
job_id,policy,total_bytes,waiting_ms,turnaround_ms,throughput_mb_s,files_failed,context_switches
```

| Metric | Meaning in this app |
|---|---|
| Waiting time | First time the job got the CPU − time it was submitted |
| Turnaround time | Time it finished − time it was submitted |
| Throughput | MB copied per second |
| Context switches | Times the CPU thread moved from one job to a different one |

### Benchmarks

```powershell
java -cp target\file-share-1.0.jar com.osproject.fileshare.bench.Benchmarks
```

This takes a few minutes and writes three files to `bench-results\`:

| File | What it compares | The question it answers (CO1) |
|---|---|---|
| `bench-sched.csv` | The same 5 jobs (64, 8, 256, 16 and 32 MB) under FCFS, SJF and Round Robin | Which policy gives the lowest average waiting time, and what Round Robin's fairness costs in context switches |
| `bench-index.csv` | Indexing your home folder with 1, 2, 4 and 8 threads | How much extra threads help, and where the disk becomes the limit |
| `bench-copy.csv` | `transferTo` against stream copies with 4 KB, 64 KB and 1 MB buffers | How buffer size affects speed, and the gain from avoiding a user-space buffer |

For a quicker run that indexes only one folder and uses a 64 MB test file:

```powershell
java -cp target\file-share-1.0.jar com.osproject.fileshare.bench.Benchmarks "$env:USERPROFILE\Desktop" 64
```

---

## 7. Comparison with Android and Linux (CO3)

| This project | Android / Linux equivalent | Point of comparison |
|---|---|---|
| `TransferScheduler`: FCFS, SJF, RR on one CPU thread | Linux **CFS / EEVDF**; Android cgroups (foreground vs background) | A fixed quantum here, against a fair share by virtual runtime; Android also ranks work by app importance |
| Copy job as a process; `JobState` | Android process lifecycle (foreground, visible, cached) and the low-memory killer | Android may kill background processes to free memory; this app never kills a job by itself |
| `FileIndex` + `SearchEngine` | **MediaStore** content provider | An OS-managed shared index, against an index private to this app |
| `IndexWatcher` (`WatchService`) | `FileObserver`, built on Linux **inotify** | The same idea: the kernel reports file changes |
| Access-denied folders are skipped | **Scoped Storage** (Android 10+) and runtime permissions | Android limits which files an app can see at all |
| `ChunkCopier` with `transferTo` | Linux `sendfile` / `copy_file_range` | On Linux the copy can stay entirely inside the kernel |
| Queue of copy jobs | **WorkManager** / `JobScheduler` | Android schedules background work around battery and network limits |

---

## 8. Tests

```powershell
mvn test
```

Expected: `Tests run: 106, Failures: 0, Errors: 0, Skipped: 0`. To run one area only, for example the scheduler: `mvn test -Dtest=TransferSchedulerTest`.

| Test | What it proves |
|---|---|
| `TransferSchedulerTest.fcfsFinishesInArrivalOrder` | FCFS completes jobs in arrival order |
| `TransferSchedulerTest.sjfFinishesSmallestFirst` | SJF runs the smallest job first |
| `TransferSchedulerTest.roundRobinInterleavesByQuantum` | Round Robin takes turns quantum by quantum and counts the context switches |
| `TransferSchedulerTest.preemptedRoundRobinJobIsReadyNotRunning` | A preempted job goes back to the Ready state |
| `TransferSchedulerTest.overlappingTargetIsRefusedWhileFirstJobIsActive` | Two jobs can never write to the same folders |
| `TransferSchedulerTest.cancelledJobLeavesNoPartFiles` | Terminating a job cleans up its partial files |
| `TransferSchedulerTest.metricsAreConsistent` | 0 ≤ waiting time ≤ turnaround time |
| `TransferSchedulerTest.vanishedFileIsReportedAndOthersCopied` | A missing file fails on its own; the rest of the job continues |
| `SearchControllerTest.staleResultIsDropped` | An older search result never overwrites a newer one |
| `IndexWatcherTest.createdFileIsReported` | OS file-creation events reach the app |
| `CopyValidatorTest.rejectsDestinationInsideSource` | A copy can never write into its own source |
| `CopyValidatorTest.checkSpaceRejectsWhenTooSmall` | A share is refused when the drive is too full |
| `ShareServiceTest.bytesReservedByQueuedJobsAreNotFree` | Space needed by queued jobs is not counted as free |
| `FileIndexBuilderTest.doesNotDescendIntoLinks` | The crawler never follows links or junctions |
| `ChunkCopierTest.targetAbsentUntilFinish` | A copied file appears only when it is complete |

---

## 9. Project structure

```
src/main/java/com/osproject/fileshare/
├── App.java          Entry point: window, index loading, watcher, background crawl
├── sched/            The "CPU": TransferScheduler, SchedulingPolicy, JobState, JobSnapshot
├── copy/             ShareService, CopyValidator, CopyPlanner, CopyPlan, ChunkCopier, ...
├── index/            FileIndex, FileIndexBuilder, IndexStore, IndexWatcher, LiveChanges
├── search/           SearchEngine, SearchHit, SearchResult
├── metrics/          MetricsLog (CSV export)
├── bench/            Benchmarks (report data)
└── ui/               MainWindow, FolderPickerDialog, SearchController, IndexChangeWatch
src/test/java/...     106 JUnit 5 tests, one test class per main class
```

### Where things are stored

| Path | What it is |
|---|---|
| `target\file-share-1.0.jar` | The built app |
| `%USERPROFILE%\.fileshare\index.bin` | The saved file index. Safe to delete; it is rebuilt on the next start. |
| `bench-results\` | Benchmark CSV files, and the charts in `charts\` (redraw them with `python tools/plot_benchmarks.py`) |
| `*.fileshare-part` | A file still being copied. It is renamed when complete and deleted if the job is cancelled. |

---

## 10. Scope and known limits

- **The scheduler runs copy jobs, not CPU programs.** A quantum is measured in bytes (4 MB), not milliseconds, and preemption happens at the end of each quantum rather than through a timer interrupt.
- **Jobs are threads' work inside one Java process**, not separate OS processes. They communicate through shared memory, locks and condition variables, the same model as POSIX threads (`pthread_mutex`, `pthread_cond`).
- **No deadlock avoidance algorithm** (such as Banker's), **no virtual memory simulation** and **no networking**.
- **Security relies on Windows' own permissions** (NTFS access control). The app adds no user accounts or encryption.

---

## References

1. A. Silberschatz, P. B. Galvin, G. Gagne, *Operating System Concepts*, 10th ed., Wiley.
2. A. S. Tanenbaum, A. S. Woodhull, *Operating Systems Design and Implementation*, 3rd ed., Prentice Hall.
3. G. B. Meike, *Inside the Android OS*, Addison-Wesley, 2018.
4. K. A. Robbins, S. Robbins, *UNIX Systems Programming: Communication, Concurrency and Threads*, 2nd ed., Prentice Hall, 2003.

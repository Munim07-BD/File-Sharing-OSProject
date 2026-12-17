# File Share & Instant Search Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Windows desktop app in Java where the user finds a source folder and a destination folder by instant search, as in the Everything desktop app, then clicks **Share** to copy the source folder into the destination. Copies are queued and run by an OS-style scheduler (FCFS / SJF / Round Robin), and the app records metrics for the CSE 323 report.

**Architecture:** A background crawler builds an in-memory index of every file and folder on all local drives. The index is saved to disk so the next start is instant, and kept fresh by the OS file-change watcher. Search scans the index in parallel on every keystroke. Each Share becomes a copy job. A single dispatcher thread (the "CPU") runs jobs in byte quanta according to the chosen scheduling policy, so policies, waiting time, turnaround time and context switches can be measured.

**Tech Stack:** Java 21, Maven 3.9, Swing + FlatLaf (look and feel), JUnit 5, Java NIO (`Files.walkFileTree`, `WatchService`, `FileChannel.transferTo`).

**Spec:** The "Requirements" section below (from the user, 2026-12-17) plus `PROJECT_OBJECTIVES.md` (course mapping).

## Requirements (from the user)

1. Java with a GUI.
2. **Pick source folder:** type `s` and every file and folder on the PC whose name relates to "s" appears; type `sk` and the list narrows to names matching "sk", across the whole PC, instantly, as in Everything. The user chooses a folder from the list.
3. **Pick destination folder:** the same search picker.
4. Click **Share** to copy the source folder into the destination folder.
5. The project must reflect CSE 323: process management, scheduling, context switching, mutual exclusion, storage management, and system-level APIs with measured data points (CO1–CO3).

## Global Constraints

- Java 21 (`maven.compiler.release` = 21), Maven 3.9; dependencies limited to `com.formdev:flatlaf:3.5.4` and `org.junit.jupiter:junit-jupiter:5.11.4` (test scope).
- Root package `com.osproject.fileshare`; the Maven project lives at the repo root `os_project/`.
- Primary platform: Windows 11 (tests that need Windows-only behaviour use `Assumptions.assumeTrue(isWindows())`).
- No file I/O or search work on the Swing Event Dispatch Thread. Background results are delivered with `SwingUtilities.invokeLater`.
- **Share copies and never moves:** source files are never modified or deleted.
- In-progress files are written as `<target>.fileshare-part` and renamed only when complete.
- Index cache file: `%USERPROFILE%\.fileshare\index.bin`.

## Review Focus

1. **Destination is the source or inside it** (e.g. copy `D:\Photos` into `D:\Photos\Backup`): the copy must be refused, or it recurses forever. Test: Task 5 `rejectsDestinationInsideSource`.
2. **A file is locked, in use, or vanishes mid-copy:** that file is reported and the rest of the job still copies. Test: Task 7 `vanishedFileIsReportedAndOthersCopied`.
3. **Junctions and link loops while indexing** (`C:\Users\X\Application Data` points back at itself): the crawler must finish and not loop. Test: Task 1 `doesNotDescendIntoLinks`.
4. **Typing fast in the picker:** a slow result for `s` must never overwrite the newer result for `sk`. Test: Task 9 `staleResultIsDropped`.
5. **Not enough free space on the destination drive:** refuse before copying anything. Test: Task 5 `checkSpaceRejectsWhenTooSmall`.

## OS Concept → Code (for the report)

| CSE 323 concept | Where it lives |
|---|---|
| Processor scheduling (FCFS, SJF, RR) | `sched/TransferScheduler` |
| Context switching (+ switch count / overhead) | `TransferScheduler.contextSwitches()`: job changes between quanta |
| Process states (Queued → Running → Done/Cancelled) | `sched/JobState` |
| Multi-threading, multiprocessing | Parallel crawl in `index/FileIndexBuilder`, parallel search in `search/SearchEngine` |
| Mutual exclusion / synchronization | Scheduler queue lock, atomic index swap, `LiveChanges` concurrent maps |
| Asynchronous events / interrupts | `index/IndexWatcher` (Windows `ReadDirectoryChangesW` via `WatchService`) |
| Auxiliary storage management | Directory walk, file attributes, `.part` files + atomic rename, free-space check |
| System-level API, zero-copy I/O | `FileChannel.transferTo` in `copy/ChunkCopier`; benchmarked in Task 11 |
| Performance analysis | `metrics/MetricsLog` CSV + `bench/Benchmarks` |

## File Structure

```
pom.xml
src/main/java/com/osproject/fileshare/
  App.java                          entry point: wiring, index load/rebuild, watcher
  index/FileIndex.java              immutable snapshot (names, parent ids, dir flags)
  index/FileIndexBuilder.java       parallel crawl of drives -> FileIndex
  index/IndexStore.java             save/load FileIndex to disk
  index/LiveChanges.java            files created/deleted since the last crawl
  index/IndexWatcher.java           WatchService -> LiveChanges
  search/SearchHit.java             record
  search/SearchResult.java          record
  search/SearchEngine.java          parallel, ranked, case-insensitive search
  copy/ConflictPolicy.java          enum
  copy/CopyValidator.java           source/destination/space checks
  copy/FileTask.java                record
  copy/CopyPlan.java                record
  copy/CopyPlanner.java             walks source -> CopyPlan
  copy/ChunkCopier.java             byte-range copy with transferTo
  sched/SchedulingPolicy.java       enum
  sched/JobState.java               enum
  sched/JobSnapshot.java            record
  sched/TransferScheduler.java      dispatcher "CPU"
  metrics/MetricsLog.java           CSV export
  ui/SearchController.java          debounce-free core: drops stale results
  ui/FolderPickerDialog.java        Everything-style picker
  ui/MainWindow.java                source/dest/share/jobs table
  bench/Benchmarks.java             report data generator
src/test/java/com/osproject/fileshare/   (mirrors main; one *Test per class)
```

---

### Task 1: Project skeleton + file index crawler

**Files:**
- Create: `pom.xml`, `.gitignore` (`target/`)
- Create: `src/main/java/com/osproject/fileshare/index/FileIndex.java`
- Create: `src/main/java/com/osproject/fileshare/index/FileIndexBuilder.java`
- Test: `src/test/java/com/osproject/fileshare/index/FileIndexBuilderTest.java`

**Interfaces:**
- Produces:
  - `FileIndex(String[] names, int[] parents, BitSet directories)` (invariant: `parents[i] == -1` for drive roots, otherwise `parents[i] < i`); `static final FileIndex EMPTY`; `int size()`; `String name(int id)`; `int parent(int id)`; `boolean isDirectory(int id)`; `Path pathOf(int id)`
  - `FileIndexBuilder(List<Path> roots, Set<String> excludedNames, int threads)`; `static final Set<String> DEFAULT_EXCLUDED = Set.of("$Recycle.Bin", "System Volume Information", "$WinREAgent")`; `FileIndex build(IntConsumer progress)`; `static List<Path> localDrives()`

- [ ] **Step 1: Create `pom.xml`** with groupId `com.osproject`, artifactId `file-share`, version `1.0`, release 21, the two dependencies from Global Constraints, `maven-surefire-plugin` 3.5.2, and `maven-shade-plugin` 3.6.0 with `Main-Class: com.osproject.fileshare.App`. Then run `git init` and commit `pom.xml` and `.gitignore`.

- [ ] **Step 2: Write the failing tests**

```java
@TempDir Path root;

@Test void buildsEntriesForEveryFileAndFolder() throws IOException {
    Files.createDirectories(root.resolve("alpha/empty"));
    Files.writeString(root.resolve("alpha/sky.txt"), "x");
    Files.writeString(root.resolve("beta.doc"), "x");
    FileIndex idx = new FileIndexBuilder(List.of(root), Set.of(), 2).build(n -> {});
    Set<Path> paths = IntStream.range(0, idx.size()).mapToObj(idx::pathOf).collect(toSet());
    assertEquals(Set.of(root, root.resolve("alpha"), root.resolve("alpha/empty"),
            root.resolve("alpha/sky.txt"), root.resolve("beta.doc")), paths);
    assertTrue(idx.isDirectory(indexOf(idx, "alpha")));
    assertFalse(idx.isDirectory(indexOf(idx, "beta.doc")));
}

@Test void parentsComeBeforeChildren() { /* same tree; for every i: idx.parent(i) < i */ }

@Test void skipsExcludedNames() {
    // root/$Recycle.Bin/x.txt exists; built with DEFAULT_EXCLUDED
    // assert no entry named "$Recycle.Bin" or "x.txt"
}

@Test void missingRootYieldsEmptyIndex() {
    assertEquals(0, new FileIndexBuilder(List.of(root.resolve("nope")), Set.of(), 1).build(n -> {}).size());
}

@Test void doesNotDescendIntoLinks() {
    // assumeTrue(link creation succeeds): Files.createSymbolicLink(root.resolve("loop"), root)
    // build finishes; entry "loop" is present; no path contains "loop" + separator + "loop"
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run: `mvn -q test -Dtest=FileIndexBuilderTest`
Expected: compilation FAIL, `FileIndexBuilder` not found.

- [ ] **Step 4: Implement `FileIndex` and `FileIndexBuilder`**

`pathOf` walks parents up to the root and joins the names. The crawl algorithm, which the tests do not determine:

```
for each root (skip if not readable): add root entry (name = root.toString(), parent -1)
  list root's direct children: files -> add directly;
  each child directory -> submit a task to a fixed pool of `threads` threads
task: Files.walkFileTree(dir, no FOLLOW_LINKS) into a local IndexChunk (names, parents
  relative to the chunk, dir bits) in pre-order;
  preVisitDirectory: excluded name -> SKIP_SUBTREE (not recorded);
                     attrs.isSymbolicLink() || attrs.isOther() (junction/reparse point) -> record, SKIP_SUBTREE
  visitFileFailed -> CONTINUE (access denied is normal on C:\)
merge chunks in submission order: offset = current size; chunk parent -1 -> root id, else parent + offset
call progress.accept(size) at most once per 10,000 entries
```

`localDrives()` = `FileSystems.getDefault().getRootDirectories()` filtered by `Files.isReadable`.

- [ ] **Step 5: Run tests to verify they pass**

Run: `mvn -q test -Dtest=FileIndexBuilderTest`
Expected: PASS (`doesNotDescendIntoLinks` may be skipped when Windows symlink permission is missing).

- [ ] **Step 6: Commit**: `git add -A && git commit -m "feat: parallel file index crawler"`

---

### Task 2: Index cache on disk

**Files:**
- Create: `src/main/java/com/osproject/fileshare/index/IndexStore.java`
- Test: `src/test/java/com/osproject/fileshare/index/IndexStoreTest.java`

**Interfaces:**
- Consumes: `FileIndex` (Task 1)
- Produces: `IndexStore(Path file)`; `static Path defaultFile()` returning `user.home/.fileshare/index.bin`; `void save(FileIndex) throws IOException`; `Optional<FileIndex> load()`

- [ ] **Step 1: Write the failing tests**: `roundTripKeepsEveryPath` (build from a temp tree, save, load, same `size()` and the same `pathOf(i)` for every i), `missingFileGivesEmpty`, `garbageFileGivesEmpty` (file contents `"garbage"`), and `truncatedFileGivesEmpty` (save, then cut the file to half its length). The last three assert `load().isEmpty()` and that nothing throws.
- [ ] **Step 2: Run to verify FAIL**: `mvn -q test -Dtest=IndexStoreTest`
- [ ] **Step 3: Implement.** Format: buffered `DataOutputStream` containing magic int `0x46534958`, version int `1`, count int, then per entry `writeUTF(name)`, `writeInt(parent)`, `writeBoolean(dir)`. `save` writes `index.bin.tmp`, then `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`, creating the parent directory first. `load` returns empty on any `IOException` or a wrong magic or version.
- [ ] **Step 4: Run to verify PASS**: `mvn -q test -Dtest=IndexStoreTest`
- [ ] **Step 5: Commit**: `git commit -am "feat: index cache"` (add new files first)

---

### Task 3: Search engine + live changes

**Files:**
- Create: `src/main/java/com/osproject/fileshare/index/LiveChanges.java`
- Create: `src/main/java/com/osproject/fileshare/search/SearchHit.java`, `SearchResult.java`, `SearchEngine.java`
- Test: `src/test/java/com/osproject/fileshare/search/SearchEngineTest.java`, `src/test/java/com/osproject/fileshare/index/LiveChangesTest.java`

**Interfaces:**
- Consumes: `FileIndex`, `FileIndexBuilder` (Task 1)
- Produces:
  - `LiveChanges`: `void added(Path p, boolean directory)`; `void removed(Path p)`; `Map<Path, Boolean> addedSnapshot()`; `Set<Path> removedSnapshot()`; `long mark()`; `void clearBefore(long mark)`. Adding a path un-removes it and removing a path un-adds it. Backed by `ConcurrentHashMap` with a sequence number per change.
  - `record SearchHit(Path path, boolean directory)`
  - `record SearchResult(List<SearchHit> hits, int totalMatches, long elapsedNanos)`
  - `SearchEngine(Supplier<FileIndex> index, LiveChanges changes)`; `SearchResult search(String query, boolean foldersOnly, int limit)`

**Matching rules:** trim the query, lowercase it with `Locale.ROOT`, and split it on whitespace into terms. A name matches when it contains every term, ignoring case. Rank 0 if the name starts with the first term, otherwise rank 1. Order by rank, then name length, then name ignoring case. A blank query returns an empty result with `totalMatches` 0. Removed paths are filtered out of hits, live-added paths are matched with the same rules, and hits are de-duplicated by path.

- [ ] **Step 1: Write the failing tests** (index built from a temp dir containing `sky.txt`, `disk.log`, `notes.txt` and a folder `Skype`):

```java
@Test void prefixMatchesComeFirst() {
    assertEquals(List.of("Skype", "sky.txt", "disk.log"), names(engine.search("sk", false, 100)));
}
@Test void matchingIgnoresCase() { assertEquals(names(engine.search("sk", false, 100)), names(engine.search("SK", false, 100))); }
@Test void allTermsMustMatch()   { assertEquals(List.of("sky.txt"), names(engine.search("sk txt", false, 100))); }
@Test void foldersOnlyFiltersFiles() { assertEquals(List.of("Skype"), names(engine.search("sk", true, 100))); }
@Test void limitCapsHitsButCountsAll() {
    SearchResult r = engine.search("sk", false, 1);
    assertEquals(1, r.hits().size()); assertEquals(3, r.totalMatches());
}
@Test void blankQueryReturnsNothing() { assertTrue(engine.search("   ", false, 100).hits().isEmpty()); }
@Test void liveAddedAppearsAndRemovedDisappears() {
    changes.added(root.resolve("skate.png"), false); changes.removed(root.resolve("sky.txt"));
    List<String> n = names(engine.search("sk", false, 100));
    assertTrue(n.contains("skate.png")); assertFalse(n.contains("sky.txt"));
}
```
`LiveChangesTest.clearBeforeKeepsLaterChanges`: `added(a)`; `long m = mark()`; `added(b)`; `clearBefore(m)`. Then `addedSnapshot()` has only `b`.

- [ ] **Step 2: Run to verify FAIL**: `mvn -q test -Dtest=SearchEngineTest,LiveChangesTest`
- [ ] **Step 3: Implement.** Scan ids with `IntStream.range(0, size).parallel()`, testing each name with `regionMatches(true, …)` and allocating no lowercase copy per entry. Each parallel chunk keeps its top `limit` in a bounded `PriorityQueue` and also counts every match; then the chunks are merged. Call `pathOf` only for the final hits.
- [ ] **Step 4: Run to verify PASS**
- [ ] **Step 5: Commit**: `feat: ranked parallel search with live changes`

---

### Task 4: Live index updates (OS file-change events)

**Files:**
- Create: `src/main/java/com/osproject/fileshare/index/IndexWatcher.java`
- Test: `src/test/java/com/osproject/fileshare/index/IndexWatcherTest.java`

**Interfaces:**
- Consumes: `LiveChanges` (Task 3)
- Produces: `IndexWatcher(List<Path> roots, LiveChanges changes) implements AutoCloseable`; `void start() throws IOException`; `void close()`

- [ ] **Step 1: Write the failing tests** (both `assumeTrue(isWindows())`): `createdFileIsReported` creates `root/new.txt` and polls `addedSnapshot()` for up to 5 s until it contains the path. `deletedFileIsReported` deletes an existing file and polls `removedSnapshot()` the same way.
- [ ] **Step 2: Run to verify FAIL**: `mvn -q test -Dtest=IndexWatcherTest`
- [ ] **Step 3: Implement.** Register each root with `ENTRY_CREATE`, `ENTRY_DELETE` and `com.sun.nio.file.ExtendedWatchEventModifier.FILE_TREE`, which gives recursive watching on Windows. Use one daemon thread named `index-watcher`. Resolve each event's context against its root; for a create, the directory flag is `Files.isDirectory`. Ignore `OVERFLOW`, because the next rebuild covers it. If a root throws `UnsupportedOperationException` or `IOException` at registration, log it and skip that root.
- [ ] **Step 4: Run to verify PASS**
- [ ] **Step 5: Commit**: `feat: live index updates via WatchService`

---

### Task 5: Copy validation + planning

**Files:**
- Create: `src/main/java/com/osproject/fileshare/copy/ConflictPolicy.java`, `CopyValidator.java`, `FileTask.java`, `CopyPlan.java`, `CopyPlanner.java`
- Test: `src/test/java/com/osproject/fileshare/copy/CopyValidatorTest.java`, `CopyPlannerTest.java`

**Interfaces:**
- Produces:
  - `enum ConflictPolicy { SKIP, OVERWRITE, KEEP_BOTH }`
  - `CopyValidator.validate(Path source, Path destinationRoot): List<String>` (empty means OK)
  - `CopyValidator.checkSpace(long requiredBytes, long usableBytes): Optional<String>`
  - `record FileTask(Path source, Path target, long size)`
  - `record CopyPlan(Path source, Path targetRoot, List<Path> directories, List<FileTask> files, int skipped, long totalBytes)`
  - `CopyPlanner.plan(Path source, Path destinationRoot, ConflictPolicy policy): CopyPlan throws IOException`, where `targetRoot = destinationRoot.resolve(source.getFileName())`

**Exact validator messages:** `"Source folder does not exist."`, `"Source must be a folder."`, `"Destination folder does not exist."`, `"Destination must be a folder."`, `"Pick a folder, not a whole drive."` (source has no file name), `"Source and destination are the same folder."`, `"Destination is inside the source folder."`. The last two compare `toRealPath()` values. The space message is `String.format("Not enough space: need %d MB, %d MB free.", ceilMB(required), usable / 1_048_576)`.

- [ ] **Step 1: Write the failing tests**
  - Validator: one test per message, including `rejectsDestinationInsideSource` (source `src`, destination `src/backup`); `validFoldersPass` (empty list); `sameFolderDifferentCaseIsSame` (assume Windows: `src` vs `SRC`); `checkSpaceRejectsWhenTooSmall` (`checkSpace(10_485_760, 1_048_576)` gives `"Not enough space: need 10 MB, 1 MB free."`); `checkSpaceAcceptsWhenEnough`.
  - Planner, with source `src/{a.txt (3 bytes), sub/b.txt (5 bytes), emptydir/}` and destination `dst`:

```java
@Test void plansDirectoriesFilesAndTotal() {
    CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.SKIP);
    assertEquals(dst.resolve("src"), p.targetRoot());
    assertTrue(p.directories().containsAll(List.of(dst.resolve("src"), dst.resolve("src/sub"), dst.resolve("src/emptydir"))));
    assertEquals(2, p.files().size()); assertEquals(8, p.totalBytes()); assertEquals(0, p.skipped());
}
@Test void skipLeavesExistingFileOut()      { /* dst/src/a.txt exists -> files 1, skipped 1, totalBytes 5 */ }
@Test void overwriteKeepsSameTarget()       { /* dst/src/a.txt exists -> a task targets dst/src/a.txt */ }
@Test void keepBothPicksNextFreeName()      { /* dst/src/a.txt and "a (1).txt" exist -> target "a (2).txt" */ }
@Test void keepBothWithoutExtension()       { /* README exists -> "README (1)" */ }
```
- [ ] **Step 2: Run to verify FAIL**: `mvn -q test -Dtest=CopyValidatorTest,CopyPlannerTest`
- [ ] **Step 3: Implement.** The planner uses `Files.walkFileTree` with no link following and lists directories in pre-order.
- [ ] **Step 4: Run to verify PASS**
- [ ] **Step 5: Commit**: `feat: copy validation and planning`

---

### Task 6: Chunked zero-copy file copier

**Files:**
- Create: `src/main/java/com/osproject/fileshare/copy/ChunkCopier.java`
- Test: `src/test/java/com/osproject/fileshare/copy/ChunkCopierTest.java`

**Interfaces:**
- Consumes: `FileTask` (Task 5)
- Produces: `static final String PART_SUFFIX = ".fileshare-part"`; `static Path partFile(FileTask t)`; `static long copyChunk(FileTask t, long offset, long maxBytes) throws IOException` (returns the bytes copied, 0 at end of file); `static void finish(FileTask t) throws IOException`; `static void abort(FileTask t)` (deletes the part file and ignores errors)

- [ ] **Step 1: Write the failing tests**: `copiesFileInChunks` writes 3,500,000 random bytes and calls `copyChunk` with `maxBytes` 1,048,576 until it returns 0. It asserts there were exactly 4 non-zero calls, then calls `finish` and checks `Files.mismatch(src, target) == -1` and that the part file no longer exists. Also: `zeroByteFileIsCreated`, `finishPreservesLastModifiedTime`, `targetAbsentUntilFinish` (after the first chunk the target does not exist and the part file does), and `abortDeletesPartFile`.
- [ ] **Step 2: Run to verify FAIL**: `mvn -q test -Dtest=ChunkCopierTest`
- [ ] **Step 3: Implement.** Write to `partFile`. Open it with `CREATE, WRITE`, plus `TRUNCATE_EXISTING` when `offset == 0`. Loop `FileChannel.transferTo(offset + done, remaining, target)` until `maxBytes` are copied or the source ends, because `transferTo` may copy fewer bytes than asked. `finish` runs `Files.move(part, target, REPLACE_EXISTING, ATOMIC_MOVE)` and then copies `lastModifiedTime` from the source.
- [ ] **Step 4: Run to verify PASS**
- [ ] **Step 5: Commit**: `feat: chunked transferTo copier`

---

### Task 7: Transfer scheduler (FCFS / SJF / Round Robin)

**Files:**
- Create: `src/main/java/com/osproject/fileshare/sched/SchedulingPolicy.java`, `JobState.java`, `JobSnapshot.java`, `TransferScheduler.java`
- Test: `src/test/java/com/osproject/fileshare/sched/TransferSchedulerTest.java`

**Interfaces:**
- Consumes: `CopyPlan`, `FileTask` (Task 5); `ChunkCopier` (Task 6)
- Produces:
  - `enum SchedulingPolicy { FCFS, SJF, ROUND_ROBIN }`
  - `enum JobState { QUEUED, RUNNING, DONE, CANCELLED }`
  - `record JobSnapshot(int id, Path source, Path targetRoot, long totalBytes, long copiedBytes, JobState state, List<String> failures, long waitingMillis, long turnaroundMillis)`
  - `TransferScheduler(SchedulingPolicy policy, long quantumBytes, Consumer<JobSnapshot> listener) implements AutoCloseable`; `static final long DEFAULT_QUANTUM = 4L * 1024 * 1024`; `int submit(CopyPlan plan)`; `void start()`; `void pause()`; `void setPolicy(SchedulingPolicy p)`; `void cancel(int jobId)`; `List<JobSnapshot> jobs()`; `List<Integer> completionOrder()`; `List<Integer> dispatchLog()`; `int contextSwitches()`; `boolean awaitIdle(Duration timeout) throws InterruptedException`

**Semantics** (the tests depend on these):
- It is constructed paused. `start()` launches one dispatcher thread, `scheduler-cpu`, which is the single "CPU". Job ids start at 1.
- Each dispatch runs **one quantum** of at most `quantumBytes` for the chosen job, crossing file boundaries within the job. `dispatchLog` gets one entry per quantum. `contextSwitches` counts adjacent `dispatchLog` entries that differ.
- **FCFS:** the current job keeps the CPU until it is done; the next job is the earliest submitted.
- **SJF (non-preemptive):** the current job keeps the CPU until it is done; the next job is the queued job with the smallest `totalBytes`.
- **ROUND_ROBIN:** after each quantum, the job goes to the tail of the queue.
- On a job's first dispatch, create every directory in its plan. When a file completes, call `ChunkCopier.finish`. If a file throws `IOException`, call `ChunkCopier.abort`, add `"<source path>: <message>"` to `failures`, and continue with the next file.
- `cancel` takes effect at the next quantum boundary: the current part file is aborted and the job becomes `CANCELLED`.
- `waitingMillis` = first dispatch − submit and `turnaroundMillis` = finish − submit, both measured with `System.nanoTime`.
- The queue is guarded by one lock, and snapshots are immutable. `listener` runs on the dispatcher thread after every quantum and every state change.

- [ ] **Step 1: Write the failing tests** (quantum 1,048,576; job A copies one 3 MiB file, job B one 1 MiB file; submit A then B, then `start()`, then `awaitIdle(10 s)`):

```java
@Test void fcfsFinishesInArrivalOrder() { assertEquals(List.of(1, 2), s.completionOrder()); assertEquals(1, s.contextSwitches()); }
@Test void sjfFinishesSmallestFirst()   { assertEquals(List.of(2, 1), s.completionOrder()); }
@Test void roundRobinInterleavesByQuantum() {
    assertEquals(List.of(1, 2, 1, 1), s.dispatchLog());
    assertEquals(List.of(2, 1), s.completionOrder());
    assertEquals(2, s.contextSwitches());
}
@Test void vanishedFileIsReportedAndOthersCopied() {
    // plan 3 small files, delete one source file before start()
    // job DONE, failures.size() == 1, the other 2 targets exist with equal content
}
@Test void cancelledJobLeavesNoPartFiles() {
    // one 8 MiB file; the listener calls cancel(1) after the first quantum
    // state CANCELLED; no file ending in PART_SUFFIX under targetRoot
}
@Test void metricsAreConsistent() { /* for every job: 0 <= waitingMillis <= turnaroundMillis */ }
```
- [ ] **Step 2: Run to verify FAIL**: `mvn -q test -Dtest=TransferSchedulerTest`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify PASS.** Run it 3 times; it must not flake.
- [ ] **Step 5: Commit**: `feat: transfer scheduler with FCFS/SJF/RR`

---

### Task 8: Metrics CSV export

**Files:**
- Create: `src/main/java/com/osproject/fileshare/metrics/MetricsLog.java`
- Test: `src/test/java/com/osproject/fileshare/metrics/MetricsLogTest.java`

**Interfaces:**
- Consumes: `JobSnapshot`, `SchedulingPolicy` (Task 7)
- Produces: `static void writeCsv(Path file, SchedulingPolicy policy, List<JobSnapshot> jobs, int contextSwitches) throws IOException`

- [ ] **Step 1: Write the failing test**: `writesHeaderAndOneRowPerJob`. The header is exactly `job_id,policy,total_bytes,waiting_ms,turnaround_ms,throughput_mb_s,files_failed,context_switches`. A job with 10,485,760 bytes, waiting 500 and turnaround 2500 gives the row `1,ROUND_ROBIN,10485760,500,2500,5.00,0,3`. Throughput = MB ÷ ((turnaround − waiting) / 1000), formatted `%.2f` with `Locale.ROOT`, and `0.00` when the running time is 0.
- [ ] **Step 2: Run to verify FAIL**, **Step 3: Implement**, **Step 4: Run to verify PASS**
- [ ] **Step 5: Commit**: `feat: metrics CSV`

---

### Task 9: Everything-style folder picker

**Files:**
- Create: `src/main/java/com/osproject/fileshare/ui/SearchController.java`, `FolderPickerDialog.java`
- Test: `src/test/java/com/osproject/fileshare/ui/SearchControllerTest.java`

**Interfaces:**
- Consumes: `SearchEngine`, `SearchResult`, `SearchHit` (Task 3)
- Produces:
  - `SearchController(SearchEngine engine, Executor executor, Consumer<SearchResult> onResult)`; `void queryChanged(String query, boolean foldersOnly)`. Every call bumps a sequence number. A finished search is delivered only if its sequence is still the latest. `onResult` runs on the executor thread.
  - `static Optional<Path> FolderPickerDialog.pick(Component parent, String title, SearchEngine engine, Supplier<String> indexStatus)`

- [ ] **Step 1: Write the failing test**

```java
@Test void staleResultIsDropped() {
    List<Runnable> queued = new ArrayList<>();
    List<SearchResult> got = new ArrayList<>();
    SearchController c = new SearchController(engine, queued::add, got::add);
    c.queryChanged("s", false); c.queryChanged("sk", false);
    queued.get(1).run(); queued.get(0).run();           // newer finishes first
    assertEquals(1, got.size());
    assertTrue(got.get(0).hits().stream().allMatch(h -> h.path().getFileName().toString().toLowerCase().contains("sk")));
}
```
- [ ] **Step 2: Run to verify FAIL**: `mvn -q test -Dtest=SearchControllerTest`
- [ ] **Step 3: Implement `SearchController`**, then the dialog:
  - A modal `JDialog` sized 900×560.
  - Top row: search field with focus on open, and a `Folders only` checkbox (off by default).
  - Centre: `JTable` with columns `Name | In folder | Type` (`Folder` or `File`), with system icons from `FileSystemView.getSystemIcon`.
  - Bottom: a status label (`"Showing 1,000 of 4,321 matches · 18 ms"` followed by `indexStatus.get()`) and `Cancel` and `Select` buttons.
  - Each keystroke restarts a 150 ms `javax.swing.Timer`; when it fires, call `queryChanged` on a single-thread executor. Results reach the table through `invokeLater`. The hit limit is 1,000.
  - `Select` is enabled only when the selected row is a folder. Double-click or Enter on a folder selects it.
- [ ] **Step 4: Run to verify PASS**
- [ ] **Step 5: Commit**: `feat: Everything-style folder picker`

---

### Task 10: Main window + app wiring

**Files:**
- Create: `src/main/java/com/osproject/fileshare/ui/MainWindow.java`, `src/main/java/com/osproject/fileshare/App.java`

**Interfaces:**
- Consumes: everything above.

Layout:
```
Source:       [ C:\Users\...\Photos          ] [ Search… ]
Destination:  [ D:\Backup                    ] [ Search… ]
If file exists: (Skip | Overwrite | Keep both)   Scheduling: (FCFS | SJF | Round Robin)
[ ] Pause queue                     [ Export metrics… ]   [ Share ]
# | Source | Destination | Size | Progress bar | State | Wait (ms) | Turnaround (ms) | [Cancel]
Status: Index: 1,234,567 items · built in 41 s   |   Context switches: 12
```

- [ ] **Step 1: Implement `App.main`.**
  1. `FlatLightLaf.setup()`.
  2. Create `AtomicReference<FileIndex>` and fill it from `IndexStore.load()` (or `EMPTY`).
  3. Show `MainWindow`.
  4. On a background thread: `long m = changes.mark()`, build with `localDrives()`, `DEFAULT_EXCLUDED` and `availableProcessors()` threads, then swap the reference, run `changes.clearBefore(m)` and `store.save`.
  5. Start `IndexWatcher` on `localDrives()`.
- [ ] **Step 2: Implement `MainWindow`.**
  - The source and destination fields are read-only and filled only by `FolderPickerDialog.pick`.
  - `Share` runs `CopyValidator.validate`, then `CopyPlanner.plan` (off the EDT), then `checkSpace(plan.totalBytes(), Files.getFileStore(dest).getUsableSpace())`, then `scheduler.submit`. Any error message is shown in a `JOptionPane` and nothing is submitted.
  - The scheduling combo calls `setPolicy`. `Pause queue` calls `pause()` / `start()`.
  - Listener snapshots update the table through `invokeLater`.
  - Closing the window closes the scheduler and the watcher.
- [ ] **Step 3: Build and run**: `mvn -q package` then `java -jar target/file-share-1.0.jar`. Expected: the window opens immediately, and the status shows "Indexing… N" and then "Index: N items".
- [ ] **Step 4: Manual smoke test.** Each item must hold:
  - typing `s` then `sk` in the picker narrows results within about 0.2 s
  - a folder can be picked for source and destination
  - Share copies the folder into `dest\<sourceName>`
  - picking the destination inside the source shows "Destination is inside the source folder."
  - with Pause on, queuing 3 jobs and switching between FCFS, SJF and RR changes the completion order
  - cancelling mid-copy leaves no `.fileshare-part` files
  - a folder created in Explorer appears in search without restarting
- [ ] **Step 5: Commit**: `feat: main window and wiring`

---

### Task 11: Benchmarks for the report (CO1 / CO2 data points)

**Files:**
- Create: `src/main/java/com/osproject/fileshare/bench/Benchmarks.java`

- [ ] **Step 1: Implement `Benchmarks.main(String[] args)`**, writing three CSVs into `bench-results/`:
  - `bench-index.csv`, columns `threads,entries,millis`: build an index of `user.home` with threads 1, 2, 4, 8.
  - `bench-copy.csv`, columns `method,buffer_bytes,millis,mb_s`: copy a 512 MiB temp file with `transferTo` (buffer_bytes 0) and with `InputStream`/`OutputStream` buffers of 4096, 65536 and 1048576. Run each 3 times and report the median. Delete the temp files at the end.
  - `bench-sched.csv`, in `MetricsLog` format, for 5 jobs of 64, 8, 256, 16 and 32 MiB, once per policy.
- [ ] **Step 2: Run**: `mvn -q package && java -cp target/file-share-1.0.jar com.osproject.fileshare.bench.Benchmarks`. Expected: all three files exist, each with a header and data rows.
- [ ] **Step 3: Commit**: `feat: benchmarks for report`

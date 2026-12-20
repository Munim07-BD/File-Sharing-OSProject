# How to Run the File Share App (CSE 323 Project)

A step-by-step guide to building, starting and using the app on Windows.

---

## 0. What you need (one time)

| Tool | Version | Check it with |
|---|---|---|
| Windows | 10 or 11 | — |
| Java (JDK) | 21 | `java -version` |
| Maven | 3.9 | `mvn -version` |

Both are already installed on this PC (Java 21.0.10, Maven 3.9.16). If either command is "not recognized", restart VS Code or the terminal so it picks up the PATH.

---

## Step 1: Open a terminal in the project folder

In VS Code, press **Ctrl + `** to open the terminal, then run:

```powershell
cd C:\Users\ashikul.islam\Desktop\os_project
```

---

## Step 2: Build the app

```powershell
mvn -o package
```

- **Always use `-o` (offline).** This PC's Maven settings point at an office Nexus server that can't be reached from here. With `-o`, Maven uses the libraries already on this PC. Without it, the build fails with `Connect timed out`.
- The build compiles the code, runs all **94 tests**, and creates `target\file-share-1.0.jar`.
- When it finishes you should see **`BUILD SUCCESS`**.
- To build faster without the tests:

  ```powershell
  mvn -o package -DskipTests
  ```

---

## Step 3: Start the app

```powershell
java -jar target\file-share-1.0.jar
```

The **File Share — CSE 323** window opens.

**Or run it from VS Code:** open `src\main\java\com\osproject\fileshare\App.java` and click **Run** above `main`. This needs the Java extension pack installed in VS Code.

---

## Step 4: Wait for the first index

When the app starts, it scans every file and folder on your drives in the background. The **status bar** at the bottom shows the progress:

| Status bar text | Meaning |
|---|---|
| `Loading index…` | Reading the saved index from the last run |
| `Indexing… 120,000 items` | Scanning the drives (the first scan of C: can take a few minutes) |
| `Index: 1,234,567 items · built in 41 s` | Ready: search covers the whole PC |
| `indexing failed: …` | The scan stopped; the saved index (if any) is still searchable |

The index is saved to `C:\Users\ashikul.islam\.fileshare\index.bin`, so the next start shows results immediately while a fresh scan runs in the background.

---

## Step 5: Share (copy) a file or folder

1. Next to **Source**, click **Search…**.
2. Type part of a name, for example `s`, then `sk`. The list narrows as you type, across the whole PC.
3. Pick a **file or folder**: click it, then click **Select**, or double-click it, or press Enter.
   - Tick **Folders only** to hide files.
   - Keys: **↓** moves from the search box to the list, **Esc** cancels.
   - Or type or paste a full path straight into the **Source** box (quotes from Windows "Copy as path" are fine).
4. Next to **Destination**, click **Search…** and pick the destination **folder** the same way, or type its path. Only folders can be a destination.
5. Under **If file exists**, choose what happens when a file with the same name is already in the destination:
   - **Skip**: leave the existing file alone.
   - **Overwrite**: replace it.
   - **Keep both**: save the new copy as `name (1).ext`.
6. Click **Share**.

The source is copied into the destination, so `D:\Photos` shared to `E:\Backup` becomes `E:\Backup\Photos`, and `D:\notes.txt` becomes `E:\Backup\notes.txt`. The job appears in the table with a progress bar.

**The app refuses a share, with a message, when:**
- the destination is the source, or is inside the source
- the destination already contains the source folder (for example, the source's own parent)
- the source is a file and the destination is the folder it is already in
- the destination drive doesn't have enough free space, counting space still needed by queued jobs
- another queued or running job is already writing to or reading from the same folders

---

## Step 6: Show the CPU scheduling (demo)

1. Tick **Pause queue**.
2. Share **3 folders of different sizes**, for example one large, one small and one medium. They wait in the table as **Ready**.
3. Under **Scheduling**, choose a policy:
   - **FCFS**: first come, first served.
   - **SJF**: the smallest job runs first.
   - **Round Robin**: each job copies 4 MB, then the next job gets its turn.
4. Untick **Pause queue**.
5. Watch the table:
   - Under Round Robin, jobs take turns: **Running → Ready → Running**.
   - The **Wait (ms)** and **Turnaround (ms)** columns fill in.
   - The status bar counts **Context switches**.
6. Repeat with a different policy and compare the finish order.

**Other actions:**
- **Cancel a job:** select its row, then click **Cancel selected job**. A cancelled job leaves no half-written files behind.
- **See failed files:** if a job shows a number in **Failed**, double-click the row to list which files couldn't be copied (for example a file that was locked or deleted).

---

## Step 7: Export metrics for the report

Click **Export metrics…** and save the CSV. Each row is one job:

```
job_id,policy,total_bytes,waiting_ms,turnaround_ms,throughput_mb_s,files_failed,context_switches
```

Open the file in Excel to build the charts for your report.

---

## Step 8: Run the benchmarks (data for the report)

Build first (Step 2), then run:

```powershell
java -cp target\file-share-1.0.jar com.osproject.fileshare.bench.Benchmarks
```

This takes a few minutes. It writes three CSV files into the `bench-results\` folder:

| File | What it measures |
|---|---|
| `bench-index.csv` | Time to index your home folder with 1, 2, 4 and 8 threads |
| `bench-copy.csv` | Copy speed of `FileChannel.transferTo` against stream copies with 4 KB, 64 KB and 1 MB buffers |
| `bench-sched.csv` | The same 5 jobs (64, 8, 256, 16 and 32 MB) under FCFS, SJF and Round Robin |

**A quicker version** indexes only the Desktop and uses a 64 MB test file:

```powershell
java -cp target\file-share-1.0.jar com.osproject.fileshare.bench.Benchmarks C:\Users\ashikul.islam\Desktop 64
```

---

## Step 9: Run the tests (proof that it works)

```powershell
mvn -o test
```

Expected: `Tests run: 94, Failures: 0, Errors: 0, Skipped: 0`.

To run only one area, for example the scheduler:

```powershell
mvn -o test -Dtest=TransferSchedulerTest
```

---

## Where things are stored

| Path | What it is |
|---|---|
| `target\file-share-1.0.jar` | The built app |
| `C:\Users\ashikul.islam\.fileshare\index.bin` | Saved file index (safe to delete; it is rebuilt) |
| `bench-results\` | Benchmark CSV files |
| `*.fileshare-part` | A file still being copied. It is renamed to its real name when complete, and deleted if the job is cancelled. |

---

## Troubleshooting

| Problem | Fix |
|---|---|
| `Connect timed out` / `could not be resolved` | You forgot `-o`. Use `mvn -o package`. |
| Search shows **0 matches** | The first scan is still running. Wait for `Index: N items` in the status bar. |
| `java` / `mvn` is not recognized | Restart VS Code or the terminal. |
| You want a completely fresh index | Close the app, delete `C:\Users\ashikul.islam\.fileshare\index.bin`, and start again. |
| The window doesn't close straight away | Copies are still running. Answer **Yes** to cancel them and exit. |
| A synced OneDrive Desktop or Documents is missing from search | Known limitation: OneDrive placeholder folders may be skipped by the scanner. |

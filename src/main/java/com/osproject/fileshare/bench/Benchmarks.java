package com.osproject.fileshare.bench;

import com.osproject.fileshare.copy.ConflictPolicy;
import com.osproject.fileshare.copy.CopyPlanner;
import com.osproject.fileshare.index.FileIndex;
import com.osproject.fileshare.index.FileIndexBuilder;
import com.osproject.fileshare.metrics.MetricsLog;
import com.osproject.fileshare.sched.SchedulingPolicy;
import com.osproject.fileshare.sched.TransferScheduler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.stream.Stream;

/**
 * Produces the data points for the report (CO1/CO2), as three CSV files in {@code bench-results/}:
 * <ul>
 *   <li>{@code bench-index.csv}: index build time against the number of crawler threads.</li>
 *   <li>{@code bench-copy.csv}: copy speed of {@code FileChannel.transferTo} (no Java-heap buffer;
 *       memory-mapped on Windows) against streams that copy through a heap buffer of different sizes.</li>
 *   <li>{@code bench-sched.csv}: waiting/turnaround time of the same five jobs under each policy.</li>
 * </ul>
 * Usage: {@code java -cp file-share-1.0.jar com.osproject.fileshare.bench.Benchmarks [folderToIndex] [copyMiB]}
 * (defaults: the user's home folder, 512 MiB). Copy timings include the OS file cache, which is
 * part of what is being measured; the median of 3 runs is reported.
 */
public final class Benchmarks {

    private static final long MIB = 1_048_576;
    private static final int[] THREADS = {1, 2, 4, 8};
    private static final int[] BUFFERS = {4096, 65536, 1048576};
    private static final long[] JOB_MIB = {64, 8, 256, 16, 32};

    private Benchmarks() {}

    public static void main(String[] args) throws Exception {
        Path indexRoot = Path.of(args.length > 0 ? args[0] : System.getProperty("user.home"));
        long copyMib = args.length > 1 ? Long.parseLong(args[1]) : 512;
        Path out = Files.createDirectories(Path.of("bench-results"));
        Path work = Files.createTempDirectory("fileshare-bench");
        try {
            benchIndex(indexRoot, out.resolve("bench-index.csv"));
            benchCopy(work, copyMib * MIB, out.resolve("bench-copy.csv"));
            benchScheduling(work, out.resolve("bench-sched.csv"));
        } finally {
            deleteTree(work);
        }
        System.out.println("Wrote " + out.toAbsolutePath());
    }

    private static void benchIndex(Path root, Path csv) {
        List<String> lines = new ArrayList<>(List.of("threads,entries,millis"));
        new FileIndexBuilder(List.of(root), FileIndexBuilder.DEFAULT_EXCLUDED, 4).build(n -> {}); // warm the OS cache
        for (int threads : THREADS) {
            long start = System.nanoTime();
            FileIndex idx = new FileIndexBuilder(List.of(root), FileIndexBuilder.DEFAULT_EXCLUDED, threads).build(n -> {});
            long millis = (System.nanoTime() - start) / 1_000_000;
            lines.add(threads + "," + idx.size() + "," + millis);
            System.out.println("index threads=" + threads + " entries=" + idx.size() + " " + millis + " ms");
        }
        write(csv, lines);
    }

    private static void benchCopy(Path work, long bytes, Path csv) throws IOException {
        Path src = work.resolve("copy-src.bin");
        writeRandom(src, bytes);
        Path dst = work.resolve("copy-dst.bin");
        List<String> lines = new ArrayList<>(List.of("method,buffer_bytes,millis,mb_s"));
        lines.add(copyRow("transferTo", 0, bytes, () -> copyTransferTo(src, dst)));
        for (int buffer : BUFFERS) {
            lines.add(copyRow("stream", buffer, bytes, () -> copyStream(src, dst, buffer)));
        }
        write(csv, lines);
    }

    private static void benchScheduling(Path work, Path csv) throws Exception {
        List<String> lines = new ArrayList<>(List.of(MetricsLog.HEADER));
        for (SchedulingPolicy policy : SchedulingPolicy.values()) {
            Path round = Files.createDirectories(work.resolve("sched-" + policy));
            Path dest = Files.createDirectories(round.resolve("dest"));
            // Create every source first, so all jobs arrive together (waiting time is measured from submission).
            List<Path> sources = new ArrayList<>();
            for (int i = 0; i < JOB_MIB.length; i++) {
                Path src = Files.createDirectories(round.resolve("job" + (i + 1)));
                writeRandom(src.resolve("data.bin"), JOB_MIB[i] * MIB);
                sources.add(src);
            }
            try (TransferScheduler s = new TransferScheduler(policy, TransferScheduler.DEFAULT_QUANTUM, snap -> {})) {
                for (Path src : sources) s.submit(CopyPlanner.plan(src, dest, ConflictPolicy.OVERWRITE));
                s.start();
                if (!s.awaitIdle(Duration.ofMinutes(10))) throw new IllegalStateException("scheduler did not finish");
                Path tmpCsv = round.resolve("metrics.csv");
                MetricsLog.writeCsv(tmpCsv, s.jobs(), s.contextSwitches());
                List<String> rows = Files.readAllLines(tmpCsv);
                lines.addAll(rows.subList(1, rows.size()));
                System.out.println("sched " + policy + " switches=" + s.contextSwitches());
            }
            deleteTree(round);
        }
        write(csv, lines);
    }

    // ---------------------------------------------------------------- helpers

    private interface Copy {
        void run() throws IOException;
    }

    /** Median of three timed runs. */
    private static String copyRow(String method, int buffer, long bytes, Copy copy) throws IOException {
        long[] millis = new long[3];
        for (int i = 0; i < millis.length; i++) {
            long start = System.nanoTime();
            copy.run();
            millis[i] = (System.nanoTime() - start) / 1_000_000;
        }
        Arrays.sort(millis);
        long median = millis[1];
        double mbs = median == 0 ? 0 : (bytes / (double) MIB) / (median / 1000.0);
        System.out.println("copy " + method + " buffer=" + buffer + " " + median + " ms");
        return String.format(Locale.ROOT, "%s,%d,%d,%.2f", method, buffer, median, mbs);
    }

    private static void copyTransferTo(Path src, Path dst) throws IOException {
        try (FileChannel in = FileChannel.open(src, StandardOpenOption.READ);
             FileChannel out = FileChannel.open(dst, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                     StandardOpenOption.TRUNCATE_EXISTING)) {
            long size = in.size();
            long done = 0;
            while (done < size) done += in.transferTo(done, size - done, out);
        }
    }

    private static void copyStream(Path src, Path dst, int bufferSize) throws IOException {
        byte[] buffer = new byte[bufferSize];
        try (InputStream in = Files.newInputStream(src); OutputStream out = Files.newOutputStream(dst)) {
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        }
    }

    private static void writeRandom(Path file, long bytes) throws IOException {
        byte[] block = new byte[(int) Math.min(bytes, MIB)];
        Random random = new Random(1);
        try (OutputStream out = Files.newOutputStream(file)) {
            long left = bytes;
            while (left > 0) {
                random.nextBytes(block);
                int n = (int) Math.min(left, block.length);
                out.write(block, 0, n);
                left -= n;
            }
        }
    }

    private static void write(Path csv, List<String> lines) {
        try {
            Files.write(csv, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot write " + csv, e);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
}

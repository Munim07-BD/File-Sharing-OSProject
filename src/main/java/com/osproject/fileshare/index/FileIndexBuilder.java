package com.osproject.fileshare.index;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.stream.StreamSupport;

/**
 * Crawls drives in parallel and produces a {@link FileIndex}.
 *
 * <p>Each top-level folder of a root is crawled by its own task on a fixed thread pool
 * (one worker per CPU core by default). Each task fills a private {@link Chunk}, so the
 * workers share nothing while they run. The chunks are merged in order at the end.
 */
public final class FileIndexBuilder {

    public static final Set<String> DEFAULT_EXCLUDED =
            Set.of("$Recycle.Bin", "System Volume Information", "$WinREAgent");

    private static final int PROGRESS_STEP = 10_000;

    private final List<Path> roots;
    private final Set<String> excludedNames;
    private final int threads;

    public FileIndexBuilder(List<Path> roots, Set<String> excludedNames, int threads) {
        this.roots = List.copyOf(roots);
        this.excludedNames = Set.copyOf(excludedNames);
        this.threads = Math.max(1, threads);
    }

    /** Readable local drive roots, e.g. {@code C:\} and {@code D:\}. */
    public static List<Path> localDrives() {
        return StreamSupport.stream(FileSystems.getDefault().getRootDirectories().spliterator(), false)
                .filter(Files::isReadable)
                .toList();
    }

    /**
     * Crawls every root. {@code progress} receives the running entry count at most once
     * per 10,000 entries, plus once at the end with the final count.
     */
    public FileIndex build(IntConsumer progress) {
        Chunk all = new Chunk();
        AtomicInteger counted = new AtomicInteger();
        AtomicInteger lastReported = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "index-crawler");
            t.setDaemon(true);
            return t;
        });
        try {
            for (Path root : roots) {
                if (!Files.isDirectory(root) || !Files.isReadable(root)) continue;
                int rootId = all.add(root.toString(), -1, true);
                counted.incrementAndGet();
                List<Future<Chunk>> subtrees = new ArrayList<>();
                try (DirectoryStream<Path> children = Files.newDirectoryStream(root)) {
                    for (Path child : children) {
                        String name = fileName(child);
                        if (excludedNames.contains(name)) continue;
                        BasicFileAttributes attrs = readAttributes(child);
                        boolean dir = attrs != null && attrs.isDirectory();
                        if (dir && !isLink(child, attrs)) {
                            subtrees.add(pool.submit(() -> crawl(child, counted, lastReported, progress)));
                        } else {
                            all.add(name, rootId, dir);
                            count(counted, lastReported, progress);
                        }
                    }
                } catch (IOException e) {
                    // Unreadable root listing: keep just the root entry.
                }
                for (Future<Chunk> f : subtrees) {
                    all.append(f.get(), rootId);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return FileIndex.EMPTY;
        } catch (ExecutionException e) {
            throw new IllegalStateException("crawler task failed", e.getCause());
        } finally {
            pool.shutdownNow();
        }
        progress.accept(all.size);
        return all.toIndex();
    }

    /** Crawls one top-level folder (and everything under it) into a private chunk. */
    private Chunk crawl(Path top, AtomicInteger counted, AtomicInteger lastReported, IntConsumer progress)
            throws IOException {
        Chunk chunk = new Chunk();
        Deque<Integer> stack = new ArrayDeque<>();
        Files.walkFileTree(top, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                String name = fileName(dir);
                if (!dir.equals(top) && excludedNames.contains(name)) return FileVisitResult.SKIP_SUBTREE;
                int parent = stack.isEmpty() ? -1 : stack.peek();
                int id = chunk.add(name, parent, true);
                count(counted, lastReported, progress);
                if (isLink(dir, attrs)) return FileVisitResult.SKIP_SUBTREE;
                stack.push(id);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String name = fileName(file);
                if (excludedNames.contains(name)) return FileVisitResult.CONTINUE;
                // walkFileTree reports a link to a directory here (it does not follow links). The
                // attributes come from the directory listing, so only a link costs an extra system call.
                boolean dir = attrs.isDirectory() || (attrs.isSymbolicLink() && Files.isDirectory(file));
                chunk.add(name, stack.isEmpty() ? -1 : stack.peek(), dir);
                count(counted, lastReported, progress);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                // Access denied is normal on a system drive; skip that entry.
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
                stack.pop();
                return FileVisitResult.CONTINUE;
            }
        });
        return chunk;
    }

    private static void count(AtomicInteger counted, AtomicInteger lastReported, IntConsumer progress) {
        int n = counted.incrementAndGet();
        int last = lastReported.get();
        if (n - last >= PROGRESS_STEP && lastReported.compareAndSet(last, n)) {
            progress.accept(n);
        }
    }

    /**
     * Symbolic links and Windows junctions: recorded, never descended into.
     *
     * <p>Java reports every non-symlink reparse point as {@code isOther()}, and that includes
     * OneDrive/cloud-synced folders (e.g. a OneDrive-backed Desktop), which are ordinary
     * folders that must be crawled. A junction resolves to a different path, a cloud folder
     * resolves to itself, so only the first is treated as a link. That costs one extra
     * system call, and only for reparse-point folders.
     */
    private static boolean isLink(Path path, BasicFileAttributes attrs) {
        if (attrs.isSymbolicLink()) return true;
        if (!attrs.isOther()) return false;
        if (!attrs.isDirectory()) return true;
        try {
            return !path.toRealPath().equals(path.toAbsolutePath());
        } catch (IOException e) {
            return true; // Cannot resolve it: do not risk following a loop.
        }
    }

    private static BasicFileAttributes readAttributes(Path p) {
        try {
            return Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            return null;
        }
    }

    private static String fileName(Path p) {
        Path name = p.getFileName();
        return name == null ? p.toString() : name.toString();
    }

    /** Growable arrays for one crawler task; parents are relative to the chunk (-1 = outside). */
    private static final class Chunk {
        String[] names = new String[256];
        int[] parents = new int[256];
        BitSet dirs = new BitSet();
        int size;

        int add(String name, int parent, boolean dir) {
            if (size == names.length) {
                names = Arrays.copyOf(names, size * 2);
                parents = Arrays.copyOf(parents, size * 2);
            }
            names[size] = name;
            parents[size] = parent;
            if (dir) dirs.set(size);
            return size++;
        }

        /** Appends another chunk; its top-level entries (parent -1) are attached to {@code attachTo}. */
        void append(Chunk other, int attachTo) {
            int offset = size;
            for (int i = 0; i < other.size; i++) {
                int p = other.parents[i];
                add(other.names[i], p == -1 ? attachTo : p + offset, other.dirs.get(i));
            }
        }

        FileIndex toIndex() {
            return new FileIndex(Arrays.copyOf(names, size), Arrays.copyOf(parents, size), dirs);
        }
    }
}

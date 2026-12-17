package com.osproject.fileshare.copy;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Walks the source folder and decides, before any byte moves, what will be created and
 * copied. Copying {@code D:\Photos} into {@code E:\Backup} produces {@code E:\Backup\Photos}.
 */
public final class CopyPlanner {

    private CopyPlanner() {}

    public static CopyPlan plan(Path source, Path destinationRoot, ConflictPolicy policy) throws IOException {
        Path targetRoot = destinationRoot.resolve(source.getFileName().toString());
        List<Path> directories = new ArrayList<>();
        List<FileTask> files = new ArrayList<>();
        Set<Path> planned = new HashSet<>();
        int[] skipped = {0};
        long[] total = {0};

        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                // On Windows, walkFileTree descends into junctions even without FOLLOW_LINKS, and a
                // junction pointing back up the tree would multiply the copy. Links are not copied.
                if (!dir.equals(source) && (attrs.isSymbolicLink() || attrs.isOther())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                directories.add(targetRoot.resolve(source.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE; // links, devices
                Path target = targetRoot.resolve(source.relativize(file).toString());
                boolean taken = Files.exists(target) || planned.contains(target);
                if (taken) {
                    switch (policy) {
                        case SKIP -> {
                            skipped[0]++;
                            return FileVisitResult.CONTINUE;
                        }
                        case KEEP_BOTH -> target = nextFreeName(target, planned);
                        case OVERWRITE -> { /* same target */ }
                    }
                }
                planned.add(target);
                files.add(new FileTask(file, target, attrs.size()));
                total[0] += attrs.size();
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
                if (file.equals(source)) throw exc;
                return FileVisitResult.CONTINUE; // unreadable entry: leave it out of the plan
            }
        });
        Path sourceKey = canonical(source);
        // If the target folder already exists (possibly as a junction), resolve it too.
        Path targetKey = Files.exists(targetRoot)
                ? canonical(targetRoot)
                : canonical(destinationRoot).resolve(source.getFileName().toString());
        return new CopyPlan(source, targetRoot, directories, files, skipped[0], total[0], sourceKey, targetKey);
    }

    /** The real path (junctions, 8.3 names and letter case resolved), or the normalised path if it cannot be read. */
    static Path canonical(Path p) {
        try {
            return p.toRealPath();
        } catch (IOException e) {
            return p.toAbsolutePath().normalize();
        }
    }

    /** "a.txt" becomes "a (1).txt", "a (2).txt", ... until a name is free on disk and in the plan. */
    static Path nextFreeName(Path target, Set<Path> planned) {
        String name = target.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int n = 1; ; n++) {
            Path candidate = target.resolveSibling(base + " (" + n + ")" + ext);
            if (!Files.exists(candidate) && !planned.contains(candidate)) return candidate;
        }
    }
}

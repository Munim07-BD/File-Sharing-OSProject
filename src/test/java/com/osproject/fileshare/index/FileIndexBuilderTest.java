package com.osproject.fileshare.index;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FileIndexBuilderTest {

    @TempDir Path root;

    private void makeTree() throws IOException {
        Files.createDirectories(root.resolve("alpha/empty"));
        Files.writeString(root.resolve("alpha/sky.txt"), "x");
        Files.writeString(root.resolve("beta.doc"), "x");
    }

    private static int indexOf(FileIndex idx, String name) {
        for (int i = 0; i < idx.size(); i++) if (idx.name(i).equals(name)) return i;
        throw new AssertionError("no entry " + name);
    }

    private static Set<Path> allPaths(FileIndex idx) {
        return IntStream.range(0, idx.size()).mapToObj(idx::pathOf).collect(toSet());
    }

    @Test void buildsEntriesForEveryFileAndFolder() throws IOException {
        makeTree();
        FileIndex idx = new FileIndexBuilder(List.of(root), Set.of(), 2).build(n -> {});
        assertEquals(Set.of(root, root.resolve("alpha"), root.resolve("alpha/empty"),
                root.resolve("alpha/sky.txt"), root.resolve("beta.doc")), allPaths(idx));
        assertTrue(idx.isDirectory(indexOf(idx, "alpha")));
        assertTrue(idx.isDirectory(indexOf(idx, "empty")));
        assertFalse(idx.isDirectory(indexOf(idx, "beta.doc")));
        assertFalse(idx.isDirectory(indexOf(idx, "sky.txt")));
    }

    @Test void parentsComeBeforeChildren() throws IOException {
        makeTree();
        Files.createDirectories(root.resolve("gamma/deep/deeper"));
        Files.writeString(root.resolve("gamma/deep/deeper/z.bin"), "x");
        FileIndex idx = new FileIndexBuilder(List.of(root), Set.of(), 3).build(n -> {});
        for (int i = 0; i < idx.size(); i++) {
            assertTrue(idx.parent(i) < i, "parent of " + idx.name(i));
        }
        assertEquals(-1, idx.parent(indexOf(idx, root.toString())));
    }

    @Test void skipsExcludedNames() throws IOException {
        Files.createDirectories(root.resolve("$Recycle.Bin"));
        Files.writeString(root.resolve("$Recycle.Bin/x.txt"), "x");
        Files.writeString(root.resolve("keep.txt"), "x");
        FileIndex idx = new FileIndexBuilder(List.of(root), FileIndexBuilder.DEFAULT_EXCLUDED, 2).build(n -> {});
        Set<String> names = IntStream.range(0, idx.size()).mapToObj(idx::name).collect(toSet());
        assertFalse(names.contains("$Recycle.Bin"));
        assertFalse(names.contains("x.txt"));
        assertTrue(names.contains("keep.txt"));
    }

    @Test void missingRootYieldsEmptyIndex() {
        FileIndex idx = new FileIndexBuilder(List.of(root.resolve("nope")), Set.of(), 1).build(n -> {});
        assertEquals(0, idx.size());
    }

    @Test void doesNotDescendIntoLinks() throws IOException {
        Path loop = root.resolve("loop");
        assumeTrue(createLinkOrJunction(loop, root), "cannot create links or junctions here");
        FileIndex idx = new FileIndexBuilder(List.of(root), Set.of(), 2).build(n -> {});
        Set<Path> paths = allPaths(idx);
        assertTrue(paths.contains(loop));
        assertTrue(paths.stream().noneMatch(p -> p.toString().contains("loop" + File.separator + "loop")));
    }

    /** Symbolic link if allowed; otherwise a Windows junction, which needs no special rights. */
    static boolean createLinkOrJunction(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            if (!System.getProperty("os.name").toLowerCase().contains("win")) return false;
        }
        try {
            Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor() == 0 && Files.exists(link);
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Test void reportsProgress() throws IOException {
        makeTree();
        int[] last = {-1};
        new FileIndexBuilder(List.of(root), Set.of(), 2).build(n -> last[0] = n);
        assertEquals(5, last[0]);
    }
}

package com.osproject.fileshare.copy;

import com.osproject.fileshare.TestLinks;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CopyPlannerTest {

    @TempDir Path tmp;
    Path src;
    Path dst;

    @BeforeEach void setUp() throws IOException {
        src = Files.createDirectories(tmp.resolve("src"));
        Files.writeString(src.resolve("a.txt"), "abc");
        Files.createDirectories(src.resolve("sub"));
        Files.writeString(src.resolve("sub/b.txt"), "hello");
        Files.createDirectories(src.resolve("emptydir"));
        dst = Files.createDirectories(tmp.resolve("dst"));
    }

    private static List<Path> targets(CopyPlan p) {
        return p.files().stream().map(FileTask::target).toList();
    }

    @Test void plansDirectoriesFilesAndTotal() throws IOException {
        CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.SKIP);
        assertEquals(src, p.source());
        assertEquals(dst.resolve("src"), p.targetRoot());
        assertEquals(dst.resolve("src"), p.directories().get(0));
        assertTrue(p.directories().containsAll(List.of(dst.resolve("src/sub"), dst.resolve("src/emptydir"))));
        assertEquals(2, p.files().size());
        assertEquals(8, p.totalBytes());
        assertEquals(0, p.skipped());
        FileTask b = p.files().stream().filter(t -> t.target().endsWith("b.txt")).findFirst().orElseThrow();
        assertEquals(src.resolve("sub/b.txt"), b.source());
        assertEquals(dst.resolve("src/sub/b.txt"), b.target());
        assertEquals(5, b.size());
    }

    @Test void singleFilePlansOneTaskIntoDestination() throws IOException {
        Path file = src.resolve("a.txt");
        CopyPlan p = CopyPlanner.plan(file, dst, ConflictPolicy.SKIP);
        assertEquals(file, p.source());
        assertEquals(dst.resolve("a.txt"), p.targetRoot());
        assertEquals(List.of(), p.directories());
        assertEquals(List.of(new FileTask(file, dst.resolve("a.txt"), 3)), p.files());
        assertEquals(3, p.totalBytes());
        assertEquals(0, p.skipped());
    }

    @Test void singleFileSkipLeavesExistingFileAlone() throws IOException {
        Files.writeString(dst.resolve("a.txt"), "old");
        CopyPlan p = CopyPlanner.plan(src.resolve("a.txt"), dst, ConflictPolicy.SKIP);
        assertEquals(List.of(), p.files());
        assertEquals(1, p.skipped());
        assertEquals(0, p.totalBytes());
    }

    @Test void singleFileKeepBothPicksFreeName() throws IOException {
        Files.writeString(dst.resolve("a.txt"), "old");
        CopyPlan p = CopyPlanner.plan(src.resolve("a.txt"), dst, ConflictPolicy.KEEP_BOTH);
        assertEquals(List.of(dst.resolve("a (1).txt")), targets(p));
        assertEquals(dst.resolve("a (1).txt"), p.targetRoot());
    }

    @Test void singleFileOverwriteKeepsName() throws IOException {
        Files.writeString(dst.resolve("a.txt"), "old");
        CopyPlan p = CopyPlanner.plan(src.resolve("a.txt"), dst, ConflictPolicy.OVERWRITE);
        assertEquals(List.of(dst.resolve("a.txt")), targets(p));
    }

    @Test void skipLeavesExistingFileOut() throws IOException {
        Files.createDirectories(dst.resolve("src"));
        Files.writeString(dst.resolve("src/a.txt"), "old");
        CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.SKIP);
        assertEquals(List.of(dst.resolve("src/sub/b.txt")), targets(p));
        assertEquals(1, p.skipped());
        assertEquals(5, p.totalBytes());
    }

    @Test void overwriteKeepsSameTarget() throws IOException {
        Files.createDirectories(dst.resolve("src"));
        Files.writeString(dst.resolve("src/a.txt"), "old");
        CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.OVERWRITE);
        assertTrue(targets(p).contains(dst.resolve("src/a.txt")));
        assertEquals(0, p.skipped());
    }

    @Test void keepBothPicksNextFreeName() throws IOException {
        Files.createDirectories(dst.resolve("src"));
        Files.writeString(dst.resolve("src/a.txt"), "old");
        Files.writeString(dst.resolve("src/a (1).txt"), "old");
        CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.KEEP_BOTH);
        assertTrue(targets(p).contains(dst.resolve("src/a (2).txt")));
    }

    @Test void keepBothNeverGivesTwoFilesTheSameTarget() throws IOException {
        // Source has "a.txt" and "a (1).txt"; destination already has "a.txt".
        // Renaming a.txt to "a (1).txt" must not collide with the source's own "a (1).txt".
        Files.writeString(src.resolve("a (1).txt"), "one");
        Files.createDirectories(dst.resolve("src"));
        Files.writeString(dst.resolve("src/a.txt"), "old");
        CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.KEEP_BOTH);
        List<Path> t = targets(p);
        assertEquals(t.size(), t.stream().distinct().count(), "duplicate targets: " + t);
        assertFalse(t.contains(dst.resolve("src/a.txt")));
    }

    @Test void linkInsideSourceIsNotFollowed() throws IOException {
        Path loop = src.resolve("loop");
        assumeTrue(TestLinks.createLinkOrJunction(loop, src), "cannot create links or junctions here");
        CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.SKIP);
        assertEquals(2, p.files().size(), "files: " + targets(p));
        assertFalse(p.directories().contains(dst.resolve("src/loop")));
    }

    @Test void targetKeyResolvesAnExistingJunctionAtTheTargetName() throws IOException {
        // dst\src already exists as a junction to other\src: the copy really writes other\src.
        Path otherSrc = Files.createDirectories(tmp.resolve("other/src"));
        assumeTrue(TestLinks.createLinkOrJunction(dst.resolve("src"), otherSrc), "cannot create links here");
        CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.SKIP);
        assertEquals(otherSrc.toRealPath(), p.targetKey());
    }

    @Test void keepBothWithoutExtension() throws IOException {
        Files.writeString(src.resolve("README"), "r");
        Files.createDirectories(dst.resolve("src"));
        Files.writeString(dst.resolve("src/README"), "old");
        CopyPlan p = CopyPlanner.plan(src, dst, ConflictPolicy.KEEP_BOTH);
        assertTrue(targets(p).contains(dst.resolve("src/README (1)")));
    }
}

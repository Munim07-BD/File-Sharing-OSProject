package com.osproject.fileshare.index;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class IndexWatcherTest {

    @TempDir Path root;

    @BeforeEach void windowsOnly() {
        assumeTrue(System.getProperty("os.name").toLowerCase().contains("win"), "recursive watch is Windows-only");
    }

    private static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return true;
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    @Test void createdFileIsReported() throws Exception {
        Files.createDirectories(root.resolve("sub/deeper"));
        LiveChanges changes = new LiveChanges();
        try (IndexWatcher w = new IndexWatcher(List.of(root), changes)) {
            w.start();
            Path created = Files.writeString(root.resolve("sub/deeper/new.txt"), "x");
            assertTrue(eventually(() -> Boolean.FALSE.equals(changes.addedSnapshot().get(created))),
                    "nested file creation was not reported");
        }
    }

    @Test void createdFolderIsReportedAsDirectory() throws Exception {
        LiveChanges changes = new LiveChanges();
        try (IndexWatcher w = new IndexWatcher(List.of(root), changes)) {
            w.start();
            Path dir = Files.createDirectory(root.resolve("newFolder"));
            assertTrue(eventually(() -> Boolean.TRUE.equals(changes.addedSnapshot().get(dir))));
        }
    }

    @Test void deletedFileIsReported() throws Exception {
        Path doomed = Files.writeString(root.resolve("old.txt"), "x");
        LiveChanges changes = new LiveChanges();
        try (IndexWatcher w = new IndexWatcher(List.of(root), changes)) {
            w.start();
            Files.delete(doomed);
            assertTrue(eventually(() -> changes.removedSnapshot().contains(doomed)));
        }
    }

    @Test void missingRootIsSkippedWithoutFailing() throws IOException {
        LiveChanges changes = new LiveChanges();
        try (IndexWatcher w = new IndexWatcher(List.of(root.resolve("absent")), changes)) {
            assertDoesNotThrow(w::start);
        }
    }
}

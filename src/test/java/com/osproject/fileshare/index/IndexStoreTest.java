package com.osproject.fileshare.index;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class IndexStoreTest {

    @TempDir Path tmp;

    private FileIndex sampleIndex() throws IOException {
        Path root = Files.createDirectories(tmp.resolve("tree"));
        Files.createDirectories(root.resolve("alpha/empty"));
        Files.writeString(root.resolve("alpha/sky.txt"), "x");
        Files.writeString(root.resolve("beta.doc"), "x");
        return new FileIndexBuilder(List.of(root), Set.of(), 2).build(n -> {});
    }

    @Test void roundTripKeepsEveryPath() throws IOException {
        FileIndex original = sampleIndex();
        IndexStore store = new IndexStore(tmp.resolve("cache/index.bin"));
        store.save(original);
        FileIndex loaded = store.load().orElseThrow();
        assertEquals(original.size(), loaded.size());
        for (int i = 0; i < original.size(); i++) {
            assertEquals(original.pathOf(i), loaded.pathOf(i));
            assertEquals(original.isDirectory(i), loaded.isDirectory(i));
        }
    }

    @Test void missingFileGivesEmpty() {
        assertTrue(new IndexStore(tmp.resolve("absent.bin")).load().isEmpty());
    }

    @Test void garbageFileGivesEmpty() throws IOException {
        Path f = tmp.resolve("index.bin");
        Files.writeString(f, "garbage");
        assertTrue(new IndexStore(f).load().isEmpty());
    }

    @Test void truncatedFileGivesEmpty() throws IOException {
        Path f = tmp.resolve("index.bin");
        IndexStore store = new IndexStore(f);
        store.save(sampleIndex());
        try (FileChannel ch = FileChannel.open(f, StandardOpenOption.WRITE)) {
            ch.truncate(ch.size() / 2);
        }
        Optional<FileIndex> loaded = assertDoesNotThrow(store::load);
        assertTrue(loaded.isEmpty());
    }

    @Test void defaultFileIsInUserHome() {
        assertEquals(Path.of(System.getProperty("user.home"), ".fileshare", "index.bin"), IndexStore.defaultFile());
    }
}

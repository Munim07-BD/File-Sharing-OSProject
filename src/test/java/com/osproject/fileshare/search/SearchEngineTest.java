package com.osproject.fileshare.search;

import com.osproject.fileshare.index.FileIndex;
import com.osproject.fileshare.index.FileIndexBuilder;
import com.osproject.fileshare.index.LiveChanges;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SearchEngineTest {

    @TempDir Path root;
    LiveChanges changes;
    SearchEngine engine;

    @BeforeEach void setUp() throws IOException {
        Files.writeString(root.resolve("sky.txt"), "x");
        Files.writeString(root.resolve("disk.log"), "x");
        Files.writeString(root.resolve("notes.txt"), "x");
        Files.createDirectories(root.resolve("Skype"));
        FileIndex idx = new FileIndexBuilder(List.of(root), Set.of(), 2).build(n -> {});
        changes = new LiveChanges();
        engine = new SearchEngine(() -> idx, changes);
    }

    private static List<String> names(SearchResult r) {
        return r.hits().stream().map(h -> h.path().getFileName().toString()).toList();
    }

    @Test void prefixMatchesComeFirst() {
        assertEquals(List.of("Skype", "sky.txt", "disk.log"), names(engine.search("sk", false, 100)));
    }

    @Test void matchingIgnoresCase() {
        assertEquals(names(engine.search("sk", false, 100)), names(engine.search("SK", false, 100)));
    }

    @Test void allTermsMustMatch() {
        assertEquals(List.of("sky.txt"), names(engine.search("sk txt", false, 100)));
    }

    @Test void foldersOnlyFiltersFiles() {
        assertEquals(List.of("Skype"), names(engine.search("sk", true, 100)));
    }

    @Test void limitCapsHitsButCountsAll() {
        SearchResult r = engine.search("sk", false, 1);
        assertEquals(1, r.hits().size());
        assertEquals(3, r.totalMatches());
        assertEquals("Skype", names(r).get(0));
    }

    @Test void blankQueryReturnsNothing() {
        SearchResult r = engine.search("   ", false, 100);
        assertTrue(r.hits().isEmpty());
        assertEquals(0, r.totalMatches());
    }

    @Test void liveAddedAppearsAndRemovedDisappears() {
        changes.added(root.resolve("skate.png"), false);
        changes.removed(root.resolve("sky.txt"));
        List<String> n = names(engine.search("sk", false, 100));
        assertTrue(n.contains("skate.png"));
        assertFalse(n.contains("sky.txt"));
    }

    @Test void hitsReportDirectoryFlag() {
        SearchHit skype = engine.search("skype", false, 10).hits().get(0);
        assertTrue(skype.directory());
        assertEquals(root.resolve("Skype"), skype.path());
    }

    @Test void liveAddedDuplicateOfIndexedPathAppearsOnce() {
        changes.added(root.resolve("sky.txt"), false);
        assertEquals(1, names(engine.search("sky.txt", false, 100)).size());
    }
}

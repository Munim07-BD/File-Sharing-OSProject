package com.osproject.fileshare.ui;

import com.osproject.fileshare.index.FileIndex;
import com.osproject.fileshare.index.FileIndexBuilder;
import com.osproject.fileshare.index.LiveChanges;
import com.osproject.fileshare.search.SearchEngine;
import com.osproject.fileshare.search.SearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SearchControllerTest {

    @TempDir Path root;
    SearchEngine engine;

    @BeforeEach void setUp() throws IOException {
        Files.writeString(root.resolve("sky.txt"), "x");
        Files.writeString(root.resolve("song.mp3"), "x");
        Files.createDirectories(root.resolve("Skype"));
        FileIndex idx = new FileIndexBuilder(List.of(root), Set.of(), 1).build(n -> {});
        engine = new SearchEngine(() -> idx, new LiveChanges());
    }

    private static boolean allContain(SearchResult r, String term) {
        return r.hits().stream().allMatch(h -> h.path().getFileName().toString().toLowerCase(Locale.ROOT).contains(term));
    }

    @Test void staleResultIsDropped() {
        List<Runnable> queued = new ArrayList<>();
        List<SearchResult> got = new ArrayList<>();
        SearchController c = new SearchController(engine, queued::add, got::add);
        c.queryChanged("s", false);
        c.queryChanged("sk", false);
        queued.get(1).run();   // the newer search finishes first
        queued.get(0).run();   // the older one finishes late and must be ignored
        assertEquals(1, got.size());
        assertFalse(got.get(0).hits().isEmpty());
        assertTrue(allContain(got.get(0), "sk"));
    }

    @Test void latestResultIsDelivered() {
        List<Runnable> queued = new ArrayList<>();
        List<SearchResult> got = new ArrayList<>();
        SearchController c = new SearchController(engine, queued::add, got::add);
        c.queryChanged("so", false);
        queued.get(0).run();
        assertEquals(1, got.size());
        assertTrue(allContain(got.get(0), "so"));
    }

    @Test void foldersOnlyIsPassedThrough() {
        List<Runnable> queued = new ArrayList<>();
        List<SearchResult> got = new ArrayList<>();
        SearchController c = new SearchController(engine, queued::add, got::add);
        c.queryChanged("sk", true);
        queued.get(0).run();
        assertTrue(got.get(0).hits().stream().allMatch(h -> h.directory()));
        assertEquals(1, got.get(0).hits().size());
    }
}

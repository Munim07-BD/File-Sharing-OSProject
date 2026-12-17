package com.osproject.fileshare.ui;

import com.osproject.fileshare.search.SearchHit;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class IndexChangeWatchTest {

    @Test void sameIndexIsNotAChangeEvenIfStatusTextChanges() {
        Object index = new Object();
        IndexChangeWatch watch = new IndexChangeWatch(() -> index);
        assertFalse(watch.changedSinceLastCheck());
        assertFalse(watch.changedSinceLastCheck());
    }

    @Test void swappedIndexIsReportedOnce() {
        AtomicReference<Object> index = new AtomicReference<>(new Object());
        IndexChangeWatch watch = new IndexChangeWatch(index::get);
        index.set(new Object());
        assertTrue(watch.changedSinceLastCheck());
        assertFalse(watch.changedSinceLastCheck());
    }

    @Test void rowOfFindsTheSamePathInNewHits() {
        Path a = Path.of("C:\\a");
        Path b = Path.of("C:\\b");
        List<SearchHit> hits = List.of(new SearchHit(a, true), new SearchHit(b, true));
        assertEquals(1, FolderPickerDialog.rowOf(hits, Path.of("C:\\b")));
        assertEquals(-1, FolderPickerDialog.rowOf(hits, Path.of("C:\\c")));
        assertEquals(-1, FolderPickerDialog.rowOf(hits, null));
    }
}

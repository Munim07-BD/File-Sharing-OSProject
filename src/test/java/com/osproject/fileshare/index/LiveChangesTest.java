package com.osproject.fileshare.index;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LiveChangesTest {

    private final Path a = Path.of("C:\\a.txt");
    private final Path b = Path.of("C:\\b");

    @Test void clearBeforeKeepsLaterChanges() {
        LiveChanges c = new LiveChanges();
        c.added(a, false);
        long m = c.mark();
        c.added(b, true);
        c.clearBefore(m);
        assertEquals(Map.of(b, true), c.addedSnapshot());
    }

    @Test void removingUnAddsAndAddingUnRemoves() {
        LiveChanges c = new LiveChanges();
        c.added(a, false);
        c.removed(a);
        assertTrue(c.addedSnapshot().isEmpty());
        assertEquals(Set.of(a), c.removedSnapshot());
        c.added(a, false);
        assertTrue(c.removedSnapshot().isEmpty());
        assertEquals(Map.of(a, false), c.addedSnapshot());
    }

    @Test void clearBeforeAlsoClearsOldRemovals() {
        LiveChanges c = new LiveChanges();
        c.removed(a);
        long m = c.mark();
        c.removed(b);
        c.clearBefore(m);
        assertEquals(Set.of(b), c.removedSnapshot());
    }
}

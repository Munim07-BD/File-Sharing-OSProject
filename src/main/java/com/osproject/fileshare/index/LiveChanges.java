package com.osproject.fileshare.index;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Files created or deleted since the last full crawl, as reported by the OS watcher.
 *
 * <p>Written by the watcher thread and read by search threads at the same time, so it is
 * backed by concurrent maps. Every change gets a sequence number, which lets a finished
 * re-crawl drop only the changes it already contains ({@link #mark()} before the crawl,
 * {@link #clearBefore(long)} after it).
 */
public final class LiveChanges {

    private record Added(boolean directory, long seq) {}

    private final AtomicLong sequence = new AtomicLong();
    private final ConcurrentHashMap<Path, Added> added = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Path, Long> removed = new ConcurrentHashMap<>();

    public void added(Path p, boolean directory) {
        long seq = sequence.incrementAndGet();
        removed.remove(p);
        added.put(p, new Added(directory, seq));
    }

    public void removed(Path p) {
        long seq = sequence.incrementAndGet();
        added.remove(p);
        removed.put(p, seq);
    }

    /** Path to directory flag, for every path added since the last clear. */
    public Map<Path, Boolean> addedSnapshot() {
        Map<Path, Boolean> copy = new HashMap<>();
        added.forEach((p, a) -> copy.put(p, a.directory()));
        return copy;
    }

    public Set<Path> removedSnapshot() {
        return Set.copyOf(removed.keySet());
    }

    /** A marker: every change recorded so far has a sequence number at or below it. */
    public long mark() {
        return sequence.get();
    }

    /** Forgets the changes recorded at or before {@code mark}; later ones are kept. */
    public void clearBefore(long mark) {
        added.entrySet().removeIf(e -> e.getValue().seq() <= mark);
        removed.entrySet().removeIf(e -> e.getValue() <= mark);
    }
}

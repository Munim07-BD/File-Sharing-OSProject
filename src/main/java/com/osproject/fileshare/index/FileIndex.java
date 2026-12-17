package com.osproject.fileshare.index;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Deque;

/**
 * Immutable snapshot of every file and folder that was found on disk.
 *
 * <p>Entries are stored as parallel arrays instead of one object per file, so that a
 * whole drive (often more than a million entries) fits in memory. Full paths are not
 * stored: an entry only knows its own name and its parent's id, and {@link #pathOf(int)}
 * rebuilds the path on demand.
 *
 * <p>Invariant: {@code parents[i] == -1} for drive roots, otherwise {@code parents[i] < i}.
 */
public final class FileIndex {

    public static final FileIndex EMPTY = new FileIndex(new String[0], new int[0], new BitSet());

    private final String[] names;
    private final int[] parents;
    private final BitSet directories;

    public FileIndex(String[] names, int[] parents, BitSet directories) {
        if (names.length != parents.length) {
            throw new IllegalArgumentException("names and parents differ in length");
        }
        for (int i = 0; i < parents.length; i++) {
            if (parents[i] >= i || parents[i] < -1) {
                throw new IllegalArgumentException("parent of entry " + i + " must come before it");
            }
        }
        this.names = names;
        this.parents = parents;
        this.directories = (BitSet) directories.clone();
    }

    public int size() {
        return names.length;
    }

    public String name(int id) {
        return names[id];
    }

    public int parent(int id) {
        return parents[id];
    }

    public boolean isDirectory(int id) {
        return directories.get(id);
    }

    /** Rebuilds the full path of an entry by walking up to its drive root. */
    public Path pathOf(int id) {
        Deque<String> parts = new ArrayDeque<>();
        int cur = id;
        while (parents[cur] != -1) {
            parts.push(names[cur]);
            cur = parents[cur];
        }
        return Path.of(names[cur], parts.toArray(String[]::new));
    }
}

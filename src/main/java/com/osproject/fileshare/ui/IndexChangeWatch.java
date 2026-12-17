package com.osproject.fileshare.ui;

import java.util.function.Supplier;

/**
 * Tells the picker when the index it searches has been replaced (the background crawl
 * finished), so it can re-run the current query once. Compares object identity: the
 * status text changes constantly during a crawl, but the index is swapped only at the end.
 */
final class IndexChangeWatch {

    private final Supplier<?> current;
    private Object last;

    IndexChangeWatch(Supplier<?> current) {
        this.current = current;
        this.last = current.get();
    }

    /** True once after each swap of the index object. */
    boolean changedSinceLastCheck() {
        Object now = current.get();
        if (now == last) return false;
        last = now;
        return true;
    }
}

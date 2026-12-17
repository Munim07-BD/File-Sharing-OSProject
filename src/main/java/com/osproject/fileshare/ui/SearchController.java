package com.osproject.fileshare.ui;

import com.osproject.fileshare.search.SearchEngine;
import com.osproject.fileshare.search.SearchResult;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Runs picker searches in the background and delivers only the newest result.
 *
 * <p>Each keystroke starts a search with a higher sequence number. Searches can finish out
 * of order (a short query like "s" matches more names and can take longer than "sk"), so
 * a result is dropped unless its sequence number is still the latest when it finishes.
 */
public final class SearchController {

    /** Most rows the picker shows; the status line still reports the full match count. */
    public static final int LIMIT = 1_000;

    private final SearchEngine engine;
    private final Executor executor;
    private final Consumer<SearchResult> onResult;
    private final AtomicLong latest = new AtomicLong();

    public SearchController(SearchEngine engine, Executor executor, Consumer<SearchResult> onResult) {
        this.engine = engine;
        this.executor = executor;
        this.onResult = onResult;
    }

    public void queryChanged(String query, boolean foldersOnly) {
        long seq = latest.incrementAndGet();
        executor.execute(() -> {
            if (seq != latest.get()) return; // superseded before it even started
            SearchResult result = engine.search(query, foldersOnly, LIMIT);
            if (seq == latest.get()) onResult.accept(result);
        });
    }
}

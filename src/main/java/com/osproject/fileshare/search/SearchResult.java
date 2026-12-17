package com.osproject.fileshare.search;

import java.util.List;

/**
 * The best {@code hits} (at most the requested limit), how many entries matched in total,
 * and how long the search took.
 */
public record SearchResult(List<SearchHit> hits, int totalMatches, long elapsedNanos) {

    public static SearchResult empty() {
        return new SearchResult(List.of(), 0, 0);
    }
}

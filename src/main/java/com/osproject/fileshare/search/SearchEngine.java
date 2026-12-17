package com.osproject.fileshare.search;

import com.osproject.fileshare.index.FileIndex;
import com.osproject.fileshare.index.LiveChanges;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Everything-style search over the index.
 *
 * <p>Rules: the query is split on whitespace, and a name matches when it contains every
 * term, ignoring case. Names that start with the first term rank first. Within a rank,
 * shorter names come first, then alphabetical order.
 *
 * <p>The scan runs on all CPU cores (a parallel stream). Each worker keeps only its best
 * {@code limit} candidates in a bounded heap, so a one-letter query that matches a million
 * files never sorts a million entries.
 */
public final class SearchEngine {

    private static final Comparator<Candidate> ORDER = Comparator
            .comparingInt(Candidate::rank)
            .thenComparingInt(c -> c.name().length())
            .thenComparing(Candidate::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Candidate::name);

    private final Supplier<FileIndex> index;
    private final LiveChanges changes;

    public SearchEngine(Supplier<FileIndex> index, LiveChanges changes) {
        this.index = index;
        this.changes = changes;
    }

    /** The index searches run against right now (replaced when a crawl finishes). */
    public FileIndex currentIndex() {
        return index.get();
    }

    public SearchResult search(String query, boolean foldersOnly, int limit) {
        long start = System.nanoTime();
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty() || limit <= 0) return SearchResult.empty();
        String[] terms = trimmed.toLowerCase(Locale.ROOT).split("\\s+");

        FileIndex idx = index.get();
        Set<Path> removed = changes.removedSnapshot();
        Map<Path, Boolean> added = changes.addedSnapshot();
        // Rebuilding a full path is expensive, so it is done only for a match whose *name*
        // equals the name of a removed path.
        Set<String> removedNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Path p : removed) {
            if (p.getFileName() != null) removedNames.add(p.getFileName().toString());
        }

        Top top = IntStream.range(0, idx.size()).parallel().collect(
                () -> new Top(limit),
                (acc, id) -> {
                    if (foldersOnly && !idx.isDirectory(id)) return;
                    String name = idx.name(id);
                    int rank = rank(name, terms);
                    if (rank < 0) return;
                    if (removedNames.contains(name) && removed.contains(idx.pathOf(id))) return;
                    acc.offer(new Candidate(rank, name, id, null, idx.isDirectory(id)));
                },
                Top::merge);

        int total = top.count;
        List<Candidate> candidates = new ArrayList<>(top.heap);
        for (Map.Entry<Path, Boolean> e : added.entrySet()) {
            if (foldersOnly && !e.getValue()) continue;
            Path fileName = e.getKey().getFileName();
            String name = fileName == null ? e.getKey().toString() : fileName.toString();
            int rank = rank(name, terms);
            if (rank < 0) continue;
            candidates.add(new Candidate(rank, name, -1, e.getKey(), e.getValue()));
            total++;
        }
        candidates.sort(ORDER);

        // A live-added path may also be in the index; keep the first occurrence only.
        LinkedHashSet<Path> seen = new LinkedHashSet<>();
        List<SearchHit> hits = new ArrayList<>();
        for (Candidate c : candidates) {
            if (hits.size() == limit) break;
            Path p = c.path() != null ? c.path() : idx.pathOf(c.id());
            if (seen.add(p)) {
                hits.add(new SearchHit(p, c.directory()));
            } else {
                total--;
            }
        }
        return new SearchResult(List.copyOf(hits), total, System.nanoTime() - start);
    }

    /** 0 if the name starts with the first term, 1 if it only contains every term, -1 if no match. */
    static int rank(String name, String[] terms) {
        for (String t : terms) {
            if (!containsIgnoreCase(name, t)) return -1;
        }
        return name.regionMatches(true, 0, terms[0], 0, terms[0].length()) ? 0 : 1;
    }

    /** Case-insensitive "contains" without allocating a lowercase copy of every name. */
    private static boolean containsIgnoreCase(String name, String lowerTerm) {
        int max = name.length() - lowerTerm.length();
        for (int i = 0; i <= max; i++) {
            if (name.regionMatches(true, i, lowerTerm, 0, lowerTerm.length())) return true;
        }
        return false;
    }

    private record Candidate(int rank, String name, int id, Path path, boolean directory) {}

    /** Per-worker best-N heap (worst candidate on top) plus a count of every match. */
    private static final class Top {
        final int limit;
        final PriorityQueue<Candidate> heap;
        int count;

        Top(int limit) {
            this.limit = limit;
            this.heap = new PriorityQueue<>(ORDER.reversed());
        }

        void offer(Candidate c) {
            count++;
            keep(c);
        }

        private void keep(Candidate c) {
            if (heap.size() < limit) {
                heap.add(c);
            } else if (ORDER.compare(c, heap.peek()) < 0) {
                heap.poll();
                heap.add(c);
            }
        }

        void merge(Top other) {
            count += other.count;
            for (Candidate c : other.heap) keep(c);
        }
    }
}

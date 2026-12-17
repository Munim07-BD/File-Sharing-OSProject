package com.osproject.fileshare;

import com.osproject.fileshare.index.FileIndex;
import com.osproject.fileshare.index.FileIndexBuilder;
import com.osproject.fileshare.index.IndexStore;
import com.osproject.fileshare.index.IndexWatcher;
import com.osproject.fileshare.index.LiveChanges;
import com.osproject.fileshare.search.SearchEngine;
import com.osproject.fileshare.ui.MainWindow;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Starts the app: shows the window at once, then loads the saved index and re-crawls the
 * drives in the background. Searches use whichever index is newest; the swap from the old
 * index to the new one is a single atomic reference update, so a search never sees a
 * half-built index.
 */
public final class App {

    private App() {}

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // Fall back to the default look and feel.
        }

        IndexStore store = new IndexStore(IndexStore.defaultFile());
        AtomicReference<FileIndex> index = new AtomicReference<>(FileIndex.EMPTY);
        AtomicReference<String> status = new AtomicReference<>("Loading index…");
        LiveChanges changes = new LiveChanges();
        SearchEngine engine = new SearchEngine(index::get, changes);
        List<Path> drives = FileIndexBuilder.localDrives();
        IndexWatcher watcher = new IndexWatcher(drives, changes);

        SwingUtilities.invokeLater(() -> new MainWindow(engine, status::get, () -> {
            watcher.close();
            System.exit(0);
        }).show());

        Thread indexer = new Thread(() -> buildIndex(store, index, status, changes, drives, watcher), "index-builder");
        indexer.setDaemon(true);
        indexer.start();
    }

    private static void buildIndex(IndexStore store, AtomicReference<FileIndex> index, AtomicReference<String> status,
                                   LiveChanges changes, List<Path> drives, IndexWatcher watcher) {
        int saved = store.load().map(cached -> {
            index.set(cached);
            return cached.size();
        }).orElse(0);
        status.set(saved > 0 ? String.format("Index: %,d items (saved) · refreshing…", saved) : "Indexing…");

        // Watch first, then mark: a change made while the crawl runs is kept even if the crawl missed it.
        try {
            watcher.start();
        } catch (IOException e) {
            System.getLogger(App.class.getName()).log(System.Logger.Level.WARNING, "Live updates off: " + e);
        }
        long mark = changes.mark();
        long start = System.nanoTime();
        String savedNote = saved > 0 ? String.format(" (searching saved index of %,d)", saved) : "";
        FileIndex fresh;
        try {
            fresh = new FileIndexBuilder(drives, FileIndexBuilder.DEFAULT_EXCLUDED,
                    Runtime.getRuntime().availableProcessors())
                    .build(n -> status.set(String.format("Indexing… %,d items", n) + savedNote));
        } catch (RuntimeException | Error e) {
            // Keep searching whatever index there is, and say why it is not fresh
            // (an OutOfMemoryError on a huge drive is the likeliest Error here).
            status.set((saved > 0 ? String.format("Index: %,d items (saved) · ", saved) : "")
                    + "indexing failed: " + e.getMessage());
            System.getLogger(App.class.getName()).log(System.Logger.Level.ERROR, "Indexing failed", e);
            return;
        }
        index.set(fresh);
        changes.clearBefore(mark);
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;
        String done = String.format("Index: %,d items · built in %d s", fresh.size(), seconds);
        status.set(done);
        try {
            store.save(fresh);
        } catch (IOException e) {
            status.set(done + " (not saved: " + e.getMessage() + ")");
        }
    }
}

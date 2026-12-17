package com.osproject.fileshare.index;

import com.sun.nio.file.ExtendedWatchEventModifier;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps the index fresh between crawls by listening to the operating system's file-change
 * notifications.
 *
 * <p>On Windows, {@link WatchService} with the {@code FILE_TREE} modifier is implemented
 * with {@code ReadDirectoryChangesW}: the kernel reports changes anywhere under a drive
 * asynchronously, so nothing has to be polled. Events go into {@link LiveChanges}, which
 * the search engine merges with the last full index.
 */
public final class IndexWatcher implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(IndexWatcher.class.getName());

    private final List<Path> roots;
    private final LiveChanges changes;
    private final Map<WatchKey, Path> keyRoots = new ConcurrentHashMap<>();
    private WatchService service;
    private Thread thread;

    public IndexWatcher(List<Path> roots, LiveChanges changes) {
        this.roots = List.copyOf(roots);
        this.changes = changes;
    }

    /** Registers every root that can be watched and starts the daemon thread "index-watcher". */
    public synchronized void start() throws IOException {
        if (service != null) return;
        service = FileSystems.getDefault().newWatchService();
        for (Path root : roots) {
            try {
                WatchKey key = root.register(service,
                        new WatchEvent.Kind<?>[]{StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_DELETE},
                        ExtendedWatchEventModifier.FILE_TREE);
                keyRoots.put(key, root);
            } catch (IOException | UnsupportedOperationException e) {
                LOG.log(System.Logger.Level.WARNING, "Not watching " + root + ": " + e);
            }
        }
        thread = new Thread(this::run, "index-watcher");
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        WatchService ws = service;
        try {
            while (true) {
                WatchKey key = ws.take();
                Path root = keyRoots.get(key);
                for (WatchEvent<?> event : key.pollEvents()) {
                    if (root == null || event.kind() == StandardWatchEventKinds.OVERFLOW) continue;
                    Path p = root.resolve((Path) event.context());
                    if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE) {
                        changes.added(p, Files.isDirectory(p));
                    } else if (event.kind() == StandardWatchEventKinds.ENTRY_DELETE) {
                        changes.removed(p);
                    }
                }
                if (!key.reset()) keyRoots.remove(key);
            }
        } catch (InterruptedException | ClosedWatchServiceException e) {
            // Shutting down.
        }
    }

    @Override
    public synchronized void close() {
        if (service == null) return;
        try {
            service.close();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Closing watcher: " + e);
        }
        if (thread != null) thread.interrupt();
    }
}

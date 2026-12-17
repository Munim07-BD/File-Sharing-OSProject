package com.osproject.fileshare.copy;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.EnumSet;
import java.util.Set;

/**
 * Copies a file one byte range ("chunk") at a time, so the scheduler can switch to
 * another job between chunks.
 *
 * <p>Bytes move with {@link FileChannel#transferTo}, which avoids copying the data through a
 * buffer in the Java heap. (On Linux a file-to-file transfer can be done inside the kernel; on
 * Windows the JDK uses a memory-mapped transfer instead.) Data goes into {@code <target>.fileshare-part}, which is renamed to the
 * real name only when the file is complete, so a cancelled or failed copy never leaves a
 * half-written file under the real name.
 */
public final class ChunkCopier {

    public static final String PART_SUFFIX = ".fileshare-part";

    private ChunkCopier() {}

    public static Path partFile(FileTask t) {
        return t.target().resolveSibling(t.target().getFileName() + PART_SUFFIX);
    }

    /**
     * Copies up to {@code maxBytes} starting at {@code offset}; returns the bytes copied,
     * or 0 at end of file. Starting at offset 0 creates the part file (or truncates a stale one).
     */
    public static long copyChunk(FileTask t, long offset, long maxBytes) throws IOException {
        Set<StandardOpenOption> options = EnumSet.of(StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        if (offset == 0) options.add(StandardOpenOption.TRUNCATE_EXISTING);
        try (FileChannel in = FileChannel.open(t.source(), StandardOpenOption.READ);
             FileChannel out = FileChannel.open(partFile(t), options)) {
            long size = in.size();
            out.position(offset);
            long done = 0;
            while (done < maxBytes && offset + done < size) {
                long n = in.transferTo(offset + done, Math.min(maxBytes - done, size - offset - done), out);
                if (n <= 0) break;
                done += n;
            }
            return done;
        }
    }

    /** Renames the part file to the real name (replacing an older file) and keeps the source's modified time. */
    public static void finish(FileTask t) throws IOException {
        Path part = partFile(t);
        if (!Files.exists(part)) {
            Files.createFile(part); // a zero-byte source that never had a chunk copied
        }
        try {
            Files.move(part, t.target(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(part, t.target(), StandardCopyOption.REPLACE_EXISTING);
        }
        Files.setLastModifiedTime(t.target(), Files.getLastModifiedTime(t.source()));
    }

    /** Deletes the part file; errors are ignored because this runs while cleaning up. */
    public static void abort(FileTask t) {
        try {
            Files.deleteIfExists(partFile(t));
        } catch (IOException ignored) {
            // Nothing more can be done; the part file name makes the leftover obvious.
        }
    }
}

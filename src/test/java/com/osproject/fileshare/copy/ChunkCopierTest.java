package com.osproject.fileshare.copy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ChunkCopierTest {

    private static final long MIB = 1_048_576;

    @TempDir Path tmp;

    private FileTask task(int size) throws IOException {
        byte[] data = new byte[size];
        new Random(42).nextBytes(data);
        Path src = Files.write(tmp.resolve("src.bin"), data);
        Files.createDirectories(tmp.resolve("out"));
        return new FileTask(src, tmp.resolve("out/dst.bin"), size);
    }

    @Test void copiesFileInChunks() throws IOException {
        FileTask t = task(3_500_000);
        long offset = 0;
        int calls = 0;
        long n;
        while ((n = ChunkCopier.copyChunk(t, offset, MIB)) > 0) {
            assertTrue(n <= MIB);
            offset += n;
            calls++;
        }
        ChunkCopier.finish(t);
        assertEquals(4, calls);
        assertEquals(3_500_000, offset);
        assertEquals(-1, Files.mismatch(t.source(), t.target()));
        assertFalse(Files.exists(ChunkCopier.partFile(t)));
    }

    @Test void zeroByteFileIsCreated() throws IOException {
        FileTask t = task(0);
        assertEquals(0, ChunkCopier.copyChunk(t, 0, MIB));
        ChunkCopier.finish(t);
        assertTrue(Files.exists(t.target()));
        assertEquals(0, Files.size(t.target()));
    }

    @Test void finishPreservesLastModifiedTime() throws IOException {
        FileTask t = task(1000);
        FileTime when = FileTime.from(Instant.parse("2020-01-02T03:04:05Z"));
        Files.setLastModifiedTime(t.source(), when);
        ChunkCopier.copyChunk(t, 0, MIB);
        ChunkCopier.finish(t);
        assertEquals(when, Files.getLastModifiedTime(t.target()));
    }

    @Test void targetAbsentUntilFinish() throws IOException {
        FileTask t = task(2_000_000);
        ChunkCopier.copyChunk(t, 0, MIB);
        assertFalse(Files.exists(t.target()));
        assertTrue(Files.exists(ChunkCopier.partFile(t)));
        assertTrue(ChunkCopier.partFile(t).toString().endsWith(ChunkCopier.PART_SUFFIX));
    }

    @Test void abortDeletesPartFile() throws IOException {
        FileTask t = task(2_000_000);
        ChunkCopier.copyChunk(t, 0, MIB);
        ChunkCopier.abort(t);
        assertFalse(Files.exists(ChunkCopier.partFile(t)));
        assertFalse(Files.exists(t.target()));
    }

    @Test void finishReplacesExistingTarget() throws IOException {
        FileTask t = task(1000);
        Files.writeString(t.target(), "old content");
        ChunkCopier.copyChunk(t, 0, MIB);
        ChunkCopier.finish(t);
        assertEquals(-1, Files.mismatch(t.source(), t.target()));
    }

    @Test void restartingAtZeroTruncatesStalePart() throws IOException {
        FileTask t = task(1000);
        Files.write(ChunkCopier.partFile(t), new byte[5000]);
        ChunkCopier.copyChunk(t, 0, MIB);
        ChunkCopier.finish(t);
        assertEquals(1000, Files.size(t.target()));
    }
}

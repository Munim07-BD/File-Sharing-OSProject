package com.osproject.fileshare.copy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ShareServiceTest {

    @TempDir Path tmp;
    Path src;
    Path dst;

    @BeforeEach void setUp() throws IOException {
        src = Files.createDirectories(tmp.resolve("src"));
        Files.write(src.resolve("big.bin"), new byte[3 * 1_048_576]);
        dst = Files.createDirectories(tmp.resolve("dst"));
    }

    @Test void validPairWithSpaceGivesPlan() {
        ShareService.Prepared p = ShareService.prepare(src, dst, ConflictPolicy.SKIP, path -> Long.MAX_VALUE);
        assertTrue(p.ok());
        assertEquals(List.of(), p.errors());
        assertEquals(3 * 1_048_576, p.plan().totalBytes());
    }

    @Test void validationErrorsStopBeforePlanning() {
        ShareService.Prepared p = ShareService.prepare(src, src.resolve("inner"), ConflictPolicy.SKIP, path -> Long.MAX_VALUE);
        assertFalse(p.ok());
        assertNull(p.plan());
        assertEquals(List.of("Destination folder does not exist."), p.errors());
    }

    @Test void notEnoughSpaceIsRefused() {
        ShareService.Prepared p = ShareService.prepare(src, dst, ConflictPolicy.SKIP, path -> 1_048_576);
        assertFalse(p.ok());
        assertEquals(List.of("Not enough space: need 3 MB, 1 MB free."), p.errors());
        assertFalse(Files.exists(dst.resolve("src")), "nothing may be created when refused");
    }

    @Test void spaceIsCheckedOnTheDestination() {
        Path[] asked = new Path[1];
        ShareService.prepare(src, dst, ConflictPolicy.SKIP, path -> {
            asked[0] = path;
            return Long.MAX_VALUE;
        });
        assertEquals(dst, asked[0]);
    }

    @Test void bytesReservedByQueuedJobsAreNotFree() {
        // 10 MB free, but 8 MB are already promised to jobs in the queue: a 3 MB share does not fit.
        ShareService.Prepared p = ShareService.prepare(src, dst, ConflictPolicy.SKIP, path -> 10 * 1_048_576L,
                8 * 1_048_576L);
        assertFalse(p.ok());
        assertEquals(List.of("Not enough space: need 3 MB, 2 MB free."), p.errors());
    }

    @Test void unreadableFreeSpaceIsReported() {
        ShareService.Prepared p = ShareService.prepare(src, dst, ConflictPolicy.SKIP, path -> -1);
        assertFalse(p.ok());
        assertEquals(List.of("Cannot read free space on the destination drive."), p.errors());
    }
}

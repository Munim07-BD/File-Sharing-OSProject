package com.osproject.fileshare.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class TypedPathTest {

    private static final Path ABS = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath();

    @Test
    void acceptsAbsolutePathAsTyped() {
        assertEquals(ABS, TypedPath.parse(ABS.toString()).orElseThrow());
    }

    @Test
    void ignoresSurroundingSpacesAndCopyAsPathQuotes() {
        assertEquals(ABS, TypedPath.parse("  \"" + ABS + "\"  ").orElseThrow());
    }

    @Test
    void blankOrErasedTextMeansNoFolder() {
        assertTrue(TypedPath.parse("").isEmpty());
        assertTrue(TypedPath.parse("   ").isEmpty());
        assertTrue(TypedPath.parse("\"\"").isEmpty());
        assertTrue(TypedPath.parse(null).isEmpty());
    }

    @Test
    void relativePathIsRejected() {
        assertTrue(TypedPath.parse("Movies").isEmpty());
    }

    @Test
    void invalidPathIsRejected() {
        assertTrue(TypedPath.parse("C:\\bad\u0000name").isEmpty());
    }
}

package com.osproject.fileshare.ui;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;

/** Turns what the user typed or pasted into a folder field into a path. */
final class TypedPath {

    private TypedPath() {}

    /**
     * The absolute path in {@code text}, or empty if the text is blank, not a valid path, or relative
     * (a relative path would depend on the app's working folder). Surrounding spaces and the double
     * quotes added by Windows "Copy as path" are ignored. Whether the folder exists is checked later,
     * when the user clicks Share.
     */
    static Optional<Path> parse(String text) {
        if (text == null) return Optional.empty();
        String t = text.strip();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) t = t.substring(1, t.length() - 1).strip();
        if (t.isEmpty()) return Optional.empty();
        try {
            Path p = Path.of(t);
            return p.isAbsolute() ? Optional.of(p) : Optional.empty();
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }
}

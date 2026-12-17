package com.osproject.fileshare;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Test helper: creates a directory link, falling back to a Windows junction. */
public final class TestLinks {

    private TestLinks() {}

    /** Symbolic link if allowed; otherwise a Windows junction, which needs no special rights. */
    public static boolean createLinkOrJunction(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            if (!System.getProperty("os.name").toLowerCase().contains("win")) return false;
        }
        try {
            Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor() == 0 && Files.exists(link);
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}

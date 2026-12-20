package com.osproject.fileshare.copy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Checks a source/destination pair before anything is copied. */
public final class CopyValidator {

    private static final long MB = 1_048_576;

    private CopyValidator() {}

    /** Problems with the pair, as messages for the user; an empty list means it is fine. */
    public static List<String> validate(Path source, Path destinationRoot) {
        List<String> errors = new ArrayList<>();
        if (!Files.exists(source)) {
            errors.add("Source file or folder does not exist.");
        } else if (!Files.isDirectory(source) && !Files.isRegularFile(source)) {
            errors.add("Source must be a file or a folder.");
        } else if (source.getFileName() == null) {
            errors.add("Pick a folder, not a whole drive.");
        }
        if (!Files.exists(destinationRoot)) {
            errors.add("Destination folder does not exist.");
        } else if (!Files.isDirectory(destinationRoot)) {
            errors.add("Destination must be a folder.");
        }
        if (!errors.isEmpty()) return errors;

        // Compare real paths, so letter case, "..", and junctions cannot hide the same folder.
        try {
            Path realSource = source.toRealPath();
            Path realDest = destinationRoot.toRealPath();
            if (Files.isRegularFile(source)) {
                // A file lands in <destination>\<file name>; in its own folder that is the file itself.
                Path target = realDest.resolve(source.getFileName().toString());
                if (Files.exists(target)) target = target.toRealPath();
                if (target.equals(realSource)) errors.add("The file is already in the destination folder.");
            } else if (realSource.equals(realDest)) {
                errors.add("Source and destination are the same folder.");
            } else if (realDest.startsWith(realSource)) {
                errors.add("Destination is inside the source folder.");
            } else {
                // The copy lands in <destination>\<source name>. If that folder is the source or
                // one of its parents (e.g. destination = the source's parent), files would be
                // written into the source itself.
                Path target = realDest.resolve(source.getFileName().toString());
                if (Files.exists(target)) target = target.toRealPath();
                if (realSource.startsWith(target)) errors.add("Destination already contains the source folder.");
            }
        } catch (IOException e) {
            errors.add("Cannot read folder: " + e.getMessage());
        }
        return errors;
    }

    /** A message if {@code usableBytes} cannot hold {@code requiredBytes}. */
    public static Optional<String> checkSpace(long requiredBytes, long usableBytes) {
        if (requiredBytes <= usableBytes) return Optional.empty();
        long neededMb = (requiredBytes + MB - 1) / MB;
        return Optional.of(String.format("Not enough space: need %d MB, %d MB free.", neededMb, usableBytes / MB));
    }
}

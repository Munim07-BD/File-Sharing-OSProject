package com.osproject.fileshare.copy;

import java.nio.file.Path;
import java.util.List;

/**
 * Everything one Share needs: the folders to create (parents first), the files to copy,
 * how many files were skipped because of a name conflict, and the total bytes to copy.
 *
 * <p>{@code sourceKey} and {@code targetKey} are the canonical (real) locations of the source
 * and target folders. Two jobs are compared by these keys, so the same folder reached through
 * a junction or a short 8.3 name is still recognised as the same folder.
 */
public record CopyPlan(Path source, Path targetRoot, List<Path> directories, List<FileTask> files,
                       int skipped, long totalBytes, Path sourceKey, Path targetKey) {

    public CopyPlan {
        directories = List.copyOf(directories);
        files = List.copyOf(files);
    }

    /** A plan whose keys are just the normalised paths (for plans built by hand). */
    public CopyPlan(Path source, Path targetRoot, List<Path> directories, List<FileTask> files,
                    int skipped, long totalBytes) {
        this(source, targetRoot, directories, files, skipped, totalBytes,
                source.toAbsolutePath().normalize(), targetRoot.toAbsolutePath().normalize());
    }
}

package com.osproject.fileshare.copy;

import java.nio.file.Path;
import java.util.List;

/**
 * Everything one Share needs: the folders to create (parents first), the files to copy,
 * how many files were skipped because of a name conflict, and the total bytes to copy.
 */
public record CopyPlan(Path source, Path targetRoot, List<Path> directories, List<FileTask> files,
                       int skipped, long totalBytes) {

    public CopyPlan {
        directories = List.copyOf(directories);
        files = List.copyOf(files);
    }
}

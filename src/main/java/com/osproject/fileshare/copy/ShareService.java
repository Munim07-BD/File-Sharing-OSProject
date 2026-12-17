package com.osproject.fileshare.copy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.ToLongFunction;

/**
 * What the Share button does before a job is queued: check the folders, plan the copy,
 * and make sure the destination drive has room. Nothing is created on disk here.
 */
public final class ShareService {

    /** Either a plan ({@code errors} empty) or the reasons the share was refused ({@code plan} null). */
    public record Prepared(CopyPlan plan, List<String> errors) {
        public Prepared {
            errors = List.copyOf(errors);
        }

        public boolean ok() {
            return plan != null && errors.isEmpty();
        }

        static Prepared refused(List<String> errors) {
            return new Prepared(null, errors);
        }
    }

    private ShareService() {}

    /**
     * @param usableSpace free bytes on the drive holding the given folder; a negative value
     *                    means it could not be read
     */
    public static Prepared prepare(Path source, Path destination, ConflictPolicy policy, ToLongFunction<Path> usableSpace) {
        return prepare(source, destination, policy, usableSpace, 0);
    }

    /**
     * Like {@link #prepare(Path, Path, ConflictPolicy, ToLongFunction)}, but {@code reservedBytes}
     * on the destination drive are already promised to queued or running jobs and do not count as free.
     */
    public static Prepared prepare(Path source, Path destination, ConflictPolicy policy, ToLongFunction<Path> usableSpace,
                                   long reservedBytes) {
        List<String> errors = CopyValidator.validate(source, destination);
        if (!errors.isEmpty()) return Prepared.refused(errors);
        CopyPlan plan;
        try {
            plan = CopyPlanner.plan(source, destination, policy);
        } catch (IOException e) {
            return Prepared.refused(List.of("Cannot read the source folder: " + e.getMessage()));
        }
        long free = usableSpace.applyAsLong(destination);
        if (free < 0) return Prepared.refused(List.of("Cannot read free space on the destination drive."));
        Optional<String> space = CopyValidator.checkSpace(plan.totalBytes(), Math.max(0, free - reservedBytes));
        if (space.isPresent()) return Prepared.refused(List.of(space.get()));
        return new Prepared(plan, List.of());
    }


    /** Free bytes on the drive of {@code folder}, or -1 if the OS cannot tell. */
    public static long usableSpace(Path folder) {
        try {
            return Files.getFileStore(folder).getUsableSpace();
        } catch (IOException e) {
            return -1;
        }
    }
}

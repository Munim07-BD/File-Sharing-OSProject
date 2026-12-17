package com.osproject.fileshare.sched;

import java.nio.file.Path;
import java.util.List;

/**
 * Immutable view of one job at a moment in time.
 *
 * <p>{@code waitingMillis} is the time from submission to first dispatch, and
 * {@code turnaroundMillis} the time from submission to finish. While a job is unfinished,
 * both are measured up to "now". {@code policy} is the scheduling policy that first dispatched
 * the job, or null if it never ran.
 */
public record JobSnapshot(int id, Path source, Path targetRoot, long totalBytes, long copiedBytes,
                          JobState state, List<String> failures, long waitingMillis, long turnaroundMillis,
                          SchedulingPolicy policy) {

    public JobSnapshot {
        failures = List.copyOf(failures);
    }
}

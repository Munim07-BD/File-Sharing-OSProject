package com.osproject.fileshare.metrics;

import com.osproject.fileshare.sched.JobSnapshot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Writes per-job scheduling metrics as CSV, ready for a spreadsheet or the report. */
public final class MetricsLog {

    public static final String HEADER =
            "job_id,policy,total_bytes,waiting_ms,turnaround_ms,throughput_mb_s,files_failed,context_switches";

    private MetricsLog() {}

    /** One row per job, labelled with the policy that dispatched that job ("-" if it never ran). */
    public static void writeCsv(Path file, List<JobSnapshot> jobs, int contextSwitches) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        for (JobSnapshot j : jobs) {
            String policy = j.policy() == null ? "-" : j.policy().name();
            lines.add(j.id() + "," + policy + "," + j.totalBytes() + "," + j.waitingMillis() + ","
                    + j.turnaroundMillis() + "," + throughput(j) + "," + j.failures().size() + "," + contextSwitches);
        }
        Files.write(file, lines, StandardCharsets.UTF_8);
    }

    /** MB per second while the job was actually running (turnaround minus waiting). */
    private static String throughput(JobSnapshot j) {
        long runningMillis = j.turnaroundMillis() - j.waitingMillis();
        double mbPerSecond = runningMillis <= 0 ? 0 : (j.totalBytes() / 1_048_576.0) / (runningMillis / 1000.0);
        return String.format(Locale.ROOT, "%.2f", mbPerSecond);
    }
}

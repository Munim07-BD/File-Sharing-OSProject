package com.osproject.fileshare.metrics;

import com.osproject.fileshare.sched.JobSnapshot;
import com.osproject.fileshare.sched.JobState;
import com.osproject.fileshare.sched.SchedulingPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MetricsLogTest {

    @TempDir Path tmp;

    private static JobSnapshot job(int id, SchedulingPolicy policy, long bytes, List<String> failures,
                                   long waiting, long turnaround) {
        return new JobSnapshot(id, Path.of("C:\\src"), Path.of("D:\\dst\\src"), bytes, bytes,
                JobState.DONE, failures, waiting, turnaround, policy);
    }

    @Test void writesHeaderAndOneRowPerJob() throws IOException {
        Path f = tmp.resolve("m.csv");
        MetricsLog.writeCsv(f, List.of(job(1, SchedulingPolicy.ROUND_ROBIN, 10_485_760, List.of(), 500, 2500),
                job(2, SchedulingPolicy.FCFS, 1_048_576, List.of("x: gone"), 0, 1000)), 3);
        assertEquals(List.of(
                "job_id,policy,total_bytes,waiting_ms,turnaround_ms,throughput_mb_s,files_failed,context_switches",
                "1,ROUND_ROBIN,10485760,500,2500,5.00,0,3",
                "2,FCFS,1048576,0,1000,1.00,1,3"), Files.readAllLines(f));
    }

    @Test void zeroRunningTimeGivesZeroThroughput() throws IOException {
        Path f = tmp.resolve("m.csv");
        MetricsLog.writeCsv(f, List.of(job(1, SchedulingPolicy.FCFS, 100, List.of(), 40, 40)), 0);
        assertEquals("1,FCFS,100,40,40,0.00,0,0", Files.readAllLines(f).get(1));
    }

    @Test void jobThatNeverRanHasNoPolicy() throws IOException {
        Path f = tmp.resolve("m.csv");
        MetricsLog.writeCsv(f, List.of(job(1, null, 100, List.of(), 40, 40)), 0);
        assertEquals("1,-,100,40,40,0.00,0,0", Files.readAllLines(f).get(1));
    }
}

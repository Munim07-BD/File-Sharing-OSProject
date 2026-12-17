package com.osproject.fileshare.sched;

/** How the dispatcher chooses the next copy job, as in CPU scheduling. */
public enum SchedulingPolicy {
    /** First come, first served: jobs run to completion in arrival order. */
    FCFS,
    /** Shortest job first (non-preemptive): the job with the fewest remaining bytes runs next. */
    SJF,
    /** Round robin: each job gets one quantum of bytes, then goes to the back of the queue. */
    ROUND_ROBIN
}

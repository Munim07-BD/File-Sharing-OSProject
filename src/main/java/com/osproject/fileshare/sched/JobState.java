package com.osproject.fileshare.sched;

/** Life cycle of a copy job, like a process: waiting in the ready queue, on the CPU, finished. */
public enum JobState {
    QUEUED,
    RUNNING,
    DONE,
    CANCELLED
}

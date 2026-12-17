package com.osproject.fileshare.copy;

/** What to do when a file with the same name already exists in the destination. */
public enum ConflictPolicy {
    SKIP,
    OVERWRITE,
    KEEP_BOTH
}

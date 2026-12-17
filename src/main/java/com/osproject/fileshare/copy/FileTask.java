package com.osproject.fileshare.copy;

import java.nio.file.Path;

/** One file to copy: where from, where to, and how many bytes. */
public record FileTask(Path source, Path target, long size) {}

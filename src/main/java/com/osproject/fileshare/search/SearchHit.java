package com.osproject.fileshare.search;

import java.nio.file.Path;

/** One search result row. */
public record SearchHit(Path path, boolean directory) {}

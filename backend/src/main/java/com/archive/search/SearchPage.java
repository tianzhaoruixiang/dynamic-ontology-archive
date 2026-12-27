package com.archive.search;

import com.archive.archive.ArchiveListItem;

import java.util.List;

public record SearchPage(
    List<ArchiveListItem> items,
    int total,
    int page,
    int size,
    List<SearchFacet> facets,
    long elapsedMs
) {
    public SearchPage(List<ArchiveListItem> items, int total, int page, int size) {
        this(items, total, page, size, List.of(), 0L);
    }
}

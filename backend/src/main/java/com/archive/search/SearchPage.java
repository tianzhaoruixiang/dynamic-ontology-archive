package com.archive.search;

import com.archive.archive.ArchiveListItem;

import java.util.List;

public record SearchPage(
    List<ArchiveListItem> items,
    int total,
    int page,
    int size
) {
}

package com.archive.archive;

import java.util.Map;

public record ArchiveListItem(
    String iri,
    String type,
    Map<String, Object> publicValues,
    String displayName
) {
}

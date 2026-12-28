package com.archive.archive;

import java.util.Map;

public record ArchiveListItem(
    String iri,
    String type,
    Map<String, Object> publicValues,
    String displayName,
    Map<String, Object> visibleValues
) {
    public ArchiveListItem(
            String iri,
            String type,
            Map<String, Object> publicValues,
            String displayName) {
        this(iri, type, publicValues, displayName, publicValues);
    }

    public ArchiveListItem {
        if (visibleValues == null) {
            visibleValues = publicValues;
        }
    }
}

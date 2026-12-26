package com.archive.archive;

import java.util.Map;

public record ArchiveView(
    String iri,
    String type,
    Map<String, Object> publicValues,
    Map<String, Object> privateValues,
    Map<String, Map<String, Object>> adminPrivateByUser
) {
}

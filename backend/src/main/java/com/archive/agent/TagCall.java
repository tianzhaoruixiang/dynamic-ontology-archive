package com.archive.agent;

import java.util.List;
import java.util.Map;

public record TagCall(
    long userId,
    String iri,
    String type,
    String layer,
    Map<String, Object> properties,
    List<String> existingTags,
    String sourceSummary
) {
}

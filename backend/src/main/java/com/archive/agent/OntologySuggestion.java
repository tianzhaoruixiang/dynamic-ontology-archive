package com.archive.agent;

public record OntologySuggestion(
    String action,
    String type,
    String iri,
    String label,
    String valueType,
    String reason
) {
}

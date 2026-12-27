package com.archive.ontology;

public record PendingFact(
        String id,
        String subjectIri,
        String propertyIri,
        Object value,
        double confidence,
        String evidence,
        String layer,
        Long ownerUserId,
        String sourceBatchId,
        String status) {
}

package com.archive.relation;

public record PersonRelation(
        String iri,
        String fromIri,
        String toIri,
        String type,
        String layer,
        Long ownerUserId,
        double confidence,
        String sourceBatchId,
        boolean reverse) {
}

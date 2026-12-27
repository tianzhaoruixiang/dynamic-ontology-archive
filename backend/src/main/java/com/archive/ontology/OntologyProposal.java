package com.archive.ontology;

public record OntologyProposal(
        String iri,
        String subjectType,
        String proposedName,
        String label,
        String valueType,
        boolean multiValued,
        String status,
        String evidence,
        String rejectReason) {
}

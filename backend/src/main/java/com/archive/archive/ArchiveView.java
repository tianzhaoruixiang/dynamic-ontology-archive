package com.archive.archive;

import java.util.Map;

public record ArchiveView(
    String iri,
    String type,
    Map<String, Object> publicValues,
    Map<String, Object> privateValues,
    Map<String, Map<String, Object>> adminPrivateByUser,
    String ontologyVersion
) {
    public ArchiveView(
            String iri,
            String type,
            Map<String, Object> publicValues,
            Map<String, Object> privateValues,
            Map<String, Map<String, Object>> adminPrivateByUser) {
        this(iri, type, publicValues, privateValues, adminPrivateByUser, null);
    }

    public ArchiveView withOntologyVersion(String version) {
        return new ArchiveView(iri, type, publicValues, privateValues, adminPrivateByUser, version);
    }
}

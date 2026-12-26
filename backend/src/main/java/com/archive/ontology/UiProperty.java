package com.archive.ontology;

public record UiProperty(
    String iri,
    String name,
    String label,
    String valueType,
    boolean multiValued,
    boolean required,
    boolean deprecated,
    String group,
    int order,
    boolean showInDetail,
    boolean showInList,
    boolean searchable
) {
}

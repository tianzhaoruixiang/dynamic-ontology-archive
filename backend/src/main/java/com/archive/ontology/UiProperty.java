package com.archive.ontology;

import java.util.List;

public record UiProperty(
    String iri,
    String name,
    String label,
    String description,
    String valueType,
    boolean multiValued,
    boolean required,
    boolean deprecated,
    String group,
    int order,
    boolean showInDetail,
    boolean showInList,
    boolean searchable,
    List<RecordField> recordFields
) {
}

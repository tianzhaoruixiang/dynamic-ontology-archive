package com.archive.ontology;

import java.util.List;

public record UiSchema(String type, String version, List<UiProperty> properties) {
}

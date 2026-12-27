package com.archive.search;

import java.util.List;

public record SearchFacet(String key, String label, List<SearchFacetOption> options) {
}

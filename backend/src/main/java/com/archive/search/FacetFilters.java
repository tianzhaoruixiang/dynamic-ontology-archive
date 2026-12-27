package com.archive.search;

import com.archive.ontology.OntologyService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FacetFilters {
    public static final String UNKNOWN = "__unknown__";
    public static final String BIRTH_YEAR = "birthYear";
    public static final List<String> KEYS = List.of(
        OntologyService.ARCHIVE_NS + "highestEducation",
        OntologyService.ARCHIVE_NS + "maritalStatus",
        "https://schema.org/nationality",
        OntologyService.ARCHIVE_NS + "religion",
        BIRTH_YEAR,
        "https://schema.org/gender"
    );
    public static final Map<String, String> LABELS = Map.of(
        OntologyService.ARCHIVE_NS + "highestEducation", "最高学历",
        OntologyService.ARCHIVE_NS + "maritalStatus", "婚姻状况",
        "https://schema.org/nationality", "国籍",
        OntologyService.ARCHIVE_NS + "religion", "宗教信仰",
        BIRTH_YEAR, "出生年份",
        "https://schema.org/gender", "性别"
    );
    private static final Set<String> ALLOWED = Set.copyOf(KEYS);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FacetFilters() {
    }

    public static Map<String, List<String>> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> raw = MAPPER.readValue(json, new TypeReference<>() {
            });
            if (raw == null) {
                throw new IllegalArgumentException("facetFilters must be a JSON object");
            }
            return normalize(raw);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("facetFilters must be a JSON object");
        }
    }

    public static Map<String, List<String>> normalize(Map<String, ?> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> parsed = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : raw.entrySet()) {
            String key = entry.getKey();
            if (key == null || !ALLOWED.contains(key)) {
                throw new IllegalArgumentException("facetFilters contains an unknown key");
            }
            if (!(entry.getValue() instanceof List<?> values)) {
                throw new IllegalArgumentException("facetFilters values must be string arrays");
            }
            List<String> selected = new ArrayList<>();
            for (Object value : values) {
                if (!(value instanceof String text)) {
                    throw new IllegalArgumentException("facetFilters values must be string arrays");
                }
                String trimmed = text.trim();
                if (!trimmed.isEmpty() && !selected.contains(trimmed)) {
                    selected.add(trimmed);
                }
            }
            if (!selected.isEmpty()) {
                parsed.put(key, List.copyOf(selected));
            }
        }
        return parsed;
    }
}

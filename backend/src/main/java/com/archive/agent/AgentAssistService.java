package com.archive.agent;

import com.archive.extract.ExtractReview;
import com.archive.extract.ExtractService;
import com.archive.ontology.OntologyService;
import com.archive.ontology.UiSchema;
import com.archive.platform.CurrentUser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class AgentAssistService {
    private final OntologyService ontologyService;
    private final ExtractService extractService;
    private final TaggingJob taggingJob;
    private final OntologyExpert ontologyExpert;
    private final ReviewExpert reviewExpert;
    private final ObjectMapper mapper = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public AgentAssistService(
            OntologyService ontologyService,
            ExtractService extractService,
            TaggingJob taggingJob,
            OntologyExpert ontologyExpert,
            ReviewExpert reviewExpert) {
        this.ontologyService = ontologyService;
        this.extractService = extractService;
        this.taggingJob = taggingJob;
        this.ontologyExpert = ontologyExpert;
        this.reviewExpert = reviewExpert;
    }

    public List<OntologySuggestion> suggestOntology(CurrentUser user, String sourceText) {
        try {
            Map<String, Object> prompt = new LinkedHashMap<>();
            prompt.put("task", "ontology-suggest");
            prompt.put("personSchema", schemaMap(ontologyService.uiSchema("Person")));
            prompt.put("organizationSchema", schemaMap(ontologyService.uiSchema("Organization")));
            prompt.put("sourceText", sourceText == null ? "" : sourceText);
            prompt.put("output", "Return JSON with suggestions only. Do not publish ontology.");
            String raw = ontologyExpert.suggest(user.userId(), mapper.writeValueAsString(prompt));
            JsonNode root = parse(raw, "ontology expert");
            JsonNode suggestions = root.path("suggestions");
            if (!suggestions.isArray()) {
                throw new AgentExpertException("ontology expert returned invalid JSON");
            }
            List<OntologySuggestion> result = new ArrayList<>();
            for (JsonNode item : suggestions) {
                result.add(new OntologySuggestion(
                    text(item, "action"),
                    text(item, "type"),
                    text(item, "iri"),
                    text(item, "label"),
                    text(item, "valueType"),
                    text(item, "reason")));
            }
            return List.copyOf(result);
        } catch (AgentExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AgentExpertException("ontology expert failed: " + ex.getMessage(), ex);
        }
    }

    public ReviewAssistSuggestion assistReview(CurrentUser user, String reviewId, String kind) {
        String normalizedKind = kind == null || kind.isBlank() ? "extract" : kind.trim();
        try {
            Map<String, Object> prompt = new LinkedHashMap<>();
            prompt.put("task", "review-assist");
            prompt.put("kind", normalizedKind);
            prompt.put("reviewId", reviewId);
            if ("tag".equals(normalizedKind)) {
                TagReview review = taggingJob.review(reviewId);
                boolean visible = taggingJob.listReviews(user).stream().anyMatch(item -> reviewId.equals(item.id()))
                    || user.isAdmin();
                if (!visible && "private".equalsIgnoreCase(review.layer())
                    && (review.ownerUserId() == null || review.ownerUserId() != user.userId())) {
                    throw new IllegalArgumentException("tag review not found");
                }
                prompt.put("review", review);
            } else {
                ExtractReview review = findExtractReview(user, reviewId);
                prompt.put("review", review);
            }
            prompt.put("output", "Return JSON with decision, reason, confidence. Do not approve.");
            String raw = reviewExpert.assist(user.userId(), mapper.writeValueAsString(prompt));
            JsonNode root = parse(raw, "review expert");
            return new ReviewAssistSuggestion(
                reviewId,
                normalizedKind,
                text(root, "decision"),
                text(root, "reason"),
                root.path("confidence").asDouble(0));
        } catch (AgentExpertException ex) {
            throw ex;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AgentExpertException("review expert failed: " + ex.getMessage(), ex);
        }
    }

    public String ontologyVersion() {
        return ontologyService.uiSchema("Person").version();
    }

    private ExtractReview findExtractReview(CurrentUser user, String reviewId) {
        for (ExtractReview review : extractService.listReviews(user)) {
            if (review.id().equals(reviewId)) {
                return review;
            }
        }
        throw new IllegalArgumentException("extract review not found");
    }

    private JsonNode parse(String raw, String label) {
        if (raw == null || raw.isBlank()) {
            throw new AgentExpertException(label + " returned empty content");
        }
        try {
            return mapper.readTree(raw);
        } catch (Exception ex) {
            throw new AgentExpertException(label + " returned non-JSON", ex);
        }
    }

    private static Map<String, Object> schemaMap(UiSchema schema) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", schema.type());
        map.put("version", schema.version());
        map.put("properties", schema.properties());
        return map;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText();
    }
}

package com.archive.agent;

import com.archive.extract.ExtractService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentAssistServiceTest {
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void ontologySuggestReturnsSuggestionsWithoutPublishing() {
        OntologyService ontology = OntologyService.loadDefault();
        String version = ontology.uiSchema("Person").version();
        ExtractService extract = ExtractService.inMemory(request -> "{}");
        TaggingJob job = TaggingJob.inMemory(
            new com.archive.archive.ArchiveService(ontology),
            com.archive.tag.TagService.inMemory(new com.archive.archive.ArchiveService(ontology)),
            call -> "{\"tags\":[]}",
            admin,
            0.90);
        AgentAssistService assist = new AgentAssistService(
            ontology,
            extract,
            job,
            (userId, prompt) -> """
                {"suggestions":[{"action":"add","type":"Person","iri":"https://archive.local/ontology/archive#riskLevel","label":"风险等级","valueType":"string","reason":"原文"}]}
                """,
            (userId, prompt) -> "{\"decision\":\"approve\",\"reason\":\"ok\",\"confidence\":0.8}");
        List<OntologySuggestion> suggestions = assist.suggestOntology(admin, "需要风险等级");
        assertEquals(1, suggestions.size());
        assertEquals("风险等级", suggestions.get(0).label());
        assertEquals(version, ontology.uiSchema("Person").version());
        assertTrue(ontology.uiSchema("Person").properties().stream().noneMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void ontologyExpertFailureDoesNotFallback() {
        OntologyService ontology = OntologyService.loadDefault();
        ExtractService extract = ExtractService.inMemory(request -> "{}");
        var archives = new com.archive.archive.ArchiveService(ontology);
        TaggingJob job = TaggingJob.inMemory(
            archives, com.archive.tag.TagService.inMemory(archives), call -> "{\"tags\":[]}", admin, 0.90);
        AgentAssistService assist = new AgentAssistService(
            ontology, extract, job,
            (userId, prompt) -> {
                throw new AgentExpertException("ontology expert failed");
            },
            (userId, prompt) -> "{}");
        assertThrows(AgentExpertException.class, () -> assist.suggestOntology(admin, "x"));
        assertTrue(ontology.uiSchema("Person").properties().stream().noneMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void reviewAssistReturnsSuggestionWithoutApproving() {
        OntologyService ontology = OntologyService.loadDefault();
        ExtractService extract = ExtractService.inMemory(request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.40,"evidence":"赵六"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(java.util.Map.of("text", "赵六")), "private", admin);
        var reviews = extract.listReviews(admin);
        assertFalse(reviews.isEmpty());
        String reviewId = reviews.get(0).id();
        var archives = new com.archive.archive.ArchiveService(ontology);
        TaggingJob job = TaggingJob.inMemory(
            archives, com.archive.tag.TagService.inMemory(archives), call -> "{\"tags\":[]}", admin, 0.90);
        AgentAssistService assist = new AgentAssistService(
            ontology, extract, job,
            (userId, prompt) -> "{\"suggestions\":[]}",
            (userId, prompt) -> "{\"decision\":\"approve\",\"reason\":\"建议通过\",\"confidence\":0.81}");
        ReviewAssistSuggestion suggestion = assist.assistReview(admin, reviewId, "extract");
        assertEquals("approve", suggestion.decision());
        assertEquals("建议通过", suggestion.reason());
        assertEquals(1, extract.listReviews(admin).size());
        assertEquals("pending", extract.listReviews(admin).get(0).status());
    }
}

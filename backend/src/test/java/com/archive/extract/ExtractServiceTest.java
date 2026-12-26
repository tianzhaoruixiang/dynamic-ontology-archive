package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.archive.ArchiveView;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtractServiceTest {

    @Test
    void highConfidenceUniqueEmailAutoIngests() {
        ExtractService extract = ExtractService.inMemory(fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95));
        CurrentUser user = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import"));
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六 zhao@example.com")), "private", user);
        assertEquals(1, result.ingested());
        assertEquals(0, result.pendingReview());
    }

    @Test
    void expertFailureDoesNotFallback() {
        ExtractService extract = ExtractService.inMemory(failingExpert());
        CurrentUser user = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import"));
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", user);
        assertEquals(0, result.ingested());
        assertEquals("failed", result.status());
    }

    @Test
    void expertFailureWritesNoArchive() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        ExtractService extract = ExtractService.inMemory(failingExpert(), archives, ontology);
        CurrentUser user = importer();
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", user);
        assertEquals("failed", result.status());
        assertEquals(0, archives.subjectCount());
    }

    @Test
    void nameOnlyDoesNotAutoMerge() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        CurrentUser writer = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"),
            Set.of("archive:import", "archive:write", "archive:read"));
        archives.create("Person", Map.of("https://schema.org/name", "赵六"), writer);
        ExtractService extract = ExtractService.inMemory(request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.99,"evidence":"赵六"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, archives, ontology);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", writer);
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
        assertEquals(1, archives.subjectCount());
    }

    @Test
    void unknownPropertyGoesToReview() {
        ExtractService extract = ExtractService.inMemory(request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"https://schema.org/notARealProperty","value":"x","confidence":0.99,"evidence":"x"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
    }

    @Test
    void unstructuredImportCallsExpertAfterUpload() {
        AtomicInteger calls = new AtomicInteger();
        ExtractService extract = ExtractService.inMemory(request -> {
            calls.incrementAndGet();
            assertEquals("unstructured", request.sourceKind());
            return """
                {"persons":[{"properties":[
                  {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
                  {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
                ]}],"organizations":[],"relations":[],"unaligned":[]}
                """;
        });
        ExtractResult result = extract.importUnstructured("赵六 zhao@example.com".getBytes(), "resume.txt", "private", importer());
        assertEquals(1, calls.get());
        assertEquals(1, result.ingested());
    }

    @Test
    void publicImportRequiresArchiveWrite() {
        ExtractService extract = ExtractService.inMemory(fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95));
        ExtractForbiddenException ex = assertThrows(ExtractForbiddenException.class, () ->
            extract.importStructured(List.of(Map.of("text", "赵六")), "public", importer()));
        assertTrue(ex.getMessage().contains("archive:write"));
    }

    @Test
    void approveWritesAndRejectKeepsReason() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        ExtractService extract = ExtractService.inMemory(request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.50,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.50,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, archives, ontology);
        CurrentUser user = importer();
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", user);
        assertEquals(1, result.pendingReview());
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        ExtractReview pending = extract.listReviews(reviewer).get(0);
        extract.approve(pending.id(), reviewer);
        assertEquals(1, archives.subjectCount());
        ArchiveView view = archives.getVisible(archives.listVisible("Person", user).get(0).iri(), user);
        assertEquals("zhao@example.com", view.privateValues().get("https://schema.org/email"));

        ExtractService extract2 = ExtractService.inMemory(request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"李四","confidence":0.40,"evidence":"李四"},
              {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.40,"evidence":"phone"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, archives, ontology);
        extract2.importStructured(List.of(Map.of("text", "李四")), "private", user);
        ExtractReview second = extract2.listReviews(reviewer).get(0);
        ExtractReview rejected = extract2.reject(second.id(), "证据不足", reviewer);
        assertEquals("rejected", rejected.status());
        assertEquals("证据不足", rejected.rejectReason());
        assertEquals(1, archives.subjectCount());
    }

    @Test
    void persistedReviewsSurviveReload() throws Exception {
        Path dir = Files.createTempDirectory("extract-store");
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = ArchiveService.persistent(ontology, dir);
        ExtractExpert expert = request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.40,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.40,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """;
        ExtractService first = ExtractService.persistent(ontology, archives, expert, null, 0.90, dir);
        first.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        ExtractService second = ExtractService.persistent(ontology, archives, expert, null, 0.90, dir);
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        assertEquals(1, second.listReviews(reviewer).size());
        assertTrue(Files.exists(dir.resolve("extract.json")));
    }

    @Test
    void nonJsonExpertResponseFailsWithoutIngest() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        ExtractService extract = ExtractService.inMemory(request -> "not-json", archives, ontology);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals("failed", result.status());
        assertEquals(0, archives.subjectCount());
    }

    @Test
    void uniqueEmailMatchAttachesToExistingPerson() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        String iri = archives.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/email", "zhao@example.com"), writer);
        ExtractService extract = ExtractService.inMemory(
            fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95), archives, ontology);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertEquals(1, archives.subjectCount());
        ArchiveView view = archives.getVisible(iri, importer());
        assertEquals("zhao@example.com", view.privateValues().get("https://schema.org/email"));
    }

    private static CurrentUser importer() {
        return new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import", "archive:read"));
    }

    private static ExtractExpert fakeExpertReturningPerson(String name, String email, double confidence) {
        return request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"%s","confidence":%s,"evidence":"%s"},
              {"iri":"https://schema.org/email","value":"%s","confidence":%s,"evidence":"%s"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """.formatted(name, confidence, name, email, confidence, email);
    }

    private static ExtractExpert failingExpert() {
        return request -> {
            throw new ExtractExpertException("expert failed");
        };
    }
}

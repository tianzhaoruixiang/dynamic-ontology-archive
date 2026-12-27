package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.archive.ArchiveView;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.qianxun.QianxunClient;
import com.archive.qianxun.QianxunProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtractServiceTest {

    private com.archive.store.HybridServices hybrid;

    @org.junit.jupiter.api.BeforeEach
    void openHybridStore() {
        hybrid = com.archive.store.HybridServices.open();
    }

    @org.junit.jupiter.api.AfterEach
    void closeHybridStore() {
        if (hybrid != null) {
            hybrid.close();
        }
    }


    @Test
    void approvingOrganizationReviewLetsPendingRelationBeApproved() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"吴十","confidence":0.95,"evidence":"吴十"},
              {"iri":"https://schema.org/email","value":"wushi@example.com","confidence":0.95,"evidence":"mail"}
            ]}],"organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"联合研究所","confidence":0.95,"evidence":"联合研究所"}
            ]}],"relations":[{"personIndex":0,"organizationIndex":0,"property":"https://schema.org/worksFor","confidence":0.95}],"unaligned":[]}
            """, hybrid.store);
        CurrentUser user = importer();
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "吴十 wushi@example.com 联合研究所")), "private", user);
        assertEquals(1, result.ingested());
        assertEquals(2, result.pendingReview());

        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        ExtractReview orgReview = extract.listReviews(reviewer).stream()
            .filter(review -> "Organization".equals(review.type()) && "pending".equals(review.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(orgReview.id(), reviewer);
        ExtractReview relationReview = extract.listReviews(reviewer).stream()
            .filter(review -> "Relation".equals(review.type()) && "pending".equals(review.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(relationReview.id(), reviewer);

        String personIri = archives.findIrisByProperty("Person", "https://schema.org/email", "wushi@example.com", user).get(0);
        ArchiveView person = archives.getVisible(personIri, user);
        Object worksFor = person.privateValues().get("https://schema.org/worksFor");
        assertTrue(worksFor != null && String.valueOf(worksFor).startsWith("https://archive.local/id/org/"));
        ArchiveView org = archives.getVisible(String.valueOf(worksFor), user);
        assertEquals("联合研究所", org.privateValues().get("https://schema.org/name"));
    }

    @Test
    void highConfidenceUniqueEmailAutoIngests() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95), hybrid.store);
        CurrentUser user = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import"));
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六 zhao@example.com")), "private", user);
        assertEquals(1, result.ingested());
        assertEquals(0, result.pendingReview());
    }

    @Test
    void expertFailureDoesNotFallback() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, failingExpert(), hybrid.store);
        CurrentUser user = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import"));
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", user);
        assertEquals(0, result.ingested());
        assertEquals("failed", result.status());
    }

    @Test
    void expertFailureWritesNoArchive() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, failingExpert(), hybrid.store);
        CurrentUser user = importer();
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", user);
        assertEquals("failed", result.status());
        assertEquals(0, archives.subjectCount());
    }

    @Test
    void nameOnlyDoesNotAutoMerge() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"),
            Set.of("archive:import", "archive:write", "archive:read"));
        archives.create("Person", Map.of("https://schema.org/name", "赵六"), writer);
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.99,"evidence":"赵六"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", writer);
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
        assertEquals(1, archives.subjectCount());
    }

    @Test
    void unknownPropertyGoesToReview() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"https://schema.org/notARealProperty","value":"x","confidence":0.99,"evidence":"x"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
    }

    @Test
    void unstructuredImportCallsExpertAfterUpload() {
        AtomicInteger calls = new AtomicInteger();
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            calls.incrementAndGet();
            assertEquals("unstructured", request.sourceKind());
            return """
                {"persons":[{"properties":[
                  {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
                  {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
                ]}],"organizations":[],"relations":[],"unaligned":[]}
                """;
        }, hybrid.store);
        ExtractResult result = extract.importUnstructured("赵六 zhao@example.com".getBytes(), "resume.txt", "private", importer());
        assertEquals(1, calls.get());
        assertEquals(1, result.ingested());
    }

    @Test
    void publicImportRequiresArchiveWrite() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95), hybrid.store);
        ExtractForbiddenException ex = assertThrows(ExtractForbiddenException.class, () ->
            extract.importStructured(List.of(Map.of("text", "赵六")), "public", importer()));
        assertTrue(ex.getMessage().contains("archive:write"));
    }

    @Test
    void approveWritesAndRejectKeepsReason() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.50,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.50,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        CurrentUser user = importer();
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", user);
        assertEquals(1, result.pendingReview());
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        ExtractReview pending = extract.listReviews(reviewer).get(0);
        extract.approve(pending.id(), reviewer);
        assertEquals(1, archives.subjectCount());
        ArchiveView view = archives.getVisible(archives.listVisible("Person", user).get(0).iri(), user);
        assertEquals("zhao@example.com", view.privateValues().get("https://schema.org/email"));

        ExtractService extract2 = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"李四","confidence":0.40,"evidence":"李四"},
              {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.40,"evidence":"phone"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        extract2.importStructured(List.of(Map.of("text", "李四")), "private", user);
        ExtractReview second = extract2.listReviews(reviewer).get(0);
        ExtractReview rejected = extract2.reject(second.id(), "证据不足", reviewer);
        assertEquals("rejected", rejected.status());
        assertEquals("证据不足", rejected.rejectReason());
        assertEquals(1, archives.subjectCount());
    }

    @Test
    void pendingRelationResolvesApprovedOrganizationMissingIndexAndIri() throws Exception {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractExpert expert = request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"吴十","confidence":0.95,"evidence":"吴十"},
              {"iri":"https://schema.org/email","value":"wushi-legacy@example.com","confidence":0.95,"evidence":"mail"}
            ]}],"organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"联合研究所","confidence":0.95,"evidence":"联合研究所"}
            ]}],"relations":[{"personIndex":0,"organizationIndex":0,"property":"https://schema.org/worksFor","confidence":0.95}],"unaligned":[]}
            """;
        ExtractService first = ExtractService.open(hybrid.ontology, hybrid.archives, expert, hybrid.store);
        first.importStructured(List.of(Map.of("text", "吴十 wushi-legacy@example.com 联合研究所")), "private", importer());
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        ExtractReview orgReview = first.listReviews(reviewer).stream()
            .filter(review -> "Organization".equals(review.type()) && "pending".equals(review.status()))
            .findFirst()
            .orElseThrow();
        first.approve(orgReview.id(), reviewer);
        first.shutdown();

        ObjectMapper mapper = new ObjectMapper();
        String payload = hybrid.store.jdbc().query(
            "SELECT payload::text FROM archive_extract_batch WHERE id = ?",
            rs -> rs.next() ? rs.getString(1) : "{}",
            "extract-snapshot");
        JsonNode root = mapper.readTree(payload);
        for (JsonNode review : root.path("reviews")) {
            ObjectNode candidate = (ObjectNode) review.path("candidate");
            candidate.remove("index");
            candidate.remove("approvedIri");
            candidate.remove("existingIri");
            candidate.remove("organizationIri");
        }
        hybrid.store.jdbc().update(
            "UPDATE archive_extract_batch SET payload = ?::jsonb WHERE id = ?",
            mapper.writeValueAsString(root), "extract-snapshot");

        ExtractService reloaded = ExtractService.open(hybrid.ontology, hybrid.archives, expert, hybrid.store);
        ExtractReview relationReview = reloaded.listReviews(reviewer).stream()
            .filter(review -> "Relation".equals(review.type()) && "pending".equals(review.status()))
            .findFirst()
            .orElseThrow();
        reloaded.approve(relationReview.id(), reviewer);

        String personIri = archives.findIrisByProperty(
            "Person", "https://schema.org/email", "wushi-legacy@example.com", importer()).get(0);
        ArchiveView person = archives.getVisible(personIri, importer());
        Object worksFor = person.privateValues().get("https://schema.org/worksFor");
        assertTrue(worksFor != null && String.valueOf(worksFor).startsWith("https://archive.local/id/org/"));
        ArchiveView org = archives.getVisible(String.valueOf(worksFor), importer());
        assertEquals("联合研究所", org.privateValues().get("https://schema.org/name"));
        reloaded.shutdown();
    }

    @Test
    void persistedReviewsSurviveReload() throws Exception {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractExpert expert = request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.40,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.40,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """;
        ExtractService first = ExtractService.open(hybrid.ontology, hybrid.archives, expert, hybrid.store);
        first.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        ExtractService second = ExtractService.open(hybrid.ontology, hybrid.archives, expert, hybrid.store);
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        assertEquals(1, second.listReviews(reviewer).size());
        assertNotNull(hybrid.store.jdbc().queryForObject(
            "SELECT COUNT(*) FROM archive_extract_batch WHERE id = ?", Integer.class, "extract-snapshot"));
    }

    @Test
    void nonJsonExpertResponseFailsWithoutIngest() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> "not-json", hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals("failed", result.status());
        assertEquals(0, archives.subjectCount());
    }

    @Test
    void missingConfidenceGoesToReview() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{
              "https://schema.org/name":"赵六",
              "https://schema.org/email":"zhao@example.com"
            }],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
        assertEquals(0, archives.subjectCount());
    }

    @Test
    void conflictingIdentityKeysGoToReview() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/identifier", "ID-1"), writer);
        archives.create("Person", Map.of(
            "https://schema.org/name", "钱七",
            "https://schema.org/email", "qian@example.com"), writer);
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.99,"evidence":"赵六"},
              {"iri":"https://schema.org/identifier","value":"ID-1","confidence":0.99,"evidence":"id"},
              {"iri":"https://schema.org/email","value":"qian@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void missingRequiredJsonArraysFailWithoutIngest() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
            ]}],"organizations":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals("failed", result.status());
        assertEquals(0, result.ingested());
        assertEquals(0, archives.subjectCount());
    }

    @Test
    void jsonSurroundedByProseFailsWithoutIngest() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            here is the result:
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals("failed", result.status());
        assertEquals(0, archives.subjectCount());
    }

    @Test
    void lowConfidenceRelationGoesToReview() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
            ]}],
            "organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"某研究所","confidence":0.95,"evidence":"org"},
              {"iri":"https://schema.org/leiCode","value":"LEI123","confidence":0.95,"evidence":"lei"}
            ]}],
            "relations":[{"personIndex":0,"organizationIndex":0,"property":"https://schema.org/worksFor","confidence":0.40}],
            "unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(2, result.ingested());
        assertEquals(1, result.pendingReview());
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        assertEquals(1, extract.listReviews(reviewer).size());
        assertTrue(extract.listReviews(reviewer).get(0).reason().contains("relation"));
    }

    @Test
    void autoIngestConstraintFailureRollsBackBatch() {
        OntologyService ontology = hybrid.ontology;
        ontology.addLocalProperty(
            "Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        ontology.publish();
        ontology.updateProperty("https://archive.local/ontology/archive#riskLevel", Map.of("required", true));
        ontology.publish();
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
                {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"钱七","confidence":0.95,"evidence":"钱七"},
                {"iri":"https://schema.org/email","value":"qian@example.com","confidence":0.95,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals("failed", result.status());
        assertEquals(0, result.ingested());
        assertEquals(0, archives.subjectCount());
    }

    @Test
    void orgLeiCodeMatchAttachesAndNameOnlyDoesNotMerge() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        String leiOrg = archives.create("Organization", Map.of(
            "https://schema.org/name", "某研究所",
            "https://schema.org/leiCode", "LEI-AAA"), writer);
        archives.create("Organization", Map.of("https://schema.org/name", "同名机构"), writer);
        ExtractService matched = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[],"organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"某研究所","confidence":0.95,"evidence":"org"},
              {"iri":"https://schema.org/leiCode","value":"LEI-AAA","confidence":0.95,"evidence":"lei"}
            ]}],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult matchResult = matched.importStructured(List.of(Map.of("text", "某研究所")), "private", importer());
        assertEquals(1, matchResult.ingested());
        assertEquals(2, archives.subjectCount());
        ArchiveView view = archives.getVisible(leiOrg, importer());
        assertEquals("LEI-AAA", view.privateValues().get("https://schema.org/leiCode"));

        ExtractService nameOnly = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[],"organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"同名机构","confidence":0.99,"evidence":"org"}
            ]}],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult nameResult = nameOnly.importStructured(List.of(Map.of("text", "同名机构")), "private", importer());
        assertEquals(0, nameResult.ingested());
        assertEquals(1, nameResult.pendingReview());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void orgConflictingKeysGoToReview() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.create("Organization", Map.of(
            "https://schema.org/name", "甲机构",
            "https://schema.org/leiCode", "LEI-A"), writer);
        archives.create("Organization", Map.of(
            "https://schema.org/name", "乙机构",
            "https://schema.org/taxID", "TAX-B"), writer);
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[],"organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"甲机构","confidence":0.99,"evidence":"org"},
              {"iri":"https://schema.org/leiCode","value":"LEI-A","confidence":0.99,"evidence":"lei"},
              {"iri":"https://schema.org/taxID","value":"TAX-B","confidence":0.99,"evidence":"tax"}
            ]}],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲机构")), "private", importer());
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void unstructuredProductionPathUploadsBeforeExtract() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        List<String> order = new ArrayList<>();
        server.createContext("/QianXunService/v1/models", exchange -> {
            order.add("models");
            byte[] body = "{\"data\":[{\"id\":\"extract-expert\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/QianXunService/data/files/upload", exchange -> {
            order.add("upload");
            byte[] body = "{\"data\":{\"fileId\":\"file-xyz\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/QianXunService/v1/chat/completions", exchange -> {
            order.add("chat");
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!requestBody.contains("file-xyz")) {
                exchange.sendResponseHeaders(400, -1);
                exchange.close();
                return;
            }
            String json = """
                {"choices":[{"message":{"content":"{\\"persons\\":[{\\"properties\\":[{\\"iri\\":\\"https://schema.org/name\\",\\"value\\":\\"赵六\\",\\"confidence\\":0.95},{\\"iri\\":\\"https://schema.org/email\\",\\"value\\":\\"zhao@example.com\\",\\"confidence\\":0.95}]}],\\"organizations\\":[],\\"relations\\":[],\\"unaligned\\":[]}"}}]}
                """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            QianxunProperties properties = new QianxunProperties();
            properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            properties.setExtractProfile("extract-expert");
            OntologyService ontology = hybrid.ontology;
            ArchiveService archives = hybrid.archives;
            ExtractService extract = ExtractService.fromQianxun(
                ontology, archives, new QianxunClient(properties), null, null, false);
            ExtractResult result = extract.importUnstructured(
                "resume".getBytes(StandardCharsets.UTF_8), "resume.txt", "private", importer());
            assertEquals(1, result.ingested());
            assertTrue(order.indexOf("upload") >= 0);
            assertTrue(order.indexOf("chat") > order.indexOf("upload"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void emptyModelsListFailsWhenExtractProfileMissing() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/QianXunService/v1/models", exchange -> {
            byte[] body = "{\"data\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/QianXunService/v1/chat/completions", exchange -> {
            String json = """
                {"choices":[{"message":{"content":"{\\"persons\\":[{\\"properties\\":[{\\"iri\\":\\"https://schema.org/name\\",\\"value\\":\\"赵六\\",\\"confidence\\":0.95},{\\"iri\\":\\"https://schema.org/email\\",\\"value\\":\\"zhao@example.com\\",\\"confidence\\":0.95}]}],\\"organizations\\":[],\\"relations\\":[],\\"unaligned\\":[]}"}}]}
                """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            QianxunProperties properties = new QianxunProperties();
            properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            properties.setExtractProfile("extract-expert");
            OntologyService ontology = hybrid.ontology;
            ArchiveService archives = hybrid.archives;
            ExtractService extract = ExtractService.fromQianxun(
                ontology, archives, new QianxunClient(properties), null, null, false);
            ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
            assertEquals("failed", result.status());
            assertEquals(0, archives.subjectCount());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void constraintFailureRollsBackWritesAndBatchReviews() {
        OntologyService ontology = hybrid.ontology;
        ontology.addLocalProperty(
            "Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        ontology.publish();
        ontology.updateProperty("https://archive.local/ontology/archive#riskLevel", Map.of("required", true));
        ontology.publish();
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.create("Person", Map.of(
            "https://schema.org/name", "已有人物",
            "https://archive.local/ontology/archive#riskLevel", "low"), writer);
        int before = archives.subjectCount();
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
                {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
                {"iri":"https://archive.local/ontology/archive#riskLevel","value":"low","confidence":0.95,"evidence":"risk"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"钱七","confidence":0.40,"evidence":"钱七"},
                {"iri":"https://schema.org/email","value":"qian@example.com","confidence":0.40,"evidence":"mail"},
                {"iri":"https://archive.local/ontology/archive#riskLevel","value":"low","confidence":0.40,"evidence":"risk"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"孙八","confidence":0.95,"evidence":"孙八"},
                {"iri":"https://schema.org/email","value":"sun@example.com","confidence":0.95,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals("failed", result.status());
        assertEquals(0, result.ingested());
        assertEquals(before, archives.subjectCount());
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        List<ExtractReview> leftover = extract.listReviews(reviewer).stream()
            .filter(review -> result.batchId().equals(review.batchId()))
            .toList();
        assertTrue(leftover.isEmpty());
        for (ExtractReview review : leftover) {
            assertThrows(RuntimeException.class, () -> extract.approve(review.id(), reviewer));
        }
    }

    @Test
    void privateEmailOfOtherUserDoesNotAutoMerge() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        CurrentUser userA = importer();
        CurrentUser userB = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"),
            Set.of("archive:import", "archive:read"));
        ExtractService extractA = ExtractService.open(hybrid.ontology, hybrid.archives, 
            fakeExpertReturningPerson("赵六", "secret-a@example.com", 0.95), hybrid.store);
        ExtractResult first = extractA.importStructured(
            List.of(Map.of("text", "赵六 secret-a@example.com")), "private", userA);
        assertEquals(1, first.ingested());
        assertEquals(1, archives.subjectCount());
        String iriA = archives.listVisible("Person", userA).get(0).iri();

        ExtractService extractB = ExtractService.open(hybrid.ontology, hybrid.archives, 
            fakeExpertReturningPerson("赵六", "secret-a@example.com", 0.95), hybrid.store);
        ExtractResult second = extractB.importStructured(
            List.of(Map.of("text", "赵六 secret-a@example.com")), "private", userB);
        assertEquals(1, second.ingested());
        assertEquals(2, archives.subjectCount());
        assertEquals(1, archives.listVisible("Person", userA).size());
        assertEquals(iriA, archives.listVisible("Person", userA).get(0).iri());
        assertEquals(1, archives.listVisible("Person", userB).size());
        assertTrue(!iriA.equals(archives.listVisible("Person", userB).get(0).iri()));
    }

    @Test
    void reviewerCannotSeeAnotherUsersPrivateExtractReview() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.40,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"secret-private@example.com","confidence":0.40,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());

        CurrentUser otherReviewer = new CurrentUser(
            3, "lisi", "李四", 10002, List.of("PM"), Set.of("extract:review", "archive:read"));
        CurrentUser ownerReviewer = new CurrentUser(
            2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("extract:review", "archive:import", "archive:read"));
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

        assertTrue(extract.listReviews(otherReviewer).isEmpty());
        assertEquals(1, extract.listReviews(ownerReviewer).size());
        assertEquals(1, extract.listReviews(admin).size());
        ExtractReview hidden = extract.listReviews(admin).get(0);
        assertThrows(ExtractForbiddenException.class, () -> extract.approve(hidden.id(), otherReviewer));
    }

    @Test
    void uniqueEmailMatchAttachesToExistingPerson() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        String iri = archives.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/email", "zhao@example.com"), writer);
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, 
            fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95), hybrid.store);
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

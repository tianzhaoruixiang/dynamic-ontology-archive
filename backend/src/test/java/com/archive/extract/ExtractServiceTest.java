package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.archive.ArchiveView;
import com.archive.avatar.AvatarContent;
import com.archive.avatar.AvatarService;
import com.archive.communication.CommunicationEvent;
import com.archive.communication.CommunicationService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.qianxun.QianxunClient;
import com.archive.qianxun.QianxunProperties;
import com.archive.relation.RelationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void nameOnlyOrganizationAndRelationAutoIngest() {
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
        assertEquals(2, result.ingested());
        assertEquals(0, result.pendingReview());

        String personIri = archives.findIrisByProperty("Person", "https://schema.org/email", "wushi@example.com", user).get(0);
        ArchiveView person = archives.getVisible(personIri, user);
        Object worksFor = person.privateValues().get("https://schema.org/worksFor");
        assertTrue(worksFor != null && String.valueOf(worksFor).startsWith("https://archive.local/id/org/"));
        ArchiveView org = archives.getVisible(String.valueOf(worksFor), user);
        assertEquals("联合研究所", org.privateValues().get("https://schema.org/name"));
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
              {"iri":"https://schema.org/name","value":"联合研究所","confidence":0.40,"evidence":"联合研究所"}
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
    void proposedPropertyWritesDraftAndHidesPendingFactUntilPublish() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertTrue(hybrid.ontology.uiSchema("Person").properties().stream()
            .noneMatch(property -> property.iri().endsWith("riskLevel")));
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView view = hybrid.archives.getVisible(iri, importer());
        assertEquals(null, view.privateValues().get("https://archive.local/ontology/archive#riskLevel"));
        hybrid.ontology.publish();
        extract.promotePublishedFacts();
        ArchiveView published = hybrid.archives.getVisible(iri, importer());
        assertEquals("高", published.privateValues().get("https://archive.local/ontology/archive#riskLevel"));
    }

    @Test
    void synonymProposalMapsToSchemaOrgAndDoesNotCreateLocalProperty() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"邮箱","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"email","label":"邮箱","type":"Person","valueType":"string","multiValued":true,"evidence":"mail"}]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertTrue(hybrid.ontology.uiSchema("Person").properties().stream()
            .noneMatch(property -> property.iri().equals("https://archive.local/ontology/archive#email")));
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView view = hybrid.archives.getVisible(iri, importer());
        assertEquals("zhao@example.com", view.privateValues().get("https://schema.org/email"));
    }

    @Test
    void rejectedProposalVoidsPendingFacts() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        extract.proposedProperties().rejectProposal("https://archive.local/ontology/archive#riskLevel", "不采用");
        hybrid.ontology.publish();
        extract.promotePublishedFacts();
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView view = hybrid.archives.getVisible(iri, importer());
        assertEquals(null, view.privateValues().get("https://archive.local/ontology/archive#riskLevel"));
    }

    @Test
    void lowConfidenceProposedValueGoesToReview() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"riskLevel","value":"高","confidence":0.40,"evidence":"风险高"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertEquals(1, result.pendingReview());
        assertTrue(extract.proposedProperties().listPendingFacts().isEmpty());
    }

    @Test
    void approvingLowConfidenceProposedValueStoresPendingFact() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"riskLevel","value":"高","confidence":0.40,"evidence":"风险高"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        ExtractReview pending = extract.listReviews(reviewer).get(0);
        extract.approve(pending.id(), reviewer);
        assertEquals(1, extract.proposedProperties().listPendingFacts().size());
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView view = hybrid.archives.getVisible(iri, importer());
        assertEquals(null, view.privateValues().get("https://archive.local/ontology/archive#riskLevel"));
        hybrid.ontology.publish();
        extract.promotePublishedFacts();
        ArchiveView published = hybrid.archives.getVisible(iri, importer());
        assertEquals("高", published.privateValues().get("https://archive.local/ontology/archive#riskLevel"));
    }

    @Test
    void reviewedPersonKeepsProposedValuePendingUntilPublish() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.40,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.pendingReview());
        assertTrue(extract.proposedProperties().listPendingFacts().isEmpty());
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        ExtractReview pending = extract.listReviews(reviewer).get(0);
        extract.approve(pending.id(), reviewer);
        assertEquals(1, extract.proposedProperties().listPendingFacts().size());
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView view = hybrid.archives.getVisible(iri, importer());
        assertEquals(null, view.privateValues().get("https://archive.local/ontology/archive#riskLevel"));
    }

    @Test
    void searchDoesNotReturnPendingProposedValue() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"riskLevel","value":"高风险待发布","confidence":0.96,"evidence":"风险高"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(0, hybrid.search.search("Person", "高风险待发布", null, 1, 20, importer()).total());
        hybrid.ontology.publish();
        extract.promotePublishedFacts();
        hybrid.search.refreshAll();
        assertEquals(1, hybrid.search.search("Person", "高风险待发布", null, 1, 20, importer()).total());
    }

    @Test
    void incompleteProposalGoesToReviewWithoutDraft() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","evidence":"风险高"}]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertEquals(1, result.pendingReview());
        assertTrue(extract.proposedProperties().listProposals().isEmpty());
        CurrentUser reviewer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        ExtractReview pending = extract.listReviews(reviewer).get(0);
        extract.approve(pending.id(), reviewer);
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
    void unstructuredDocxWithAvatarStoresProtectedImage() throws Exception {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(archives);
        ExtractService extract = ExtractService.open(hybrid.ontology, archives, fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95), hybrid.store);
        extract.attachAvatarService(avatars);
        byte[] png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
        ExtractResult result = extract.importUnstructured(
            MaterialAvatarExtractorTest.docx(true), "resume.docx", "private", importer());
        assertEquals(1, result.ingested());
        String iri = archives.findIrisByProperty("Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView view = archives.getVisible(iri, importer());
        Object image = firstValue(view.privateValues().get("https://schema.org/image"));
        assertNotNull(image);
        String url = String.valueOf(image);
        assertTrue(url.startsWith("/api/avatars/"));
        AvatarContent content = avatars.read(url.substring("/api/avatars/".length()), importer());
        assertArrayEquals(png, content.bytes());
        assertEquals("image/png", content.contentType());
    }

    @Test
    void unstructuredMaterialWithoutAvatarDoesNotWriteImage() {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(archives);
        ExtractService extract = ExtractService.open(hybrid.ontology, archives, fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95), hybrid.store);
        extract.attachAvatarService(avatars);
        ExtractResult result = extract.importUnstructured(
            "赵六 zhao@example.com".getBytes(StandardCharsets.UTF_8), "resume.txt", "private", importer());
        assertEquals(1, result.ingested());
        String iri = archives.findIrisByProperty("Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView view = archives.getVisible(iri, importer());
        assertFalse(view.privateValues().containsKey("https://schema.org/image"));
        assertFalse(view.publicValues().containsKey("https://schema.org/image"));
    }

    @Test
    void pendingPersonReviewStoresAvatarOnApprove() throws Exception {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(archives);
        ExtractService extract = ExtractService.open(hybrid.ontology, archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.50,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.50,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        extract.attachAvatarService(avatars);
        ExtractResult result = extract.importUnstructured(
            MaterialAvatarExtractorTest.docx(true), "resume.docx", "private", importer());
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "Person".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(review.id(), reviewer());
        String iri = archives.findIrisByProperty("Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView view = archives.getVisible(iri, importer());
        String url = String.valueOf(firstValue(view.privateValues().get("https://schema.org/image")));
        assertTrue(url.startsWith("/api/avatars/"));
        byte[] png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
        assertArrayEquals(png, avatars.read(url.substring("/api/avatars/".length()), importer()).bytes());
    }

    @Test
    void structuredRecordWithAvatarDataUriStoresImage() {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(archives);
        ExtractService extract = ExtractService.open(hybrid.ontology, archives, fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95), hybrid.store);
        extract.attachAvatarService(avatars);
        byte[] png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
        String dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
        ExtractResult result = extract.importStructured(List.of(Map.of(
            "text", "赵六 zhao@example.com",
            "https://schema.org/image", dataUri)), "private", importer());
        assertEquals(1, result.ingested());
        String iri = archives.findIrisByProperty("Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        String url = String.valueOf(firstValue(archives.getVisible(iri, importer()).privateValues().get("https://schema.org/image")));
        assertTrue(url.startsWith("/api/avatars/"));
        assertArrayEquals(png, avatars.read(url.substring("/api/avatars/".length()), importer()).bytes());
    }

    @Test
    void sampleResumeWithoutEmbeddedPortraitDoesNotWriteAvatar() throws Exception {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(archives);
        ExtractService extract = ExtractService.open(hybrid.ontology, archives, fakeExpertReturningPerson("赵明轩", "zhao.mingxuan@example.com", 0.95), hybrid.store);
        extract.attachAvatarService(avatars);
        Path sample = Path.of("..", "doc", "赵明轩-简历.docx");
        if (!Files.exists(sample)) {
            sample = Path.of("doc", "赵明轩-简历.docx");
        }
        ExtractResult result = extract.importUnstructured(
            Files.readAllBytes(sample), "赵明轩-简历.docx", "private", importer());
        assertEquals(1, result.ingested());
        String iri = archives.findIrisByProperty("Person", "https://schema.org/email", "zhao.mingxuan@example.com", importer()).get(0);
        ArchiveView view = archives.getVisible(iri, importer());
        assertFalse(view.privateValues().containsKey("https://schema.org/image"));
        assertFalse(view.publicValues().containsKey("https://schema.org/image"));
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
    void rejectWithoutReasonSucceeds() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"李四","confidence":0.40,"evidence":"李四"},
              {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.40,"evidence":"phone"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "李四")), "private", importer());
        ExtractReview pending = extract.listReviews(reviewer()).get(0);
        ExtractReview rejected = extract.reject(pending.id(), "  ", reviewer());
        assertEquals("rejected", rejected.status());
        assertTrue(rejected.rejectReason() == null || rejected.rejectReason().isBlank());
        assertEquals(0, hybrid.archives.subjectCount());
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
              {"iri":"https://schema.org/name","value":"联合研究所","confidence":0.40,"evidence":"联合研究所"}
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
    void orgLeiCodeMatchAttachesAndNameOnlyMerges() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        String leiOrg = archives.create("Organization", Map.of(
            "https://schema.org/name", "某研究所",
            "https://schema.org/leiCode", "LEI-AAA"), writer);
        String namedOrg = archives.create("Organization", Map.of("https://schema.org/name", "同名机构"), writer);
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
        assertEquals(1, nameResult.ingested());
        assertEquals(0, nameResult.pendingReview());
        assertEquals(2, archives.subjectCount());
        assertEquals("同名机构", archives.getVisible(namedOrg, importer()).privateValues().get("https://schema.org/name"));
    }

    @Test
    void duplicateOrgNamesGoToReview() {
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.create("Organization", Map.of("https://schema.org/name", "同名机构"), writer);
        archives.create("Organization", Map.of("https://schema.org/name", "同名机构"), writer);
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[],"organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"同名机构","confidence":0.99,"evidence":"org"}
            ]}],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "同名机构")), "private", importer());
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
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

    @Test
    void alignedColleagueRelationIsWrittenToBothPersons() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"colleague","confidence":0.96,"evidence":"同事"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, relations.listByPerson(left).size());
        assertEquals(1, relations.listByPerson(right).size());
    }

    @Test
    void unmatchedPersonRelationGoesToReviewAndDoesNotCreatePerson() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toIdentity":{"email":"nobody@example.com"},"type":"family","confidence":0.96,"evidence":"亲属"}],
            "communications":[],"unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲的亲属")), "private", user);
        assertTrue(result.pendingReview() >= 1);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "PersonRelation".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(1, archives.findIrisByProperty("Person", "https://schema.org/email", "jia@example.com", user).size());
    }

    @Test
    void missingPersonRelationsFieldKeepsLegacyIngest() {
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"丙","confidence":0.99,"evidence":"丙"},
              {"iri":"https://schema.org/email","value":"bing@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "丙 bing@example.com")), "private", importer());
        assertEquals(1, result.ingested());
    }

    @Test
    void personRelationsWithoutPersonsGoToReviewAndDoNotWriteByIdentity() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[],"organizations":[],"relations":[],
            "personRelations":[{"fromIdentity":{"email":"jia@example.com"},"toIdentity":{"email":"yi@example.com"},"type":"colleague","confidence":0.96,"evidence":"同事"}],
            "communications":[],"unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "PersonRelation".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(0, relations.listByPerson(right).size());
        assertEquals(2, archives.subjectCount());
        assertTrue(result.pendingReview() >= 1 || "failed".equals(result.status()));
    }

    @Test
    void failedItemRollsBackWrittenPersonRelationEdges() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"},
                {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"},
                {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"colleague","confidence":0.96,"evidence":"同事"}],
            "communications":[],"unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        hybrid.store.jdbc().execute("DROP TABLE archive_pending_fact");
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals("failed", result.status());
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(0, relations.listByPerson(right).size());
        extract.importStructured(List.of(Map.of("text", "retry")), "private", user);
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(0, relations.listByPerson(right).size());
    }

    @Test
    void identityKeyAlignmentWritesPersonRelation() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/telephone", "13800000002"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromIdentity":{"email":"jia@example.com"},"toIdentity":{"telephone":"13800000002"},"type":"family","confidence":0.96,"evidence":"亲属"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲的亲属乙")), "private", user);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, relations.listByPerson(left).size());
        assertEquals(1, relations.listByPerson(right).size());
    }

    @Test
    void nameOnlyPersonRelationDoesNotMerge() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        archives.create("Person", Map.of("https://schema.org/name", "乙"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toIdentity":{"name":"乙"},"type":"classmate","confidence":0.96,"evidence":"同学"}],
            "communications":[],"unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲与乙是同学")), "private", user);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertTrue(result.pendingReview() >= 1);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "PersonRelation".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void unknownPersonRelationTypeGoesToReview() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"friend","confidence":0.96,"evidence":"朋友"}],
            "communications":[],"unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲与乙是朋友")), "private", user);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertTrue(result.pendingReview() >= 1);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "PersonRelation".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(0, relations.listByPerson(right).size());
    }

    @Test
    void lowConfidencePersonRelationGoesToReview() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"colleague","confidence":0.89,"evidence":"同事"}],
            "communications":[],"unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertTrue(result.pendingReview() >= 1);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "PersonRelation".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(0, relations.listByPerson(right).size());
    }

    @Test
    void alignedCallEventIsStoredForBothPersons() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/telephone", "13800000001"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/telephone", "13800000002"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","direction":"outbound","durationSeconds":42,"confidence":0.97,"evidence":"通话"}],
            "unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
        assertEquals(1, communications.listByPerson(right).size());
        CommunicationEvent stored = communications.listByPerson(left).get(0);
        assertEquals(stored.id(), communications.listByPerson(right).get(0).id());
        assertTrue(stored.id() != null && !stored.id().isBlank());
        assertEquals(left, stored.subjectIri());
        assertEquals(right, stored.peerIri());
        assertEquals("call", stored.channel());
        assertEquals(Instant.parse("2026-12-01T10:15:00Z"), stored.occurredAt());
        assertEquals("outbound", stored.direction());
        assertEquals(42, stored.durationSeconds());
        assertEquals(null, stored.size());
        assertEquals("private", stored.layer());
        assertEquals(user.userId(), stored.ownerUserId());
        assertEquals(0.97, stored.confidence(), 0.0001);
        assertEquals(result.batchId(), stored.sourceBatchId());
    }

    @Test
    void offsetlessIsoOccurredAtAutoIngests() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/telephone", "13800000001"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/telephone", "13800000002"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00","direction":"outbound","durationSeconds":42,"confidence":0.97,"evidence":"通话"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
        assertEquals(1, communications.listByPerson(right).size());
        assertEquals(
            java.time.LocalDateTime.parse("2026-12-01T10:15:00").atZone(java.time.ZoneId.systemDefault()).toInstant(),
            communications.listByPerson(left).get(0).occurredAt());
        assertTrue(extract.listReviews(reviewer()).stream()
            .noneMatch(review -> "Communication".equals(review.type()) && "pending".equals(review.status())));
    }

    @Test
    void communicationMissingTimeGoesToReview() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"sms","confidence":0.97,"evidence":"短信"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙发短信")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        ExtractReview pending = extract.listReviews(reviewer()).stream()
            .filter(review -> "Communication".equals(review.type()) && "pending".equals(review.status()))
            .findFirst()
            .orElseThrow();
        assertEquals("communication requires review", pending.reason());
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(0, communications.listByPerson(right).size());
    }

    @Test
    void communicationMissingChannelGoesToReview() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/telephone", "13800000001"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/telephone", "13800000002"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"occurredAt":"2026-12-01T10:15:00Z","direction":"outbound","durationSeconds":42,"confidence":0.97,"evidence":"通话"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        ExtractReview pending = extract.listReviews(reviewer()).stream()
            .filter(review -> "Communication".equals(review.type()) && "pending".equals(review.status()))
            .findFirst()
            .orElseThrow();
        assertEquals("communication requires review", pending.reason());
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(0, communications.listByPerson(right).size());
    }

    @Test
    void communicationsWithoutPersonsGoToReviewAndDoNotWriteByIdentity() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectIdentity":{"email":"jia@example.com"},"peerIdentity":{"email":"yi@example.com"},"channel":"email","occurredAt":"2026-12-01T10:15:00Z","confidence":0.97,"evidence":"邮件"}],
            "unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲给乙发邮件")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "Communication".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(0, communications.listByPerson(right).size());
        assertEquals(2, archives.subjectCount());
        assertTrue(result.pendingReview() >= 1 || "failed".equals(result.status()));
    }

    @Test
    void failedItemRollsBackWrittenCommunicationEvents() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"},
                {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"},
                {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"im","occurredAt":"2026-12-01T10:15:00Z","confidence":0.97,"evidence":"即时通讯"}],
            "unaligned":[],
            "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        hybrid.store.jdbc().execute("DROP TABLE archive_pending_fact");
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲给乙发消息")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals("failed", result.status());
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(0, communications.listByPerson(right).size());
        extract.importStructured(List.of(Map.of("text", "retry")), "private", user);
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(0, communications.listByPerson(right).size());
    }

    @Test
    void identityKeyAlignmentWritesCommunication() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/telephone", "13800000002"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectIdentity":{"email":"jia@example.com"},"peerIdentity":{"telephone":"13800000002"},"channel":"sms","occurredAt":"2026-12-01T10:15:00Z","confidence":0.97,"evidence":"短信"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙发短信")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
        assertEquals(1, communications.listByPerson(right).size());
    }

    @Test
    void nameOnlyCommunicationDoesNotMerge() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        archives.create("Person", Map.of("https://schema.org/name", "乙"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerIdentity":{"name":"乙"},"channel":"call","occurredAt":"2026-12-01T10:15:00Z","confidence":0.97,"evidence":"通话"}],
            "unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertTrue(result.pendingReview() >= 1);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "Communication".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void unknownCommunicationChannelGoesToReview() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"fax","occurredAt":"2026-12-01T10:15:00Z","confidence":0.97,"evidence":"传真"}],
            "unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲给乙发传真")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertTrue(result.pendingReview() >= 1);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "Communication".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(0, communications.listByPerson(right).size());
    }

    @Test
    void lowConfidenceCommunicationGoesToReview() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","confidence":0.89,"evidence":"通话"}],
            "unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertTrue(result.pendingReview() >= 1);
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "Communication".equals(review.type()) && "pending".equals(review.status())));
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(0, communications.listByPerson(right).size());
    }

    @Test
    void missingDirectionDefaultsToUnknownAndGeneratesEventId() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/telephone", "13800000001"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/telephone", "13800000002"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","durationSeconds":42,"confidence":0.97,"evidence":"通话"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
        assertEquals("unknown", communications.listByPerson(left).get(0).direction());
        assertTrue(communications.listByPerson(left).get(0).id() != null
            && !communications.listByPerson(left).get(0).id().isBlank());
        assertEquals(1, communications.listByPerson(right).size());
    }

    @Test
    void approvingPersonRelationReviewWritesBothSides() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[{"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}]},
              {"properties":[{"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"classmate","confidence":0.40,"evidence":"同学"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲乙同学")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "PersonRelation".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(review.id(), reviewer());
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, relations.listByPerson(left).size());
        assertEquals(1, relations.listByPerson(right).size());
    }

    @Test
    void approvingCommunicationReviewWritesBothSides() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/telephone", "13800000001"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/telephone", "13800000002"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","direction":"outbound","durationSeconds":42,"confidence":0.40,"evidence":"通话"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "Communication".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(review.id(), reviewer());
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
        assertEquals(1, communications.listByPerson(right).size());
        CommunicationEvent stored = communications.listByPerson(left).get(0);
        assertEquals(left, stored.subjectIri());
        assertEquals(right, stored.peerIri());
        assertEquals("call", stored.channel());
        assertEquals(Instant.parse("2026-12-01T10:15:00Z"), stored.occurredAt());
        assertEquals("outbound", stored.direction());
        assertEquals(42, stored.durationSeconds());
    }

    @Test
    void rejectingPersonRelationReviewKeepsReasonAndWritesNothing() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"classmate","confidence":0.40,"evidence":"同学"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲乙同学")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "PersonRelation".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        ExtractReview rejected = extract.reject(review.id(), "证据不足", reviewer());
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals("rejected", rejected.status());
        assertEquals("证据不足", rejected.rejectReason());
        assertEquals("同学", rejected.candidate().get("evidence"));
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(0, relations.listByPerson(right).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void rejectingCommunicationReviewKeepsReasonAndWritesNothing() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/telephone", "13800000001"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/telephone", "13800000002"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","direction":"outbound","durationSeconds":42,"confidence":0.40,"evidence":"通话"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "Communication".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        ExtractReview rejected = extract.reject(review.id(), "时间对不上", reviewer());
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals("rejected", rejected.status());
        assertEquals("时间对不上", rejected.rejectReason());
        assertEquals("通话", rejected.candidate().get("evidence"));
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(0, communications.listByPerson(right).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void unmatchedPersonRelationReviewApprovesWithConfirmedExistingIris() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toIdentity":{"email":"nobody@example.com"},"type":"family","confidence":0.96,"evidence":"亲属"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲的亲属")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "PersonRelation".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(review.id(), reviewer(), Map.of("fromIri", left, "toIri", right));
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, relations.listByPerson(left).size());
        assertEquals(right, relations.listByPerson(left).get(0).toIri());
        assertEquals(1, relations.listByPerson(right).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void unmatchedCommunicationReviewApprovesWithConfirmedExistingIris() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerIdentity":{"email":"nobody@example.com"},"channel":"email","occurredAt":"2026-12-01T10:15:00Z","confidence":0.97,"evidence":"邮件"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给陌生人发邮件")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "Communication".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(review.id(), reviewer(), Map.of("subjectIri", left, "peerIri", right));
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
        assertEquals(right, communications.listByPerson(left).get(0).peerIri());
        assertEquals(1, communications.listByPerson(right).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void confirmingMissingOrNonPersonIriIsRejected() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String org = archives.create("Organization", Map.of(
            "https://schema.org/name", "某研究所"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toIdentity":{"email":"nobody@example.com"},"type":"family","confidence":0.96,"evidence":"亲属"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲的亲属")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "PersonRelation".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        RuntimeException missing = assertThrows(RuntimeException.class, () -> extract.approve(
            review.id(), reviewer(), Map.of("fromIri", left, "toIri", "https://archive.local/id/person/missing")));
        assertTrue(missing.getMessage().contains("existing person"));
        RuntimeException nonPerson = assertThrows(RuntimeException.class, () -> extract.approve(
            review.id(), reviewer(), Map.of("fromIri", left, "toIri", org)));
        assertTrue(nonPerson.getMessage().contains("existing person"));
        ExtractReview stillPending = extract.listReviews(reviewer()).stream()
            .filter(item -> review.id().equals(item.id()))
            .findFirst()
            .orElseThrow();
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals("pending", stillPending.status());
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void approvingUnmatchedPersonRelationFailsAndDoesNotCreatePerson() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toIdentity":{"email":"nobody@example.com"},"type":"family","confidence":0.96,"evidence":"亲属"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲的亲属")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "PersonRelation".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        RuntimeException error = assertThrows(RuntimeException.class, () -> extract.approve(review.id(), reviewer()));
        assertTrue(error.getMessage().contains("existing persons"));
        ExtractReview stillPending = extract.listReviews(reviewer()).stream()
            .filter(item -> review.id().equals(item.id()))
            .findFirst()
            .orElseThrow();
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals("pending", stillPending.status());
        assertEquals(0, relations.listByPerson(left).size());
        assertEquals(1, archives.subjectCount());
    }

    @Test
    void approvingUnmatchedCommunicationFailsAndDoesNotCreatePerson() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerIdentity":{"email":"nobody@example.com"},"channel":"email","occurredAt":"2026-12-01T10:15:00Z","confidence":0.97,"evidence":"邮件"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给陌生人发邮件")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "Communication".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        RuntimeException error = assertThrows(RuntimeException.class, () -> extract.approve(review.id(), reviewer()));
        assertTrue(error.getMessage().contains("existing persons"));
        ExtractReview stillPending = extract.listReviews(reviewer()).stream()
            .filter(item -> review.id().equals(item.id()))
            .findFirst()
            .orElseThrow();
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals("pending", stillPending.status());
        assertEquals(0, communications.listByPerson(left).size());
        assertEquals(1, archives.subjectCount());
    }

    @Test
    void approvingPersonRelationReviewResolvesIdentityWhenIrisMissing() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[],"organizations":[],"relations":[],
            "personRelations":[{"fromIdentity":{"email":"jia@example.com"},"toIdentity":{"email":"yi@example.com"},"type":"colleague","confidence":0.96,"evidence":"同事"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "PersonRelation".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(review.id(), reviewer());
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, relations.listByPerson(left).size());
        assertEquals(1, relations.listByPerson(right).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void approvingCommunicationReviewResolvesIdentityWhenIrisMissing() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String left = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String right = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectIdentity":{"email":"jia@example.com"},"peerIdentity":{"email":"yi@example.com"},"channel":"email","occurredAt":"2026-12-01T10:15:00Z","confidence":0.97,"evidence":"邮件"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙发邮件")), "private", user);
        ExtractReview review = extract.listReviews(reviewer()).stream()
            .filter(item -> "Communication".equals(item.type()) && "pending".equals(item.status()))
            .findFirst()
            .orElseThrow();
        extract.approve(review.id(), reviewer());
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
        assertEquals(1, communications.listByPerson(right).size());
        assertEquals(2, archives.subjectCount());
    }

    @Test
    void approvingPersonRelationInMultiItemBatchWritesTheSameItemPersons() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        String jia = archives.create("Person", Map.of(
            "https://schema.org/name", "甲",
            "https://schema.org/email", "jia@example.com"), user);
        String yi = archives.create("Person", Map.of(
            "https://schema.org/name", "乙",
            "https://schema.org/email", "yi@example.com"), user);
        String bing = archives.create("Person", Map.of(
            "https://schema.org/name", "丙",
            "https://schema.org/email", "bing@example.com"), user);
        String ding = archives.create("Person", Map.of(
            "https://schema.org/name", "丁",
            "https://schema.org/email", "ding@example.com"), user);
        ExtractService extract = extractWithCatalog(request -> {
            String payload = request.payload() == null ? "" : request.payload();
            if (payload.contains("第二组")) {
                return """
                    {"persons":[
                      {"properties":[{"iri":"https://schema.org/email","value":"bing@example.com","confidence":0.99,"evidence":"mail"}]},
                      {"properties":[{"iri":"https://schema.org/email","value":"ding@example.com","confidence":0.99,"evidence":"mail"}]}
                    ],"organizations":[],"relations":[],
                    "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"colleague","confidence":0.40,"evidence":"同事"}],
                    "communications":[],"unaligned":[]}
                    """;
            }
            return """
                {"persons":[
                  {"properties":[{"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}]},
                  {"properties":[{"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}]}
                ],"organizations":[],"relations":[],
                "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"classmate","confidence":0.40,"evidence":"同学"}],
                "communications":[],"unaligned":[]}
                """;
        });
        extract.importStructured(List.of(
            Map.of("text", "第一组甲乙同学"),
            Map.of("text", "第二组丙丁同事")), "private", user);
        List<ExtractReview> pendingRelations = extract.listReviews(reviewer()).stream()
            .filter(item -> "PersonRelation".equals(item.type()) && "pending".equals(item.status()))
            .toList();
        assertEquals(2, pendingRelations.size());
        assertTrue(extract.listReviews(reviewer()).stream()
            .filter(item -> "Person".equals(item.type()) && "pending".equals(item.status()))
            .count() >= 4);
        for (ExtractReview review : pendingRelations) {
            Object fromIri = review.candidate().get("fromIri");
            Object toIri = review.candidate().get("toIri");
            assertTrue(fromIri == null || String.valueOf(fromIri).isBlank() || "null".equals(String.valueOf(fromIri)));
            assertTrue(toIri == null || String.valueOf(toIri).isBlank() || "null".equals(String.valueOf(toIri)));
            extract.approve(review.id(), reviewer());
        }
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, relations.listByPerson(jia).size());
        assertEquals(yi, relations.listByPerson(jia).get(0).toIri());
        assertEquals("classmate", relations.listByPerson(jia).get(0).type());
        assertEquals(1, relations.listByPerson(yi).size());
        assertEquals(1, relations.listByPerson(bing).size());
        assertEquals(ding, relations.listByPerson(bing).get(0).toIri());
        assertEquals("colleague", relations.listByPerson(bing).get(0).type());
        assertEquals(1, relations.listByPerson(ding).size());
        assertEquals(4, archives.subjectCount());
    }

    @Test
    void extractPromptIncludesRelationTypesAndChannels() {
        List<ExtractCall> captured = new ArrayList<>();
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            captured.add(request);
            return """
                {"persons":[{"properties":[
                  {"iri":"https://schema.org/name","value":"丁","confidence":0.99,"evidence":"丁"},
                  {"iri":"https://schema.org/email","value":"ding@example.com","confidence":0.99,"evidence":"mail"}
                ]}],"organizations":[],"relations":[],"unaligned":[]}
                """;
        }, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "丁 ding@example.com")), "private", importer());
        assertEquals(1, captured.size());
        assertTrue(captured.get(0).relationTypes().stream().anyMatch(item -> "colleague".equals(item.get("code"))));
        assertTrue(captured.get(0).communicationChannels().stream().anyMatch(item -> "call".equals(item.get("code"))));
    }

    @Test
    void extractPropertyListIncludesRecordProperties() {
        List<ExtractCall> captured = new ArrayList<>();
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            captured.add(request);
            return """
                {"persons":[{"properties":[
                  {"iri":"https://schema.org/name","value":"丁","confidence":0.99,"evidence":"丁"},
                  {"iri":"https://schema.org/email","value":"ding@example.com","confidence":0.99,"evidence":"mail"}
                ]}],"organizations":[],"relations":[],"unaligned":[]}
                """;
        }, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "丁")), "private", importer());
        assertEquals(1, captured.size());
        assertFalse(captured.get(0).properties().isEmpty());
        Map<String, Object> workExperience = captured.get(0).properties().stream()
            .filter(item -> "https://archive.local/ontology/archive#workExperience".equals(item.get("iri")))
            .findFirst()
            .orElseThrow();
        assertEquals("record", workExperience.get("valueType"));
        assertTrue(workExperience.get("recordFields") instanceof List<?>);
        assertTrue(((List<?>) workExperience.get("recordFields")).stream()
            .anyMatch(field -> field instanceof Map<?, ?> map && "organization".equals(map.get("name"))));
        assertTrue(captured.get(0).properties().stream()
            .anyMatch(item -> "https://archive.local/ontology/archive#educationExperience".equals(item.get("iri"))));
    }

    @Test
    void organizationNameInObjectPropertyDoesNotBlockPersonIngest() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao-orgname@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"https://schema.org/worksFor","value":"联合研究所","confidence":0.95,"evidence":"任职联合研究所"},
              {"iri":"https://archive.local/ontology/archive#sourceDocument","value":"个人简历","confidence":0.90,"evidence":"个人简历"}
            ]}],"organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"联合研究所","confidence":0.95,"evidence":"联合研究所"},
              {"iri":"https://schema.org/taxID","value":"91110000TEST00001X","confidence":0.95,"evidence":"税号"},
              {"iri":"https://archive.local/ontology/archive#sourceDocument","value":"个人简历","confidence":0.90,"evidence":"个人简历"}
            ]}],"relations":[{"personIndex":0,"organizationIndex":0,"property":"worksFor","confidence":0.95}],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(
            List.of(Map.of("text", "赵六 zhao-orgname@example.com 联合研究所")), "private", importer());
        assertEquals(2, result.ingested());
        assertEquals(0, result.pendingReview());

        String personIri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao-orgname@example.com", importer()).get(0);
        ArchiveView person = hybrid.archives.getVisible(personIri, importer());
        assertEquals("赵六", person.privateValues().get("https://schema.org/name"));
        Object worksFor = person.privateValues().get("https://schema.org/worksFor");
        assertTrue(worksFor != null && String.valueOf(worksFor).startsWith("https://archive.local/id/org/"));
        ArchiveView org = hybrid.archives.getVisible(String.valueOf(worksFor), importer());
        assertEquals("联合研究所", org.privateValues().get("https://schema.org/name"));
    }

    @Test
    void secondImportKeepsExistingMultiValuedJobTitle() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            String text = String.valueOf(request.payload());
            String title = text.contains("科技委主任") ? "科技委主任" : "首席研究员";
            return """
                {"persons":[{"properties":[
                  {"iri":"https://schema.org/name","value":"林启年","confidence":0.95,"evidence":"林启年"},
                  {"iri":"https://schema.org/identifier","value":"110101198403156718","confidence":0.95,"evidence":"证件号"},
                  {"iri":"https://schema.org/jobTitle","value":"%s","confidence":0.95,"evidence":"%s"}
                ]}],"organizations":[],"relations":[],"unaligned":[]}
                """.formatted(title, title);
        }, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "林启年 首席研究员")), "private", importer());
        extract.importStructured(List.of(Map.of("text", "林启年 科技委主任")), "private", importer());
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/identifier", "110101198403156718", importer()).get(0);
        Object jobTitle = hybrid.archives.getVisible(iri, importer()).privateValues().get("https://schema.org/jobTitle");
        String text = String.valueOf(jobTitle);
        assertTrue(text.contains("首席研究员"), "first job title should remain, got " + text);
        assertTrue(text.contains("科技委主任"), "second job title should be kept, got " + text);
    }

    @Test
    void secondImportDoesNotDuplicatePersonRelation() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"colleague","confidence":0.96,"evidence":"同事"}],
            "communications":[],"unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
        extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
        String left = archives.findIrisByProperty("Person", "https://schema.org/email", "jia@example.com", user).get(0);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        long colleagueCount = relations.listByPerson(left).stream()
            .filter(relation -> "colleague".equals(relation.type()))
            .map(relation -> relation.iri().replace("#reverse", ""))
            .distinct()
            .count();
        assertEquals(1, colleagueCount);
    }

    @Test
    void swappedEndpointImportDoesNotDuplicatePersonRelation() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        ExtractService extract = extractWithCatalog(request -> {
            if (String.valueOf(request.payload()).contains("乙与甲是同事")) {
                return """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"colleague","confidence":0.96,"evidence":"同事"}],
            "communications":[],"unaligned":[]}
            """;
            }
            return """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
              ]}
            ],"organizations":[],"relations":[],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"colleague","confidence":0.96,"evidence":"同事"}],
            "communications":[],"unaligned":[]}
            """;
        });
        extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
        extract.importStructured(List.of(Map.of("text", "乙与甲是同事")), "private", user);
        String left = archives.findIrisByProperty("Person", "https://schema.org/email", "jia@example.com", user).get(0);
        RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
        long colleagueCount = relations.listByPerson(left).stream()
            .filter(relation -> "colleague".equals(relation.type()))
            .map(relation -> relation.iri().replace("#reverse", ""))
            .distinct()
            .count();
        assertEquals(1, colleagueCount);
    }

    @Test
    void secondImportDoesNotDuplicateCommunication() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","direction":"outbound","durationSeconds":42,"confidence":0.97,"evidence":"通话"}],
            "unaligned":[]}
            """);
        extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        String left = archives.findIrisByProperty("Person", "https://schema.org/telephone", "13800000001", user).get(0);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
    }

    @Test
    void swappedEndpointImportDoesNotDuplicateCommunication() {
        ArchiveService archives = hybrid.archives;
        CurrentUser user = importer();
        ExtractService extract = extractWithCatalog(request -> {
            String text = String.valueOf(request.payload());
            if (text.contains("乙接到甲的电话")) {
                return """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","direction":"inbound","durationSeconds":42,"confidence":0.97,"evidence":"通话"}],
            "unaligned":[]}
            """;
            }
            return """
            {"persons":[
              {"properties":[
                {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
                {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
              ]},
              {"properties":[
                {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
                {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
              ]}
            ],"organizations":[],"relations":[],"personRelations":[],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","direction":"outbound","durationSeconds":42,"confidence":0.97,"evidence":"通话"}],
            "unaligned":[]}
            """;
        });
        extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
        extract.importStructured(List.of(Map.of("text", "乙接到甲的电话")), "private", user);
        String left = archives.findIrisByProperty("Person", "https://schema.org/telephone", "13800000001", user).get(0);
        CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
        assertEquals(1, communications.listByPerson(left).size());
    }

    @Test
    void extractedValueForRecordPropertyAutoIngests() {
        String workExperience = "https://archive.local/ontology/archive#workExperience";
        String education = "https://archive.local/ontology/archive#educationExperience";
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"%s","value":"某公司工程师","confidence":0.96,"evidence":"履历"},
              {"iri":"educationExperience","value":"甲大学本科","confidence":0.96,"evidence":"履历"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """.formatted(workExperience), hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertEquals(0, result.pendingReview());
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        ArchiveView person = hybrid.archives.getVisible(iri, importer());
        assertEquals("某公司工程师", firstRecord(person.privateValues().get(workExperience)).get("organization"));
        assertEquals("甲大学本科", firstRecord(person.privateValues().get(education)).get("school"));
        assertTrue(extract.listReviews(reviewer()).isEmpty());
    }

    @Test
    void schemaOrgPrefixedRecordIriAutoIngests() {
        String education = "https://archive.local/ontology/archive#educationExperience";
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"https://schema.org/educationExperience","value":[{"school":"乙大学","degree":"硕士"}],"confidence":0.90,"evidence":"履历"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertEquals(0, result.pendingReview());
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        assertEquals("乙大学", firstRecord(
            hybrid.archives.getVisible(iri, importer()).privateValues().get(education)).get("school"));
    }

    @Test
    void extractedRecordBelowThresholdGoesToReview() {
        String education = "https://archive.local/ontology/archive#educationExperience";
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"educationExperience","value":[{"school":"甲大学","degree":"本科"}],"confidence":0.85,"evidence":"履历"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(0, result.ingested());
        assertEquals(1, result.pendingReview());
        assertTrue(hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).isEmpty());
        assertTrue(extract.listReviews(reviewer()).stream()
            .anyMatch(review -> "Person".equals(review.type())
                && String.valueOf(review.candidate()).contains(education)));
    }

    @Test
    void worksForAndJobTitleAlsoWriteWorkExperience() {
        String workExperience = "https://archive.local/ontology/archive#workExperience";
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"https://schema.org/jobTitle","value":"工程师","confidence":0.95,"evidence":"职务"}
            ]}],"organizations":[{"properties":[
              {"iri":"https://schema.org/name","value":"名称合并研究所","confidence":0.95,"evidence":"单位"}
            ]}],"relations":[{"personIndex":0,"organizationIndex":0,"property":"https://schema.org/worksFor","confidence":0.95}],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(2, result.ingested());
        assertEquals(0, result.pendingReview());
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        Map<String, Object> record = firstRecord(
            hybrid.archives.getVisible(iri, importer()).privateValues().get(workExperience));
        assertEquals("名称合并研究所", record.get("organization"));
        assertEquals("工程师", record.get("title"));
    }

    @Test
    void extractedStructuredRecordObjectAutoIngests() {
        String education = "https://archive.local/ontology/archive#educationExperience";
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"educationExperience","value":[{"school":"甲大学","degree":"本科","major":"自动化"}],"confidence":0.96,"evidence":"履历"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertEquals(0, result.pendingReview());
        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        Map<String, Object> record = firstRecord(
            hybrid.archives.getVisible(iri, importer()).privateValues().get(education));
        assertEquals("甲大学", record.get("school"));
        assertEquals("本科", record.get("degree"));
        assertEquals("自动化", record.get("major"));
        assertTrue(extract.listReviews(reviewer()).isEmpty());
    }

    @Test
    void approvingPersonReviewWritesSameNamedProposalRecord() {
        String workExperience = "https://archive.local/ontology/archive#workExperience";
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.40,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"工作履历","value":"某公司工程师","confidence":0.96,"evidence":"履历"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"workExperience","label":"工作履历","type":"Person","valueType":"string","multiValued":true,"evidence":"履历"}]}
            """, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        ExtractReview personReview = extract.listReviews(reviewer()).stream()
            .filter(review -> "Person".equals(review.type())).findFirst().orElseThrow();

        extract.approve(personReview.id(), reviewer());

        String iri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        assertEquals("某公司工程师", firstRecord(
            hybrid.archives.getVisible(iri, importer()).privateValues().get(workExperience)).get("organization"));
        assertTrue(extract.listReviews(reviewer()).stream().noneMatch(review -> "Person".equals(review.type())));
        assertEquals(1, hybrid.archives.subjectCount());
    }

    @Test
    void proposalNamedLikeRecordPropertyWritesRecordWithoutFailingImportOrPublish() {
        String workExperience = "https://archive.local/ontology/archive#workExperience";
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"workExperience","value":"某公司工程师","confidence":0.96,"evidence":"履历"},
              {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[
              {"name":"workExperience","label":"工作经历","type":"Person","valueType":"string","multiValued":true,"evidence":"履历"},
              {"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
            """, hybrid.store);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
        assertEquals(1, result.ingested());
        assertEquals(0, result.failed());
        assertEquals(List.of("https://archive.local/ontology/archive#riskLevel"),
            extract.proposedProperties().listProposals().stream().map(item -> item.iri()).toList());
        assertEquals(List.of("https://archive.local/ontology/archive#riskLevel"),
            extract.proposedProperties().listPendingFacts().stream().map(item -> item.propertyIri()).toList());

        String personIri = hybrid.archives.findIrisByProperty(
            "Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
        assertEquals("某公司工程师", firstRecord(
            hybrid.archives.getVisible(personIri, importer()).privateValues().get(workExperience)).get("organization"));

        List<ExtractReview> reviews = extract.listReviews(reviewer());
        assertEquals(1, reviews.size());
        ExtractReview proposalReview = reviews.get(0);
        assertEquals("OntologyProposal", proposalReview.type());
        assertEquals("workExperience", proposalReview.candidate().get("name"));
        extract.approve(proposalReview.id(), reviewer());
        assertEquals(1, extract.proposedProperties().listProposals().size());
        assertEquals(1, extract.proposedProperties().listPendingFacts().size());

        hybrid.ontology.publish();
        assertEquals(1, extract.promotePublishedFacts());
        assertTrue(extract.proposedProperties().listPendingFacts().isEmpty());
    }

    @Test
    void publicRecordIngestDoesNotExposePrivateName() {
        CurrentUser writer = new CurrentUser(
            2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import", "archive:read", "archive:write"));
        String iri = hybrid.archives.ingestNew("Person", Map.of(
            "https://schema.org/name", "私有姓名",
            "https://schema.org/email", "zhao@example.com"), "private", writer);
        String workExperience = "https://archive.local/ontology/archive#workExperience";
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
              {"iri":"workExperience","value":"某公司工程师","confidence":0.96,"evidence":"履历"}
            ]}],"organizations":[],"relations":[],"unaligned":[],
            "proposedProperties":[{"name":"workExperience","label":"工作经历","type":"Person","valueType":"string","multiValued":true,"evidence":"履历"}]}
            """, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "zhao@example.com")), "public", writer);
        ExtractReview personReview = extract.listReviews(reviewer()).stream()
            .filter(item -> "Person".equals(item.type())).findFirst().orElseThrow();
        extract.approve(personReview.id(), reviewer());

        ArchiveView publicView = hybrid.archives.getVisible(iri, reviewer());
        assertEquals("某公司工程师", firstRecord(publicView.publicValues().get(workExperience)).get("organization"));
        assertFalse(publicView.publicValues().containsKey("https://schema.org/name"));
        assertTrue(extract.listReviews(reviewer()).stream()
            .noneMatch(item -> "与结构化记录同名，需在人物详情手工录入".equals(item.reason())));
    }

    @Test
    void missingCommunicationsFieldKeepsLegacyIngest() {
        ExtractService extract = extractWithCatalog(request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"丙","confidence":0.99,"evidence":"丙"},
              {"iri":"https://schema.org/email","value":"bing-comm@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """);
        ExtractResult result = extract.importStructured(List.of(Map.of("text", "丙 bing-comm@example.com")), "private", importer());
        assertEquals(1, result.ingested());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstRecord(Object value) {
        if (value instanceof List<?> list) {
            assertFalse(list.isEmpty());
            assertTrue(list.get(0) instanceof Map<?, ?>);
            return (Map<String, Object>) list.get(0);
        }
        assertTrue(value instanceof Map<?, ?>, String.valueOf(value));
        return (Map<String, Object>) value;
    }

    private ExtractService extractWithCatalog(ExtractExpert expert) {
        return ExtractService.open(hybrid.ontology, hybrid.archives, expert, hybrid.store);
    }

    private static CurrentUser reviewer() {
        return new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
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

    private static Object firstValue(Object value) {
        if (value instanceof List<?> list) {
            return list.isEmpty() ? null : list.get(0);
        }
        return value;
    }
}

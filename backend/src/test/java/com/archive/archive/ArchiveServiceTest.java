package com.archive.archive;

import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveServiceTest {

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

    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read", "archive:import"));
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void privateLayerIsHiddenFromOtherUsers() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveView self = service.getVisible(iri, zhangsan);
        ArchiveView other = service.getVisible(iri, lisi);
        ArchiveView adminView = service.getVisible(iri, admin);

        assertEquals("13800000009", self.privateValues().get("https://schema.org/telephone"));
        assertFalse(other.privateValues().containsKey("https://schema.org/telephone"));
        assertEquals("赵六", other.publicValues().get("https://schema.org/name"));
        assertEquals("13800000009", adminView.adminPrivateByUser().get("2").get("https://schema.org/telephone"));
    }

    @Test
    void createPersonAndOrganizationUseStableIris() {
        ArchiveService service = hybrid.archives;
        String personIri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        String orgIri = service.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);

        assertTrue(personIri.startsWith("https://archive.local/id/person/"));
        assertTrue(orgIri.startsWith("https://archive.local/id/org/"));
        assertEquals("Organization", service.getVisible(orgIri, lisi).type());
        assertEquals("某研究所", service.getVisible(orgIri, lisi).publicValues().get("https://schema.org/name"));
    }

    @Test
    void unknownOrDeprecatedPropertyWritesAreRejected() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);

        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class, () ->
            service.putPrivate(iri, Map.of("https://schema.org/notARealProperty", "x"), zhangsan));
        assertTrue(unknown.getMessage().contains("unknown property IRI"));

        IllegalArgumentException unknownCreate = assertThrows(IllegalArgumentException.class, () ->
            service.create("Person", Map.of(
                "https://schema.org/name", "赵六",
                "https://archive.local/ontology/archive#personName", "赵六"), zhangsan));
        assertTrue(unknownCreate.getMessage().contains("unknown property IRI"));
    }

    @Test
    void createWithoutSchemaNameIsRejected() {
        ArchiveService service = hybrid.archives;
        IllegalArgumentException person = assertThrows(IllegalArgumentException.class, () ->
            service.create("Person", Map.of(), zhangsan));
        assertTrue(person.getMessage().contains("schema.org/name") || person.getMessage().contains("name"));
        IllegalArgumentException org = assertThrows(IllegalArgumentException.class, () ->
            service.create("Organization", Map.of("https://schema.org/legalName", "某研究所"), zhangsan));
        assertTrue(org.getMessage().contains("schema.org/name") || org.getMessage().contains("name"));
    }

    @Test
    void putPublicRejectsEmptyOrMissingSchemaName() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);

        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class, () ->
            service.putPublic(iri, Map.of("https://schema.org/name", "  "), zhangsan));
        assertTrue(empty.getMessage().contains("schema.org/name") || empty.getMessage().contains("name"));

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
            service.putPublic(iri, Map.of("https://schema.org/name", ""), zhangsan));
        assertTrue(missing.getMessage().contains("schema.org/name") || missing.getMessage().contains("name"));

        ArchiveView view = service.getVisible(iri, zhangsan);
        assertEquals("赵六", view.publicValues().get("https://schema.org/name"));
    }

    @Test
    void clearingPrivateNameRestoresPublicName() {
        ArchiveService service = hybrid.archives;
        String name = "https://schema.org/name";
        String iri = service.ingestNew("Person", Map.of(name, "私有姓名"), "private", zhangsan);
        service.putPublic(iri, Map.of(name, "公开姓名"), zhangsan);

        for (Object cleared : List.of(List.of(), "  ", List.of(""))) {
            service.putPrivate(iri, Map.of(name, "私有姓名"), zhangsan);
            service.putPrivate(iri, Map.of(name, cleared), zhangsan);
            ArchiveView view = service.getVisible(iri, zhangsan);
            assertFalse(view.privateValues().containsKey(name), "[" + cleared + "]");
            assertEquals("公开姓名", view.publicValues().get(name));
        }
        assertEquals(List.of(new ArchiveOption(iri, "公开姓名")),
            service.objectOptions("Organization", zhangsan).get("https://schema.org/employee"));
        assertThrows(IllegalArgumentException.class,
            () -> service.putPublic(iri, Map.of(name, List.of()), zhangsan));
    }

    @Test
    void clearingPrivateNameIsRejectedWithoutPublicName() {
        ArchiveService service = hybrid.archives;
        String name = "https://schema.org/name";
        String iri = service.ingestNew("Person", Map.of(name, "私有姓名"), "private", zhangsan);

        IllegalArgumentException rejected = assertThrows(IllegalArgumentException.class,
            () -> service.putPrivate(iri, Map.of(name, List.of()), zhangsan));
        assertEquals("该档案没有公开的「显示名」，不能清空私有值", rejected.getMessage());
        assertEquals("私有姓名", service.getVisible(iri, zhangsan).privateValues().get(name));
    }

    @Test
    void deprecatedLocalPropertyRejectsWritesButKeepsExistingValue() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService service = hybrid.archives;
        String propertyIri = "https://archive.local/ontology/archive#riskLevel";
        ontology.addLocalProperty("Person", propertyIri, "风险等级", "string", false);
        ontology.publish();

        String iri = service.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            propertyIri, "高"), zhangsan);
        ontology.deprecateProperty(propertyIri);
        ontology.publish();

        IllegalArgumentException rejected = assertThrows(IllegalArgumentException.class, () ->
            service.putPublic(iri, Map.of(propertyIri, "低"), zhangsan));
        assertTrue(rejected.getMessage().contains("deprecated"));
        assertEquals("高", service.getVisible(iri, zhangsan).publicValues().get(propertyIri));
    }

    @Test
    void requiredLocalPropertyIsValidatedOnWrite() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService service = hybrid.archives;
        String propertyIri = "https://archive.local/ontology/archive#riskLevel";
        ontology.addLocalProperty("Person", propertyIri, "风险等级", "string", false);
        ontology.publish();
        ontology.updateProperty(propertyIri, Map.of("required", true));
        ontology.publish();

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
            service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan));
        assertTrue(missing.getMessage().contains("riskLevel") || missing.getMessage().contains("required"));

        String iri = service.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            propertyIri, "高"), zhangsan);
        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class, () ->
            service.putPublic(iri, Map.of(propertyIri, "  "), zhangsan));
        assertTrue(empty.getMessage().contains("riskLevel") || empty.getMessage().contains("required"));
        assertEquals("高", service.getVisible(iri, zhangsan).publicValues().get(propertyIri));
    }

    @Test
    void localPropertyTypeChangeIsRejectedAfterFactsExist() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService service = hybrid.archives;
        String propertyIri = "https://archive.local/ontology/archive#riskLevel";
        ontology.addLocalProperty("Person", propertyIri, "风险等级", "string", false);
        ontology.publish();
        service.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            propertyIri, "高"), zhangsan);

        IllegalArgumentException rejected = assertThrows(IllegalArgumentException.class, () ->
            ontology.updateProperty(propertyIri, Map.of("valueType", "date")));
        assertTrue(rejected.getMessage().toLowerCase().contains("type")
            || rejected.getMessage().contains("类型")
            || rejected.getMessage().contains("fact"));
        ontology.publish();
        assertEquals("string", ontology.uiSchema("Person").properties().stream()
            .filter(p -> p.iri().equals(propertyIri)).findFirst().orElseThrow().valueType());
    }

    @Test
    @org.junit.jupiter.api.Timeout(240)
    void archiveWritesAndOntologyTypeChecksDoNotDeadlock() throws Exception {
        // Archive writes must not hold ArchiveService while calling OntologyService;
        // updateProperty holds OntologyService then ArchiveService.hasFactsForProperty.
        OntologyService ontology = hybrid.ontology;
        ArchiveService service = hybrid.archives;
        String propertyIri = "https://archive.local/ontology/archive#riskLevel";
        ontology.addLocalProperty("Person", propertyIri, "风险等级", "string", false);
        ontology.publish();
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<?> writes = pool.submit(() -> {
            start.await();
            for (int i = 0; i < 200; i++) {
                service.putPublic(iri, Map.of("https://schema.org/jobTitle", "职务" + i), zhangsan);
            }
            return null;
        });
        Future<?> checks = pool.submit(() -> {
            start.await();
            for (int i = 0; i < 200; i++) {
                ontology.updateProperty(propertyIri, Map.of("valueType", "string"));
                ontology.uiSchema("Person");
            }
            return null;
        });
        start.countDown();
        try {
            writes.get(180, TimeUnit.SECONDS);
            checks.get(180, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void missingArchiveIsNotFound() {
        ArchiveService service = hybrid.archives;
        assertThrows(ArchiveNotFoundException.class, () ->
            service.getVisible("https://archive.local/id/person/missing", zhangsan));
        assertThrows(ArchiveNotFoundException.class, () ->
            service.putPrivate("https://archive.local/id/person/missing",
                Map.of("https://schema.org/telephone", "13800000009"), zhangsan));
    }

    @Test
    void privateOnlyArchiveIsInvisibleToOtherUsers() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveView self = service.getVisible(iri, zhangsan);
        assertEquals("13800000009", self.privateValues().get("https://schema.org/telephone"));
        ArchiveView other = service.getVisible(iri, lisi);
        assertEquals("赵六", other.publicValues().get("https://schema.org/name"));
        assertFalse(other.privateValues().containsKey("https://schema.org/telephone"));
        ArchiveView adminView = service.getVisible(iri, admin);
        assertEquals("13800000009", adminView.adminPrivateByUser().get("2").get("https://schema.org/telephone"));
    }

    @Test
    void worksForWritesReverseEmployeeFact() {
        ArchiveService service = hybrid.archives;
        String orgIri = service.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);
        String personIri = service.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/worksFor", orgIri), zhangsan);

        ArchiveView person = service.getVisible(personIri, lisi);
        ArchiveView org = service.getVisible(orgIri, lisi);
        assertEquals(orgIri, person.publicValues().get("https://schema.org/worksFor"));
        assertEquals(personIri, org.publicValues().get("https://schema.org/employee"));
    }

    @Test
    void adminViewingOthersPrivateLayerDoesNotWriteAudit() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveView owner = service.getVisible(iri, zhangsan);
        assertEquals("13800000009", owner.privateValues().get("https://schema.org/telephone"));
        assertTrue(service.auditRecords().isEmpty());

        ArchiveView adminView = service.getVisible(iri, admin);
        assertEquals("13800000009", adminView.adminPrivateByUser().get("2").get("https://schema.org/telephone"));
        assertTrue(service.auditRecords().isEmpty());
    }

    @Test
    void invisibleArchiveRejectsPrivateWriteAndStaysHidden() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveView other = service.getVisible(iri, lisi);
        assertEquals("赵六", other.publicValues().get("https://schema.org/name"));
        assertFalse(other.privateValues().containsKey("https://schema.org/telephone"));
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13900000000"), lisi);
        ArchiveView owner = service.getVisible(iri, zhangsan);
        assertEquals("13800000009", owner.privateValues().get("https://schema.org/telephone"));
        assertFalse(owner.privateValues().containsValue("13900000000"));
        ArchiveView otherAfter = service.getVisible(iri, lisi);
        assertEquals("13900000000", otherAfter.privateValues().get("https://schema.org/telephone"));
    }

    @Test
    void replacingPrivateWorksForMovesReverseEmployeeFact() {
        ArchiveService service = hybrid.archives;
        String orgA = service.create("Organization", Map.of("https://schema.org/name", "机构A"), zhangsan);
        String orgB = service.create("Organization", Map.of("https://schema.org/name", "机构B"), zhangsan);
        String personIri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);

        service.putPrivate(personIri, Map.of("https://schema.org/worksFor", orgA), zhangsan);
        ArchiveView orgABefore = service.getVisible(orgA, zhangsan);
        assertEquals(personIri, orgABefore.privateValues().get("https://schema.org/employee"));

        service.putPrivate(personIri, Map.of("https://schema.org/worksFor", orgB), zhangsan);

        ArchiveView person = service.getVisible(personIri, zhangsan);
        ArchiveView orgAAfter = service.getVisible(orgA, zhangsan);
        ArchiveView orgBAfter = service.getVisible(orgB, zhangsan);
        ArchiveView orgAOther = service.getVisible(orgA, lisi);
        ArchiveView orgBOther = service.getVisible(orgB, lisi);

        assertEquals(orgB, person.privateValues().get("https://schema.org/worksFor"));
        assertFalse(orgAAfter.privateValues().containsKey("https://schema.org/employee"));
        assertEquals(personIri, orgBAfter.privateValues().get("https://schema.org/employee"));
        assertFalse(orgAOther.privateValues().containsKey("https://schema.org/employee"));
        assertFalse(orgBOther.privateValues().containsKey("https://schema.org/employee"));
        assertFalse(orgAAfter.publicValues().containsKey("https://schema.org/employee"));
        assertFalse(orgBAfter.publicValues().containsKey("https://schema.org/employee"));
    }

    @Test
    void findIrisByPropertyUsesOnlyFactsVisibleToCurrentUser() {
        ArchiveService service = hybrid.archives;
        String iri = service.ingestNew("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/email", "secret-a@example.com"), "private", zhangsan);

        assertEquals(List.of(iri), service.findIrisByProperty(
            "Person", "https://schema.org/email", "secret-a@example.com", zhangsan));
        assertEquals(List.of(), service.findIrisByProperty(
            "Person", "https://schema.org/email", "secret-a@example.com", lisi));
        assertEquals(List.of(iri), service.findIrisByProperty(
            "Person", "https://schema.org/email", "secret-a@example.com", admin));

        String publicIri = service.create("Person", Map.of(
            "https://schema.org/name", "钱七",
            "https://schema.org/email", "public@example.com"), zhangsan);
        assertEquals(List.of(publicIri), service.findIrisByProperty(
            "Person", "https://schema.org/email", "public@example.com", lisi));
    }

    @Test
    void samePropertyKeepsPublicAndPrivateValuesSeparate() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/telephone", "010-00000000"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveView self = service.getVisible(iri, zhangsan);
        ArchiveView other = service.getVisible(iri, lisi);
        assertEquals("010-00000000", self.publicValues().get("https://schema.org/telephone"));
        assertEquals("13800000009", self.privateValues().get("https://schema.org/telephone"));
        assertEquals("010-00000000", other.publicValues().get("https://schema.org/telephone"));
        assertFalse(other.privateValues().containsKey("https://schema.org/telephone"));
    }

    @Test
    void archiveDetailIncludesPublishedOntologyVersion() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        ArchiveView view = service.getVisible(iri, zhangsan);
        assertEquals(ontology.uiSchema("Person").version(), view.ontologyVersion());
    }

    @Test
    void writesRejectValuesThatDoNotMatchPublishedPropertyTypes() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        assertThrows(IllegalArgumentException.class, () ->
            service.putPublic(iri, Map.of("https://schema.org/birthDate", "not-a-date"), zhangsan));
        service.putPublic(iri, Map.of("https://schema.org/telephone", List.of("1", "2")), zhangsan);
        assertEquals(List.of("1", "2"), service.getVisible(iri, zhangsan).publicValues().get("https://schema.org/telephone"));
    }

    @Test
    void propertyValuesAreReturnedAsArraysAndAcceptMultipleNames() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of(
            "https://schema.org/name", List.of("赵六", "赵小六"),
            "https://schema.org/telephone", "010-00000000"), zhangsan);

        ArchiveView view = service.getVisible(iri, zhangsan);
        assertEquals(List.of("赵六", "赵小六"), view.publicValues().get("https://schema.org/name"));
        assertEquals("010-00000000", view.publicValues().get("https://schema.org/telephone"));

        String scalar = service.create("Person", Map.of("https://schema.org/name", "王五"), zhangsan);
        assertEquals("王五", service.getVisible(scalar, zhangsan).publicValues().get("https://schema.org/name"));
    }

    private static final String STAIN = "https://archive.local/ontology/archive#stainRecord";
    private static final String REPORT = "https://archive.local/ontology/archive#researchReport";

    @Test
    void organizationChartNodesAreStoredAsRecords() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Organization", Map.of("https://schema.org/name", "劳动党"), zhangsan);
        String chart = "https://archive.local/ontology/archive#orgChartNode";
        service.putPublic(iri, Map.of(chart, List.of(
            Map.of("name", "金正恩", "role", "总书记", "level", 1, "order", 1, "emphasis", true)
        )), zhangsan);
        ArchiveView view = service.getVisible(iri, zhangsan);
        assertEquals("金正恩", ((Map<?, ?>) view.publicValues().get(chart)).get("name"));
        assertThrows(IllegalArgumentException.class, () -> service.putPublic(
            iri, Map.of(chart, List.of(Map.of("role", "缺名称", "level", 1))), zhangsan));
    }

    @Test
    void recordsAreStoredPerLayer() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPublic(iri, Map.of(STAIN, List.of(Map.of("summary", "公开"))), zhangsan);
        service.putPrivate(iri, Map.of(STAIN, List.of(
            Map.of("summary", "私有一", "negative", true),
            Map.of("summary", "私有二", "occurredAt", "2026-01-02T03:04:05Z"))), zhangsan);

        ArchiveView own = service.getVisible(iri, zhangsan);
        assertEquals(Map.of("summary", "公开"), own.publicValues().get(STAIN));
        assertEquals(2, ((List<?>) own.privateValues().get(STAIN)).size());
        assertFalse(service.getVisible(iri, lisi).privateValues().containsKey(STAIN));
    }

    @Test
    void invalidRecordsAreRejected() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        List<Map<String, Object>> invalid = List.of(
            Map.of("source", "缺必填"),
            Map.of("summary", "  "),
            Map.of("summary", "x", "unknown", "y"),
            Map.of("summary", "x", "negative", "maybe"),
            Map.of("summary", "x", "occurredAt", "昨天"));
        for (Map<String, Object> record : invalid) {
            assertThrows(IllegalArgumentException.class,
                () -> service.putPublic(iri, Map.of(STAIN, List.of(record)), zhangsan), record.toString());
        }
        assertThrows(IllegalArgumentException.class,
            () -> service.putPublic(iri, Map.of(STAIN, "纯文本"), zhangsan));
        assertThrows(IllegalArgumentException.class, () -> service.putPublic(
            iri, Map.of(REPORT, Map.of("title", "x", "fileUrl", "https://example.com/a.pdf")), zhangsan));
        assertFalse(service.getVisible(iri, zhangsan).publicValues().containsKey(STAIN));
    }

    @Test
    void recordFileUrlWithSurroundingSpacesIsRejected() {
        ArchiveService service = hybrid.archives;
        String url = "/api/attachments/7b0c9a52-51a3-4a8e-9f0e-2f2f1b1c0001";
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        for (String padded : List.of(" " + url, url + " ", url + "\n")) {
            assertThrows(IllegalArgumentException.class, () -> service.putPublic(
                iri, Map.of(REPORT, Map.of("title", "报告", "fileUrl", padded)), zhangsan), "[" + padded + "]");
        }
        assertFalse(service.getVisible(iri, zhangsan).publicValues().containsKey(REPORT));
    }

    @Test
    void urlInsideRecordFollowsLayerVisibility() {
        ArchiveService service = hybrid.archives;
        String url = "/api/attachments/7b0c9a52-51a3-4a8e-9f0e-2f2f1b1c0001";
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        assertFalse(service.urlReferenced(url));
        service.putPrivate(iri, Map.of(REPORT, List.of(
            Map.of("title", "报告", "fileUrl", url), Map.of("title", "另一份"))), zhangsan);
        assertTrue(service.urlReferenced(url));
        assertTrue(service.urlVisibleTo(url, zhangsan));
        assertFalse(service.urlVisibleTo(url, lisi));
    }

    @Test
    void recordContentIsNotSearchable() {
        String iri = hybrid.archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        hybrid.archives.putPublic(iri, Map.of(STAIN, Map.of("summary", "公开劣迹内容")), zhangsan);
        hybrid.archives.putPrivate(iri, Map.of(STAIN, Map.of("summary", "私有劣迹内容")), zhangsan);

        assertEquals(1, hybrid.search.search("Person", "赵六", null, 1, 20, zhangsan).total());
        assertEquals(0, hybrid.search.search("Person", "劣迹内容", null, 1, 20, zhangsan).total());
        assertEquals(0, hybrid.search.search("Person", "summary", null, 1, 20, admin).total());
        assertEquals(0, hybrid.search.search(
            "Person", null, null, null, Map.of(STAIN, "劣迹内容"), 1, 20, zhangsan).total());
    }
}

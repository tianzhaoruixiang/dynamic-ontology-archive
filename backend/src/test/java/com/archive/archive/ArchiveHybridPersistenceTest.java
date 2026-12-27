package com.archive.archive;

import com.archive.export.ExportService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridServices;
import com.archive.store.HybridStore;
import com.archive.store.HybridStoreFixture;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchiveHybridPersistenceTest {
    private final CurrentUser zhangsan = new CurrentUser(
        2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));

    @Test
    void factsAndAlignmentSurviveReload() {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService first = ArchiveService.open(ontology, store);
        String iri = first.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/email", "zhao@example.com"), zhangsan);
        first.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveService second = ArchiveService.open(OntologyService.open(store), store);
        ArchiveView view = second.getVisible(iri, zhangsan);
        assertEquals("赵六", view.publicValues().get("https://schema.org/name"));
        assertEquals("13800000009", view.privateValues().get("https://schema.org/telephone"));
        assertEquals(List.of(iri), second.findByAlignment("Person", "https://schema.org/email", "zhao@example.com"));
        store.close();
    }

    @Test
    void recordFactsSurviveReload() {
        HybridStore store = HybridStoreFixture.openTempStore();
        ArchiveService service = ArchiveService.open(OntologyService.open(store), store);
        String interest = "https://archive.local/ontology/archive#interestRecord";
        String stain = "https://archive.local/ontology/archive#stainRecord";
        // 前端提交 toISOString() 的时间（带毫秒和 Z）和 JSON 布尔。
        Map<String, Object> stainRecord = Map.of(
            "summary", "逾期", "negative", true, "occurredAt", "2026-01-02T03:04:05.678Z");
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPublic(iri, Map.of(interest, Map.of("name", "围棋"), stain, List.of(stainRecord)), zhangsan);

        service.reloadFromStore();
        ArchiveView view = service.getVisible(iri, zhangsan);
        assertEquals(Map.of("name", "围棋"), view.publicValues().get(interest));
        assertEquals(stainRecord, view.publicValues().get(stain));
        store.close();
    }

    @Test
    void identicalRecordsAreBothKeptAfterReload() {
        HybridStore store = HybridStoreFixture.openTempStore();
        ArchiveService service = ArchiveService.open(OntologyService.open(store), store);
        String interest = "https://archive.local/ontology/archive#interestRecord";
        Map<String, Object> record = Map.of("name", "围棋");
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPublic(iri, Map.of(interest, List.of(record, record)), zhangsan);

        service.reloadFromStore();
        assertEquals(List.of(record, record), service.getVisible(iri, zhangsan).publicValues().get(interest));
        store.close();
    }

    @Test
    void recordsExportAsReadableText() throws Exception {
        try (HybridServices services = HybridServices.open()) {
            String education = "https://archive.local/ontology/archive#educationExperience";
            Map<String, Object> first = new LinkedHashMap<>();
            first.put("school", "甲大学");
            first.put("degree", "");
            first.put("major", "数学");
            String iri = services.archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
            services.archives.putPublic(iri, Map.of(education, List.of(first, Map.of("school", "乙大学"))), zhangsan);
            ExportService exports = ExportService.inMemory(
                services.search, services.archives, services.tags, services.ontology);
            try {
                String jobId = exports.submit(Map.of("type", "Person"), zhangsan).jobId();
                for (int i = 0; i < 100 && !"completed".equals(exports.get(jobId, zhangsan).status()); i++) {
                    Thread.sleep(50);
                }
                String csv = new String(exports.file(jobId, zhangsan), StandardCharsets.UTF_8);
                assertTrue(csv.contains("甲大学 / 数学、乙大学"), csv);
            } finally {
                exports.shutdown();
            }
        }
    }

    @Test
    void postgresFailureRollsBackTdb2Facts() {
        HybridStore store = HybridStoreFixture.openTempStore();
        ArchiveService service = ArchiveService.open(OntologyService.open(store), store);
        store.jdbc().execute("ALTER TABLE archive_subject RENAME TO archive_subject_broken");
        assertThrows(RuntimeException.class, () ->
            service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan));
        store.jdbc().execute("ALTER TABLE archive_subject_broken RENAME TO archive_subject");
        assertEquals(0, store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class));
        store.close();
    }
}

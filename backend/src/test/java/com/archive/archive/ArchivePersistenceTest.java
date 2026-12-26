package com.archive.archive;

import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ArchivePersistenceTest {
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void archivesFactsAndAuditSurviveReload() throws Exception {
        Path dir = Files.createTempDirectory("archive-store");
        OntologyService ontology = OntologyService.persistent(dir);
        ArchiveService first = ArchiveService.persistent(ontology, dir);
        String iri = first.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        first.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        first.getVisible(iri, admin);

        ArchiveService second = ArchiveService.persistent(OntologyService.persistent(dir), dir);
        ArchiveView owner = second.getVisible(iri, zhangsan);
        assertEquals("赵六", owner.publicValues().get("https://schema.org/name"));
        assertEquals("13800000009", owner.privateValues().get("https://schema.org/telephone"));
        assertEquals(1, second.auditRecords().size());
        ArchiveAuditRecord audit = second.auditRecords().get(0);
        assertEquals(1L, audit.operatorUserId());
        assertEquals(2L, audit.targetUserId());
        assertEquals(iri, audit.subjectIri());
    }

    @Test
    void inMemoryFactoryDoesNotWriteDataDirectory() throws Exception {
        Path dir = Files.createTempDirectory("archive-memory");
        ArchiveService service = ArchiveService.inMemory();
        service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        assertFalse(Files.exists(dir.resolve("archives.json")));
    }

    @Test
    void readOnlyGetVisibleDoesNotRewriteArchiveStore() throws Exception {
        Path dir = Files.createTempDirectory("archive-readonly");
        OntologyService ontology = OntologyService.persistent(dir);
        ArchiveService service = ArchiveService.persistent(ontology, dir);
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        Path store = dir.resolve("archives.json");
        FileTime marker = FileTime.fromMillis(1_700_000_000_000L);
        Files.setLastModifiedTime(store, marker);

        service.getVisible(iri, zhangsan);

        assertEquals(marker.toMillis(), Files.getLastModifiedTime(store).toMillis());
    }

    @Test
    void publishDoesNotAdvanceMemoryWhenOntologyPersistFails() throws Exception {
        Path dir = Files.createTempDirectory("archive-onto-fail");
        OntologyService service = OntologyService.persistent(dir);
        service.publish();
        String versionBefore = service.uiSchema("Person").version();
        Path current = dir.resolve("ontology").resolve("current.txt");
        Files.delete(current);
        Files.createDirectory(current);

        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        assertThrows(RuntimeException.class, service::publish);
        assertEquals(versionBefore, service.uiSchema("Person").version());
        assertTrue(service.uiSchema("Person").properties().stream().noneMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void restartDoesNotLoadPublishWhenVersionReplaceFailsAfterTtlSwap() throws Exception {
        Path dir = Files.createTempDirectory("archive-onto-version-fail");
        OntologyService first = OntologyService.persistent(dir);
        first.publish();
        Path ontologyDir = dir.resolve("ontology");
        Path pointer = Files.exists(ontologyDir.resolve("current.txt"))
            ? ontologyDir.resolve("current.txt")
            : ontologyDir.resolve("version.txt");
        String versionBefore = first.uiSchema("Person").version();
        if (Files.exists(pointer)) {
            Files.delete(pointer);
        }
        Files.createDirectory(pointer);

        first.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        assertThrows(RuntimeException.class, first::publish);

        Files.delete(pointer);
        Files.writeString(pointer, versionBefore);
        OntologyService reloaded = OntologyService.persistent(dir);
        assertTrue(reloaded.uiSchema("Person").properties().stream().noneMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void persistFailureDoesNotKeepUncommittedArchiveWrites() throws Exception {
        Path dir = Files.createTempDirectory("archive-persist-fail");
        OntologyService ontology = OntologyService.persistent(dir);
        ArchiveService service = ArchiveService.persistent(ontology, dir);
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        Path store = dir.resolve("archives.json");
        Files.delete(store);
        Files.createDirectory(store);

        assertThrows(RuntimeException.class, () ->
            service.create("Person", Map.of("https://schema.org/name", "李四"), zhangsan));
        assertThrows(RuntimeException.class, () ->
            service.putPublic(iri, Map.of("https://schema.org/name", "赵六改"), zhangsan));
        assertThrows(RuntimeException.class, () ->
            service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan));

        assertEquals(1, service.listVisible("Person", zhangsan).size());
        ArchiveView view = service.getVisible(iri, zhangsan);
        assertEquals("赵六", view.publicValues().get("https://schema.org/name"));
        assertFalse(view.privateValues().containsKey("https://schema.org/telephone"));
    }

    @Test
    void failedAuditPersistKeepsPreviouslyCommittedAudits() throws Exception {
        Path dir = Files.createTempDirectory("archive-audit-fail");
        OntologyService ontology = OntologyService.persistent(dir);
        ArchiveService service = ArchiveService.persistent(ontology, dir);
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        service.getVisible(iri, admin);
        assertEquals(1, service.auditRecords().size());
        ArchiveAuditRecord committed = service.auditRecords().get(0);

        Path store = dir.resolve("archives.json");
        Files.delete(store);
        Files.createDirectory(store);

        assertThrows(RuntimeException.class, () -> service.getVisible(iri, admin));
        assertEquals(1, service.auditRecords().size());
        assertEquals(committed.subjectIri(), service.auditRecords().get(0).subjectIri());
        assertEquals(committed.operatorUserId(), service.auditRecords().get(0).operatorUserId());
        assertEquals(committed.time(), service.auditRecords().get(0).time());
    }
}

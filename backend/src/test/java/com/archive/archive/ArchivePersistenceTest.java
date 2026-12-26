package com.archive.archive;

import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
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
}

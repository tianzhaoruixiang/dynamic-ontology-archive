package com.archive.archive;

import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ArchivePersistenceTest {
    private HybridServices hybrid;
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @BeforeEach
    void openHybridStore() {
        hybrid = HybridServices.open();
    }

    @AfterEach
    void closeHybridStore() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    @Test
    void archivesAndFactsSurviveReload() {
        ArchiveService first = hybrid.archives;
        String iri = first.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        first.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        first.getVisible(iri, admin);

        ArchiveService second = ArchiveService.open(OntologyService.open(hybrid.store), hybrid.store);
        ArchiveView owner = second.getVisible(iri, zhangsan);
        assertEquals("赵六", owner.publicValues().get("https://schema.org/name"));
        assertEquals("13800000009", owner.privateValues().get("https://schema.org/telephone"));
        assertTrue(second.auditRecords().isEmpty());
    }

    @Test
    void persistFailureDoesNotKeepUncommittedArchiveWrites() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        hybrid.store.jdbc().execute("ALTER TABLE archive_subject RENAME TO archive_subject_broken");
        try {
            assertThrows(RuntimeException.class, () ->
                service.create("Person", Map.of("https://schema.org/name", "李四"), zhangsan));
            assertThrows(RuntimeException.class, () ->
                service.putPublic(iri, Map.of("https://schema.org/name", "赵六改"), zhangsan));
            assertThrows(RuntimeException.class, () ->
                service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan));
        } finally {
            hybrid.store.jdbc().execute("ALTER TABLE archive_subject_broken RENAME TO archive_subject");
        }

        ArchiveService reloaded = ArchiveService.open(OntologyService.open(hybrid.store), hybrid.store);
        assertEquals(1, reloaded.listVisible("Person", zhangsan).size());
        ArchiveView view = reloaded.getVisible(iri, zhangsan);
        assertEquals("赵六", view.publicValues().get("https://schema.org/name"));
        assertFalse(view.privateValues().containsKey("https://schema.org/telephone"));
    }

    @Test
    void adminDetailReadDoesNotDependOnAuditTable() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        hybrid.store.jdbc().execute("ALTER TABLE archive_audit RENAME TO archive_audit_broken");
        try {
            ArchiveView view = service.getVisible(iri, admin);
            assertEquals("13800000009", view.adminPrivateByUser().get("2").get("https://schema.org/telephone"));
        } finally {
            hybrid.store.jdbc().execute("ALTER TABLE archive_audit_broken RENAME TO archive_audit");
        }
    }
}

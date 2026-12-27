package com.archive.archive;

import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.archive.store.HybridStoreFixture;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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

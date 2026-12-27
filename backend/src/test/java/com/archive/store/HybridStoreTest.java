package com.archive.store;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridStoreTest {
    @Test
    void opensPostgresAndTdb2AndClearsSubjects() {
        HybridStore store = HybridStoreFixture.openTempStore();
        store.jdbc().update(
            "INSERT INTO archive_subject(iri, subject_type, display_name, created_by) VALUES (?,?,?,?)",
            "https://archive.local/id/person/1", "Person", "赵六", 2L);
        assertEquals(1, store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class));
        store.clearBusinessData();
        assertEquals(0, store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class));
        assertTrue(store.dataset().getUnionModel() != null);
        store.close();
    }
}

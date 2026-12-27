package com.archive.store;

import com.archive.archive.ArchiveFact;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridStoreTest {
    @Test
    void opensPostgresAndFusekiAndClearsSubjects() {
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

    @Test
    void factsAreReadBackInWrittenOrder() {
        HybridStore store = HybridStoreFixture.openTempStore();
        String iri = "https://archive.local/id/person/order";
        List<ArchiveFact> facts = IntStream.range(0, 12)
            .mapToObj(index -> new ArchiveFact("https://schema.org/award", "奖项" + index, "public", null))
            .toList();
        Tdb2FactStore factStore = new Tdb2FactStore(store.dataset());
        factStore.replaceFacts(iri, facts);
        assertEquals(facts, factStore.readFacts(iri));
        assertEquals(facts, factStore.readAllFacts().get(iri));
        store.close();
    }

    @Test
    void unreachableFusekiFailsStartup() {
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
            HybridStore.open(HybridStoreFixture.dataSource(), "http://127.0.0.1:1/archive"));
        assertTrue(ex.getMessage().contains("Fuseki"));
    }

    @Test
    void unreachablePostgresFailsStartup() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL("jdbc:postgresql://127.0.0.1:1/archive");
        dataSource.setUser("archive");
        dataSource.setPassword("archive");
        dataSource.setConnectTimeout(1);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
            HybridStore.open(dataSource, HybridStoreFixture.fusekiUrl()));
        assertTrue(ex.getMessage().contains("PostgreSQL"));
    }
}

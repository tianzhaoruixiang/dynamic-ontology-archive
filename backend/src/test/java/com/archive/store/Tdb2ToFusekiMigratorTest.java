package com.archive.store;

import org.apache.jena.query.Dataset;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.tdb2.TDB2Factory;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Tdb2ToFusekiMigratorTest {
    @Test
    void copiesLegacyEmbeddedTdb2IntoFusekiWhenRemoteStoreIsEmpty() throws Exception {
        Path legacy = Files.createTempDirectory("legacy-tdb2");
        String graph = "https://archive.local/graph/legacy-tdb2";
        Dataset embedded = TDB2Factory.connectDataset(legacy.toString());
        embedded.executeWrite(() -> {
            Model model = embedded.getNamedModel(graph);
            model.add(
                model.createResource("https://archive.local/id/person/legacy"),
                model.createProperty("https://schema.org/name"),
                "旧库人物");
        });
        embedded.close();

        HybridStore store = HybridStoreFixture.openTempStore();
        Tdb2ToFusekiMigrator.migrateIfNeeded(store, legacy);
        store.dataset().executeRead(() -> {
            assertTrue(store.dataset().containsNamedModel(graph));
            assertEquals("旧库人物", store.dataset().getNamedModel(graph)
                .getProperty(
                    store.dataset().getNamedModel(graph).getResource("https://archive.local/id/person/legacy"),
                    store.dataset().getNamedModel(graph).createProperty("https://schema.org/name"))
                .getString());
        });
        Tdb2ToFusekiMigrator.migrateIfNeeded(store, legacy);
        store.close();
    }
}

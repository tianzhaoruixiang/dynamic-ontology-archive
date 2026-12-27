package com.archive.store;

import com.archive.ontology.OntologyService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class Tdb2OntologyStoreTest {
    @Test
    void publishedLocalPropertySurvivesTdb2Reload() {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService first = OntologyService.open(store);
        first.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        first.publish();
        OntologyService second = OntologyService.open(store);
        assertTrue(second.uiSchema("Person").properties().stream().anyMatch(p -> p.iri().endsWith("riskLevel")));
        store.close();
    }
}

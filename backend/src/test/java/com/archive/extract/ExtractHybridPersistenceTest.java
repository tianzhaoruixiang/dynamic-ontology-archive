package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.archive.store.HybridStoreFixture;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExtractHybridPersistenceTest {
    @Test
    void extractBatchSurvivesReloadAndAlignsByEmailIndex() {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        CurrentUser zhangsan = new CurrentUser(
            2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:import", "archive:write"));
        String existing = archives.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/email", "zhao@example.com"), zhangsan);
        ExtractExpert expert = request -> """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.99,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """;
        ExtractService first = ExtractService.open(ontology, archives, expert, store);
        String batchId = first.submitStructured(List.of(Map.of("text", "赵六 zhao@example.com")), "private", zhangsan);
        first.await(batchId);
        assertEquals("completed", first.progress(batchId).status());
        assertEquals(1, archives.subjectIris().size());
        assertEquals(existing, archives.subjectIris().get(0));

        ExtractService second = ExtractService.open(ontology, archives, expert, store);
        assertEquals("completed", second.progress(batchId).status());
        first.shutdown();
        second.shutdown();
        store.close();
    }
}

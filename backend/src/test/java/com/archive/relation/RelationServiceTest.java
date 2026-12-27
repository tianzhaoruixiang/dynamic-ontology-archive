package com.archive.relation;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridServices;
import com.archive.store.Tdb2FactStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelationServiceTest {
    private HybridServices hybrid;
    private RelationService relations;
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());

    @BeforeEach
    void open() {
        hybrid = HybridServices.open();
        relations = RelationService.open(hybrid.store, hybrid.archives, hybrid.ontology);
    }

    @AfterEach
    void close() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    @Test
    void writeCreatesReverseEdgeOnBothPersons() {
        ArchiveService archives = hybrid.archives;
        String from = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String to = archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/r1", from, to, "colleague", "public", null, 0.96, "batch-1", false));

        List<PersonRelation> fromEdges = relations.listByPerson(from);
        List<PersonRelation> toEdges = relations.listByPerson(to);
        assertEquals(1, fromEdges.size());
        PersonRelation forward = fromEdges.get(0);
        assertEquals("https://archive.local/id/relation/r1", forward.iri());
        assertEquals(from, forward.fromIri());
        assertEquals(to, forward.toIri());
        assertEquals("colleague", forward.type());
        assertEquals("public", forward.layer());
        assertNull(forward.ownerUserId());
        assertEquals(0.96, forward.confidence());
        assertEquals("batch-1", forward.sourceBatchId());
        assertFalse(forward.reverse());

        assertEquals(1, toEdges.size());
        PersonRelation reverse = toEdges.get(0);
        assertEquals("https://archive.local/id/relation/r1#reverse", reverse.iri());
        assertEquals(to, reverse.fromIri());
        assertEquals(from, reverse.toIri());
        assertEquals("colleague", reverse.type());
        assertEquals("public", reverse.layer());
        assertNull(reverse.ownerUserId());
        assertEquals(0.96, reverse.confidence());
        assertEquals("batch-1", reverse.sourceBatchId());
        assertTrue(reverse.reverse());
    }

    @Test
    void rewritingPersonFactsDoesNotDropRelations() {
        ArchiveService archives = hybrid.archives;
        String from = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String to = archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/r2", from, to, "family", "public", null, 0.99, "batch-2", false));
        archives.putPublic(from, Map.of("https://schema.org/jobTitle", "分析员"), zhangsan);
        assertEquals(1, relations.listByPerson(from).size());
        archives.putPublic(to, Map.of("https://schema.org/jobTitle", "研究员"), zhangsan);
        List<PersonRelation> reverseEdges = relations.listByPerson(to);
        assertEquals(1, reverseEdges.size());
        assertEquals(from, reverseEdges.get(0).toIri());
        assertTrue(reverseEdges.get(0).reverse());
    }

    @Test
    void writeRejectsUnknownOrNullRelationType() {
        ArchiveService archives = hybrid.archives;
        String from = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String to = archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        assertThrows(IllegalArgumentException.class, () -> relations.write(new PersonRelation(
            "https://archive.local/id/relation/r3", from, to, "friend", "public", null, 0.9, "batch-3", false)));
        assertThrows(IllegalArgumentException.class, () -> relations.write(new PersonRelation(
            "https://archive.local/id/relation/r4", from, to, null, "public", null, 0.9, "batch-4", false)));
        assertEquals(0, relations.listByPerson(from).size());
    }

    @Test
    void writeRejectsMissingPersonEndpoints() {
        ArchiveService archives = hybrid.archives;
        String from = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        assertThrows(IllegalArgumentException.class, () -> relations.write(new PersonRelation(
            "https://archive.local/id/relation/r5", from, "https://archive.local/id/person/missing",
            "colleague", "public", null, 0.9, "batch-5", false)));
        assertEquals(0, relations.listByPerson(from).size());
    }

    @Test
    void rewritingSameRelationIriMovesEdgesToNewEndpoints() {
        ArchiveService archives = hybrid.archives;
        String first = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String second = archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        String third = archives.create("Person", Map.of("https://schema.org/name", "丙"), zhangsan);
        String iri = "https://archive.local/id/relation/r6";
        relations.write(new PersonRelation(iri, first, second, "colleague", "public", null, 0.91, "batch-6", false));
        relations.write(new PersonRelation(iri, first, third, "classmate", "public", null, 0.92, "batch-6b", false));

        List<PersonRelation> firstEdges = relations.listByPerson(first);
        assertEquals(1, firstEdges.size());
        assertEquals(third, firstEdges.get(0).toIri());
        assertEquals("classmate", firstEdges.get(0).type());
        assertEquals(0, relations.listByPerson(second).size());
        List<PersonRelation> thirdEdges = relations.listByPerson(third);
        assertEquals(1, thirdEdges.size());
        assertEquals(first, thirdEdges.get(0).toIri());
        assertTrue(thirdEdges.get(0).reverse());
    }

    @Test
    void writeRejectsOrganizationEndpoints() {
        ArchiveService archives = hybrid.archives;
        String person = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String org = archives.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);
        assertThrows(IllegalArgumentException.class, () -> relations.write(new PersonRelation(
            "https://archive.local/id/relation/r7", person, org, "colleague", "public", null, 0.9, "batch-7", false)));
        assertThrows(IllegalArgumentException.class, () -> relations.write(new PersonRelation(
            "https://archive.local/id/relation/r8", org, person, "colleague", "public", null, 0.9, "batch-8", false)));
        assertEquals(0, relations.listByPerson(person).size());
        assertEquals(0, relations.listByPerson(org).size());
    }

    @Test
    void listByPersonNullDoesNotThrow() {
        assertEquals(List.of(), relations.listByPerson(null));
    }

    @Test
    void replaceAllFactsKeepsPersonRelationNodes() {
        ArchiveService archives = hybrid.archives;
        String from = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String to = archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/r-keep", from, to, "colleague", "public", null, 0.99, "batch-keep", false));
        Tdb2FactStore factStore = new Tdb2FactStore(hybrid.store.dataset());
        factStore.replaceAllFacts(factStore.readAllFacts());
        assertEquals(1, relations.listByPerson(from).size());
        assertEquals(to, relations.listByPerson(from).get(0).toIri());
        List<PersonRelation> reverseEdges = relations.listByPerson(to);
        assertEquals(1, reverseEdges.size());
        assertEquals(from, reverseEdges.get(0).toIri());
        assertTrue(reverseEdges.get(0).reverse());
    }
}

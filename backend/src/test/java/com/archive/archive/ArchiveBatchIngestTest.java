package com.archive.archive;

import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ArchiveBatchIngestTest {
    private static final String NAME = "https://schema.org/name";
    private static final String WORKS_FOR = "https://schema.org/worksFor";
    private static final CurrentUser USER = new CurrentUser(2, "u", "u", 1, List.of(), Set.of("archive:write"));

    @Test
    void batchWritesOnceAndIsolatesInvalidRows() {
        ArchiveService archives = ArchiveService.inMemory();
        AtomicInteger changes = new AtomicInteger();
        archives.setChangeListener(changes::incrementAndGet);
        String org = ArchiveService.newSubjectIri("Organization");
        String person = ArchiveService.newSubjectIri("Person");
        String broken = ArchiveService.newSubjectIri("Person");
        List<String> errors = archives.ingestBatch(List.of(
            new ArchiveService.IngestWrite(org, "Organization", true, Map.of(NAME, "示例公司")),
            new ArchiveService.IngestWrite(broken, "Person", true, Map.of(NAME, "坏", "https://schema.org/birthDate", "x")),
            new ArchiveService.IngestWrite(person, "Person", true, Map.of(NAME, "甲", WORKS_FOR, org)),
            new ArchiveService.IngestWrite(person, "Person", false, Map.of("https://schema.org/email", "a@example.com"))
        ), "public", USER);
        assertNull(errors.get(0));
        assertNotNull(errors.get(1));
        assertNull(errors.get(2));
        assertEquals(1, changes.get());
        assertEquals(2, archives.subjectCount());
        assertEquals("a@example.com", archives.publicValues(person).get("https://schema.org/email"));
        assertEquals(person, archives.publicValues(org).get("https://schema.org/employee"));
    }

    @Test
    void alignmentSnapshotOnlyContainsVisibleFacts() {
        ArchiveService archives = ArchiveService.inMemory();
        CurrentUser other = new CurrentUser(3, "o", "o", 1, List.of(), Set.of("archive:write"));
        String mine = archives.ingestNew("Person", Map.of(NAME, "甲"), "private", USER);
        archives.ingestNew("Person", Map.of(NAME, "乙"), "private", other);
        Map<String, Map<String, List<Object>>> snapshot = archives.alignmentSnapshot("Person", Set.of(NAME), USER);
        assertEquals(Set.of(mine), snapshot.keySet());
        assertEquals(List.of("甲"), snapshot.get(mine).get(NAME));
    }
}

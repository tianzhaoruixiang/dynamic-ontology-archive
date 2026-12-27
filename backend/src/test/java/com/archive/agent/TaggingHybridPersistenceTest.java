package com.archive.agent;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.archive.store.HybridStoreFixture;
import com.archive.tag.TagService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class TaggingHybridPersistenceTest {
    @Test
    void taggingRunSurvivesReload() {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService tags = TagService.open(archives, store);
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.createAt(
            "https://archive.local/id/person/1",
            "Person",
            Map.of("https://schema.org/name", "张三"),
            admin);
        TagExpert expert = request -> """
            {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"张三"}]}
            """;
        TaggingJob first = TaggingJob.open(archives, tags, expert, admin, 0.90, 2, 10_000, store);
        first.markChanged("https://archive.local/id/person/1");
        TaggingRun run = first.runOnce();
        assertEquals(1, run.processed());

        TaggingJob second = TaggingJob.open(archives, tags, expert, admin, 0.90, 2, 10_000, store);
        second.seedNeverTaggedSubjects();
        assertFalse(second.changedSubjects().contains("https://archive.local/id/person/1"));
        assertEquals(0, second.runOnce().processed());
        store.close();
    }
}

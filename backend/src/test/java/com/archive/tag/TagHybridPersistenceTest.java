package com.archive.tag;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.archive.store.HybridStoreFixture;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TagHybridPersistenceTest {
    @Test
    void tagGrantAndAssignmentSurviveReload() {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService first = TagService.open(archives, store);
        CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
        CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read"));
        String iri = archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        Tag tag = first.create("重点", zhangsan);
        first.grant(tag.id(), "user", "3", zhangsan);
        first.tagArchive(iri, tag.id(), "public", zhangsan);

        TagService second = TagService.open(ArchiveService.open(OntologyService.open(store), store), store);
        assertTrue(second.visibleTags(iri, lisi).stream().anyMatch(t -> t.id().equals(tag.id())));
        store.close();
    }
}

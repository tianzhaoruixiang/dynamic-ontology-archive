package com.archive.search;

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

class SearchHybridPersistenceTest {
    @Test
    void searchMatchesDisplayNameWithoutSearchJson() {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService tags = TagService.open(archives, store);
        SearchService search = SearchService.open(archives, tags, ontology, store);
        CurrentUser zhangsan = new CurrentUser(
            2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
        archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        search.refreshAll();
        SearchPage page = search.search("Person", "赵六", null, 1, 20, zhangsan);
        assertEquals(1, page.total());
        store.close();
    }
}

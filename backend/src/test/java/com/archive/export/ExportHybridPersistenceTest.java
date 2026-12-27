package com.archive.export;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.search.SearchService;
import com.archive.store.HybridStore;
import com.archive.store.HybridStoreFixture;
import com.archive.tag.TagService;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExportHybridPersistenceTest {
    @Test
    void exportJobSurvivesReload() throws Exception {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService tags = TagService.open(archives, store);
        SearchService search = SearchService.open(archives, tags, ontology, store);
        CurrentUser zhangsan = new CurrentUser(
            2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
        archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        search.refreshAll();
        var dataDir = Files.createTempDirectory("archive-export");
        ExportService first = ExportService.open(search, archives, tags, ontology, store, dataDir);
        ExportJobView submitted = first.submit(Map.of("type", "Person"), zhangsan);
        ExportJobView completed = waitUntilDone(first, submitted.jobId(), zhangsan);
        assertEquals("completed", completed.status());

        ExportService second = ExportService.open(search, archives, tags, ontology, store, dataDir);
        assertEquals("completed", second.get(submitted.jobId(), zhangsan).status());
        assertTrue(second.file(submitted.jobId(), zhangsan).length > 0);
        first.shutdown();
        second.shutdown();
        store.close();
    }

    @Test
    void personExportUsesTheSameFacetFiltersAsSearch() throws Exception {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService tags = TagService.open(archives, store);
        SearchService search = SearchService.open(archives, tags, ontology, store);
        CurrentUser zhangsan = new CurrentUser(
            2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
        archives.create("Person", Map.of(
            "https://schema.org/name", "导出男",
            "https://schema.org/gender", "男"
        ), zhangsan);
        archives.create("Person", Map.of(
            "https://schema.org/name", "导出女",
            "https://schema.org/gender", "女"
        ), zhangsan);
        search.refreshAll();
        var dataDir = Files.createTempDirectory("archive-export-facet");
        ExportService service = ExportService.open(search, archives, tags, ontology, store, dataDir);
        Map<String, Object> facetFilters = Map.of("https://schema.org/gender", List.of("男"));
        ExportJobView submitted = service.submit(Map.of(
            "type", "Person",
            "q", "导出",
            "facetFilters", facetFilters
        ), zhangsan);
        ExportJobView completed = waitUntilDone(service, submitted.jobId(), zhangsan);
        assertEquals("completed", completed.status());
        int searchTotal = search.search(
            "Person", "导出", null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("男")),
            1, 20, zhangsan).total();
        assertEquals(searchTotal, completed.total());
        service.shutdown();
        store.close();
    }

    private static ExportJobView waitUntilDone(ExportService service, String jobId, CurrentUser user)
            throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            ExportJobView view = service.get(jobId, user);
            if ("completed".equals(view.status()) || "failed".equals(view.status())) {
                return view;
            }
            Thread.sleep(50);
        }
        return service.get(jobId, user);
    }
}

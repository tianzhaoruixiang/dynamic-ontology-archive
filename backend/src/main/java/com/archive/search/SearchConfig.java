package com.archive.search;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.store.HybridStore;
import com.archive.tag.TagService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SearchConfig {
    @Bean
    public SearchService searchService(
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            HybridStore hybridStore) {
        SearchService searchService = SearchService.open(archiveService, tagService, ontologyService, hybridStore);
        archiveService.setChangeListener(searchService::refreshAll);
        tagService.setChangeListener(searchService::refreshAll);
        searchService.refreshAll();
        return searchService;
    }
}

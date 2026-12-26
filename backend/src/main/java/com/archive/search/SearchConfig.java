package com.archive.search;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.tag.TagService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

@Configuration
public class SearchConfig {
    @Bean
    public SearchService searchService(
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            @Value("${archive.storage:memory}") String storage,
            @Value("${archive.data-dir:./data}") String dataDir) {
        SearchService searchService = "file".equalsIgnoreCase(storage)
            ? SearchService.persistent(archiveService, tagService, ontologyService, Path.of(dataDir))
            : SearchService.inMemory(archiveService, tagService, ontologyService);
        archiveService.setChangeListener(searchService::refreshAll);
        tagService.setChangeListener(searchService::refreshAll);
        searchService.refreshAll();
        return searchService;
    }
}

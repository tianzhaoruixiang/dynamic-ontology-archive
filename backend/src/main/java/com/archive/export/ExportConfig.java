package com.archive.export;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.search.SearchService;
import com.archive.tag.TagService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

@Configuration
public class ExportConfig {
    @Bean(destroyMethod = "shutdown")
    public ExportService exportService(
            SearchService searchService,
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            @Value("${archive.storage:memory}") String storage,
            @Value("${archive.data-dir:./data}") String dataDir) {
        if ("file".equalsIgnoreCase(storage)) {
            return ExportService.persistent(
                searchService, archiveService, tagService, ontologyService, Path.of(dataDir));
        }
        return ExportService.inMemory(searchService, archiveService, tagService, ontologyService);
    }
}

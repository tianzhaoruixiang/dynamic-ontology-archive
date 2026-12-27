package com.archive.export;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.search.SearchService;
import com.archive.store.HybridStore;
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
            HybridStore hybridStore,
            @Value("${archive.data-dir:./data}") String dataDir) {
        return ExportService.open(
            searchService, archiveService, tagService, ontologyService, hybridStore, Path.of(dataDir));
    }
}

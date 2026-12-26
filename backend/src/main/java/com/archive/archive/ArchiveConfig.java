package com.archive.archive;

import com.archive.ontology.OntologyService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

@Configuration
public class ArchiveConfig {
    @Bean
    public ArchiveService archiveService(
            OntologyService ontologyService,
            @Value("${archive.storage:memory}") String storage,
            @Value("${archive.data-dir:./data}") String dataDir) {
        if ("file".equalsIgnoreCase(storage)) {
            return ArchiveService.persistent(ontologyService, Path.of(dataDir));
        }
        return new ArchiveService(ontologyService);
    }
}

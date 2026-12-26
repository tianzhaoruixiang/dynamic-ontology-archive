package com.archive.archive;

import com.archive.ontology.OntologyService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ArchiveConfig {
    @Bean
    public ArchiveService archiveService(OntologyService ontologyService) {
        return new ArchiveService(ontologyService);
    }
}

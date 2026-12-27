package com.archive.archive;

import com.archive.ontology.OntologyService;
import com.archive.store.HybridStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ArchiveConfig {
    @Bean
    public ArchiveService archiveService(OntologyService ontologyService, HybridStore hybridStore) {
        return ArchiveService.open(ontologyService, hybridStore);
    }
}

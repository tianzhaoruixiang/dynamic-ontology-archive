package com.archive.analysis;

import com.archive.archive.ArchiveService;
import com.archive.communication.CommunicationService;
import com.archive.ontology.OntologyService;
import com.archive.relation.RelationService;
import com.archive.store.HybridStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AnalysisConfig {
    @Bean
    public CommunicationService communicationService(
            HybridStore hybridStore,
            ArchiveService archiveService,
            OntologyService ontologyService) {
        return CommunicationService.open(hybridStore, archiveService, ontologyService);
    }

    @Bean
    public PersonAnalysisService personAnalysisService(
            ArchiveService archiveService,
            RelationService relationService,
            CommunicationService communicationService,
            OntologyService ontologyService) {
        return new PersonAnalysisService(
            archiveService, relationService, communicationService, ontologyService);
    }
}

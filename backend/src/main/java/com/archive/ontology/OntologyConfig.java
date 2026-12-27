package com.archive.ontology;

import com.archive.store.HybridStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OntologyConfig {
    @Bean
    public OntologyService ontologyService(HybridStore hybridStore) {
        return OntologyService.open(hybridStore);
    }
}

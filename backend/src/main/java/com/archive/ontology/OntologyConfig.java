package com.archive.ontology;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OntologyConfig {
    @Bean
    public OntologyService ontologyService() {
        return OntologyService.loadDefault();
    }
}

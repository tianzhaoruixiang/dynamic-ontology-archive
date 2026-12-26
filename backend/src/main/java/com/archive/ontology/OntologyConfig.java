package com.archive.ontology;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

@Configuration
public class OntologyConfig {
    @Bean
    public OntologyService ontologyService(
            @Value("${archive.storage:memory}") String storage,
            @Value("${archive.data-dir:./data}") String dataDir) {
        if ("file".equalsIgnoreCase(storage)) {
            return OntologyService.persistent(Path.of(dataDir));
        }
        return OntologyService.loadDefault();
    }
}

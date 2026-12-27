package com.archive.tag;

import com.archive.archive.ArchiveService;
import com.archive.store.HybridStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TagConfig {
    @Bean
    public TagService tagService(ArchiveService archiveService, HybridStore hybridStore) {
        return TagService.open(archiveService, hybridStore);
    }
}

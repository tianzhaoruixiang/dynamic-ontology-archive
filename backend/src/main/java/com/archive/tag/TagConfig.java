package com.archive.tag;

import com.archive.archive.ArchiveService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

@Configuration
public class TagConfig {
    @Bean
    public TagService tagService(
            ArchiveService archiveService,
            @Value("${archive.storage:memory}") String storage,
            @Value("${archive.data-dir:./data}") String dataDir) {
        if ("file".equalsIgnoreCase(storage)) {
            return TagService.persistent(archiveService, Path.of(dataDir));
        }
        return new TagService(archiveService);
    }
}

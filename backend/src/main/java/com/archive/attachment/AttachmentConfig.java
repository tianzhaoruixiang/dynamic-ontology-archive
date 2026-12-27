package com.archive.attachment;

import com.archive.archive.ArchiveService;
import com.archive.avatar.ObjectStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AttachmentConfig {
    @Bean
    public AttachmentService attachmentService(ArchiveService archiveService, ObjectStore objectStore) {
        return new AttachmentService(archiveService, objectStore);
    }
}

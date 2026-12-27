package com.archive.avatar;

import com.archive.archive.ArchiveService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AvatarConfig {
    @Bean
    public ObjectStore objectStore(
            @Value("${archive.minio.enabled:true}") boolean enabled,
            @Value("${archive.minio.endpoint:http://127.0.0.1:9000}") String endpoint,
            @Value("${archive.minio.access-key:archive}") String accessKey,
            @Value("${archive.minio.secret-key:archive-secret}") String secretKey,
            @Value("${archive.minio.bucket:archive-avatars}") String bucket) {
        if (!enabled) {
            return new InMemoryObjectStore();
        }
        return new MinioObjectStore(endpoint, accessKey, secretKey, bucket);
    }

    @Bean
    public AvatarService avatarService(ArchiveService archiveService, ObjectStore objectStore) {
        return new AvatarService(archiveService, objectStore);
    }
}

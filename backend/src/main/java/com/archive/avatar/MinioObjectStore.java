package com.archive.avatar;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

public class MinioObjectStore implements ObjectStore {
    private final MinioClient client;
    private final String bucket;
    private volatile boolean bucketReady;

    public MinioObjectStore(String endpoint, String accessKey, String secretKey, String bucket) {
        this.client = MinioClient.builder()
            .endpoint(endpoint)
            .credentials(accessKey, secretKey)
            .build();
        this.bucket = bucket;
    }

    @Override
    public void put(String objectId, byte[] bytes, String contentType) {
        ensureBucket();
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            client.putObject(PutObjectArgs.builder()
                .bucket(bucket)
                .object(objectId)
                .stream(in, bytes.length, -1)
                .contentType(contentType)
                .build());
        } catch (Exception ex) {
            throw new IllegalStateException("failed to store avatar in MinIO: " + ex.getMessage(), ex);
        }
    }

    @Override
    public StoredObject get(String objectId) {
        ensureBucket();
        try {
            String contentType = client.statObject(StatObjectArgs.builder()
                .bucket(bucket)
                .object(objectId)
                .build()).contentType();
            try (InputStream in = client.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectId)
                    .build())) {
                return new StoredObject(in.readAllBytes(), contentType == null ? "application/octet-stream" : contentType);
            }
        } catch (ErrorResponseException ex) {
            if (ex.errorResponse() != null && "NoSuchKey".equals(ex.errorResponse().code())) {
                return null;
            }
            throw new IllegalStateException("failed to read avatar from MinIO: " + ex.getMessage(), ex);
        } catch (Exception ex) {
            throw new IllegalStateException("failed to read avatar from MinIO: " + ex.getMessage(), ex);
        }
    }

    private synchronized void ensureBucket() {
        if (bucketReady) {
            return;
        }
        try {
            boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            }
            bucketReady = true;
        } catch (Exception ex) {
            throw new IllegalStateException("MinIO is unavailable: " + ex.getMessage(), ex);
        }
    }
}

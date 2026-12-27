package com.archive.avatar;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class AvatarService {
    static final String IMAGE_IRI = "https://schema.org/image";
    static final String URL_PREFIX = "/api/avatars/";
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final Set<String> ALLOWED_TYPES = Set.of(
        "image/jpeg", "image/png", "image/webp", "image/gif");

    private final ArchiveService archiveService;
    private final ObjectStore objectStore;

    public AvatarService(ArchiveService archiveService, ObjectStore objectStore) {
        this.archiveService = archiveService;
        this.objectStore = objectStore;
    }

    public static AvatarService inMemory(ArchiveService archiveService) {
        return new AvatarService(archiveService, new InMemoryObjectStore());
    }

    public AvatarUpload upload(
            String iri,
            String layer,
            byte[] bytes,
            String contentType,
            String filename,
            CurrentUser user) {
        String normalizedLayer = requireLayer(layer);
        String type = archiveService.subjectType(iri);
        if (!"Person".equals(type)) {
            throw new IllegalArgumentException("avatar upload is only supported for Person archives");
        }
        String normalizedType = normalizeContentType(contentType, filename);
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("avatar file is required");
        }
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("avatar file must be 5MB or smaller");
        }
        if (!ALLOWED_TYPES.contains(normalizedType)) {
            throw new IllegalArgumentException("avatar must be a jpeg, png, webp or gif image");
        }
        String objectId = UUID.randomUUID().toString();
        String url = URL_PREFIX + objectId;
        objectStore.put(objectId, bytes, normalizedType);
        try {
            if ("public".equals(normalizedLayer)) {
                archiveService.putPublic(iri, Map.of(IMAGE_IRI, url), user);
            } else {
                archiveService.putPrivate(iri, Map.of(IMAGE_IRI, url), user);
            }
        } catch (RuntimeException ex) {
            throw ex;
        }
        return new AvatarUpload(objectId, url, normalizedLayer);
    }

    public AvatarContent read(String objectId, CurrentUser user) {
        if (objectId == null || objectId.isBlank() || objectId.contains("/") || objectId.contains("..")) {
            throw new AvatarNotFoundException("avatar not found");
        }
        String url = URL_PREFIX + objectId;
        ObjectStore.StoredObject stored = objectStore.get(objectId);
        if (stored == null) {
            throw new AvatarNotFoundException("avatar not found");
        }
        if (!archiveService.urlReferenced(url)) {
            throw new AvatarNotFoundException("avatar not found");
        }
        if (!archiveService.urlVisibleTo(url, user)) {
            throw new AvatarForbiddenException("permission denied");
        }
        return new AvatarContent(stored.bytes(), stored.contentType());
    }

    private static String requireLayer(String layer) {
        if ("public".equals(layer) || "private".equals(layer)) {
            return layer;
        }
        throw new IllegalArgumentException("layer must be public or private");
    }

    private static String normalizeContentType(String contentType, String filename) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (ALLOWED_TYPES.contains(type)) {
            return type;
        }
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (name.endsWith(".png")) {
            return "image/png";
        }
        if (name.endsWith(".webp")) {
            return "image/webp";
        }
        if (name.endsWith(".gif")) {
            return "image/gif";
        }
        return type;
    }
}

package com.archive.attachment;

import com.archive.archive.ArchiveService;
import com.archive.avatar.AvatarContent;
import com.archive.avatar.AvatarForbiddenException;
import com.archive.avatar.AvatarNotFoundException;
import com.archive.avatar.ObjectStore;
import com.archive.platform.CurrentUser;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class AttachmentService {
    public static final String URL_PREFIX = "/api/attachments/";
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final Map<String, String> TYPE_BY_EXTENSION = Map.of(
        "jpg", "image/jpeg",
        "jpeg", "image/jpeg",
        "png", "image/png",
        "webp", "image/webp",
        "gif", "image/gif",
        "pdf", "application/pdf");

    private final ArchiveService archives;
    private final ObjectStore objects;

    public AttachmentService(ArchiveService archives, ObjectStore objects) {
        this.archives = archives;
        this.objects = objects;
    }

    public Uploaded upload(String iri, byte[] bytes, String contentType, String filename, CurrentUser user) {
        if (!"Person".equals(archives.getVisible(iri, user).type())) {
            throw new IllegalArgumentException("只有人物档案支持上传附件");
        }
        String type = allowedType(contentType, filename);
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("附件不能为空");
        }
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("附件不能超过 10MB");
        }
        String objectId = UUID.randomUUID().toString();
        objects.put(objectId, bytes, type);
        return new Uploaded(objectId, URL_PREFIX + objectId, type);
    }

    public AvatarContent read(String objectId, CurrentUser user) {
        if (objectId == null || objectId.isBlank() || objectId.contains("/") || objectId.contains("..")) {
            throw new AvatarNotFoundException("attachment not found");
        }
        String url = URL_PREFIX + objectId;
        // 判断顺序与头像接口一致：对象已丢失时一律 404，不返回 403
        ObjectStore.StoredObject stored = objects.get(objectId);
        if (stored == null || !archives.urlReferenced(url)) {
            throw new AvatarNotFoundException("attachment not found");
        }
        if (!archives.urlVisibleTo(url, user)) {
            throw new AvatarForbiddenException("permission denied");
        }
        return new AvatarContent(stored.bytes(), stored.contentType());
    }

    // 与头像接口一致：Content-Type 不在白名单（包括带参数）时，按扩展名判断
    private static String allowedType(String contentType, String filename) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (TYPE_BY_EXTENSION.containsValue(type)) {
            return type;
        }
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String byExtension = dot < 0 ? null : TYPE_BY_EXTENSION.get(name.substring(dot + 1));
        if (byExtension == null) {
            throw new IllegalArgumentException("附件只支持 jpeg、png、webp、gif、pdf");
        }
        return byExtension;
    }

    public record Uploaded(String objectId, String url, String contentType) {
    }
}

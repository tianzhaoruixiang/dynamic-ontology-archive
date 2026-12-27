package com.archive.avatar;

import com.archive.archive.ArchiveService;
import com.archive.archive.ArchiveView;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AvatarServiceTest {

    private com.archive.store.HybridServices hybrid;

    @org.junit.jupiter.api.BeforeEach
    void openHybridStore() {
        hybrid = com.archive.store.HybridServices.open();
    }

    @org.junit.jupiter.api.AfterEach
    void closeHybridStore() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    private static final byte[] PNG = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    private final CurrentUser zhangsan = new CurrentUser(
        2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser lisi = new CurrentUser(
        3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read", "archive:import"));

    @Test
    void uploadPublicAvatarStoresObjectAndWritesImageUrl() {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(hybrid.archives);
        String iri = archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);

        AvatarUpload uploaded = avatars.upload(iri, "public", PNG, "image/png", "face.png", zhangsan);

        assertTrue(uploaded.url().startsWith("/api/avatars/"));
        ArchiveView view = archives.getVisible(iri, zhangsan);
        assertEquals(uploaded.url(), first(view.publicValues().get("https://schema.org/image")));
        AvatarContent content = avatars.read(uploaded.objectId(), lisi);
        assertArrayEquals(PNG, content.bytes());
        assertEquals("image/png", content.contentType());
    }

    @Test
    void privateAvatarIsHiddenFromOtherUsers() {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(hybrid.archives);
        String iri = archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);

        AvatarUpload uploaded = avatars.upload(iri, "private", PNG, "image/png", "secret.png", zhangsan);

        ArchiveView owner = archives.getVisible(iri, zhangsan);
        assertEquals(uploaded.url(), first(owner.privateValues().get("https://schema.org/image")));
        assertThrows(AvatarForbiddenException.class, () -> avatars.read(uploaded.objectId(), lisi));
        assertArrayEquals(PNG, avatars.read(uploaded.objectId(), zhangsan).bytes());
    }

    @Test
    void organizationAvatarUploadIsRejected() {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(hybrid.archives);
        String iri = archives.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () ->
            avatars.upload(iri, "public", PNG, "image/png", "logo.png", zhangsan));
        assertTrue(error.getMessage().contains("Person") || error.getMessage().contains("人物"));
    }

    @Test
    void nonImageUploadIsRejected() {
        ArchiveService archives = hybrid.archives;
        AvatarService avatars = AvatarService.inMemory(hybrid.archives);
        String iri = archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);

        assertThrows(IllegalArgumentException.class, () ->
            avatars.upload(iri, "public", "not-image".getBytes(), "text/plain", "note.txt", zhangsan));
    }

    private static Object first(Object value) {
        if (value instanceof List<?> list) {
            return list.isEmpty() ? null : list.get(0);
        }
        return value;
    }
}

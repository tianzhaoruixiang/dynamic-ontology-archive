package com.archive.tag;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TagServiceTest {
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read"));
    private final CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read"));
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
    private final CurrentUser tagManager = new CurrentUser(4, "wangwu", "王五", 10003, List.of("QA"), Set.of("archive:read", "tag:manage"));

    @Test
    void newTagIsOwnerOnlyUntilGranted() {
        TagService tags = TagService.inMemory();
        CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read"));
        CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read"));
        Tag tag = tags.create("重点关注", zhangsan);
        assertTrue(tags.canSee(tag.id(), zhangsan));
        assertFalse(tags.canSee(tag.id(), lisi));
        tags.grant(tag.id(), "user", "3", zhangsan);
        assertTrue(tags.canSee(tag.id(), lisi));
    }

    @Test
    void adminSeesUnauthorizedTags() {
        TagService tags = TagService.inMemory();
        Tag tag = tags.create("内部观察", zhangsan);
        assertTrue(tags.canSee(tag.id(), admin));
        assertFalse(tags.canSee(tag.id(), lisi));
    }

    @Test
    void grantsToDepartmentRoleAndUserGroupMakeTagVisible() {
        TagService tags = TagService.inMemory();
        CurrentUser sameDept = new CurrentUser(5, "deptpeer", "同部门", 10001, List.of("QA"), Set.of("archive:read"));
        CurrentUser sameRole = new CurrentUser(6, "devpeer", "同角色", 10009, List.of("DEV"), Set.of("archive:read"));
        CurrentUser grouped = new CurrentUser(
            7, "grouped", "用户组员", 10008, List.of("QA"), Set.of("archive:read"), List.of("g-risk"));

        Tag deptTag = tags.create("部门可见", zhangsan);
        tags.grant(deptTag.id(), "department", "10001", zhangsan);
        assertTrue(tags.canSee(deptTag.id(), sameDept));
        assertFalse(tags.canSee(deptTag.id(), lisi));

        Tag roleTag = tags.create("角色可见", zhangsan);
        tags.grant(roleTag.id(), "role", "DEV", zhangsan);
        assertTrue(tags.canSee(roleTag.id(), sameRole));
        assertFalse(tags.canSee(roleTag.id(), lisi));

        Tag groupTag = tags.create("用户组可见", zhangsan);
        tags.grant(groupTag.id(), "userGroup", "g-risk", zhangsan);
        assertTrue(tags.canSee(groupTag.id(), grouped));
        assertFalse(tags.canSee(groupTag.id(), lisi));
    }

    @Test
    void tagManageCanGrantAnyTag() {
        TagService tags = TagService.inMemory();
        Tag tag = tags.create("待授权", zhangsan);
        tags.grant(tag.id(), "user", "3", tagManager);
        assertTrue(tags.canSee(tag.id(), lisi));
    }

    @Test
    void nonOwnerWithoutTagManageCannotGrant() {
        TagService tags = TagService.inMemory();
        Tag tag = tags.create("私有标签", zhangsan);
        assertThrows(TagForbiddenException.class, () -> tags.grant(tag.id(), "user", "3", lisi));
        assertFalse(tags.canSee(tag.id(), lisi));
    }

    @Test
    void tagListHidesUnauthorizedTags() {
        TagService tags = TagService.inMemory();
        Tag owned = tags.create("仅张三", zhangsan);
        tags.create("仅李四", lisi);
        List<Tag> zhangsanList = tags.listVisible(zhangsan);
        assertEquals(1, zhangsanList.size());
        assertEquals(owned.id(), zhangsanList.get(0).id());
        assertEquals(2, tags.listVisible(admin).size());
        assertEquals(0, tags.listVisible(tagManager).size());
        assertEquals(2, tags.listManageable(tagManager).size());
    }

    @Test
    void userGroupGrantBecomesVisibleAfterLoginVerify() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build()
        );
        CurrentUser owner = client.loginVerify("mock-tgt-zhangsan", "2", "zhangsan");
        CurrentUser grouped = client.loginVerify("mock-tgt-lisi", "3", "lisi");
        TagService tags = TagService.inMemory();
        Tag tag = tags.create("产品组可见", owner);
        assertFalse(tags.canSee(tag.id(), grouped));
        tags.grant(tag.id(), "userGroup", "3", owner);
        assertTrue(grouped.userGroups().contains("3"));
        assertTrue(tags.canSee(tag.id(), grouped));
    }

    @Test
    void adminViewingUnauthorizedTagWritesAudit() {
        ArchiveService archives = ArchiveService.inMemory();
        TagService tags = TagService.inMemory(archives);
        String iri = archives.create("Person", java.util.Map.of("https://schema.org/name", "赵六"), zhangsan);
        Tag tag = tags.create("仅张三", zhangsan);
        tags.tagArchive(iri, tag.id(), "public", zhangsan);
        assertTrue(tags.auditRecords().isEmpty());
        tags.visibleTags(iri, admin);
        assertEquals(1, tags.auditRecords().size());
        TagAuditRecord audit = tags.auditRecords().get(0);
        assertEquals(admin.userId(), audit.operatorUserId());
        assertEquals(tag.id(), audit.tagId());
        assertEquals(iri, audit.archiveIri());
        assertTrue(audit.time() != null);
        tags.canSee(tag.id(), admin);
        assertTrue(tags.auditRecords().size() >= 2);
        tags.visibleTags(iri, zhangsan);
        int afterOwner = tags.auditRecords().size();
        tags.grant(tag.id(), "user", "1", zhangsan);
        tags.visibleTags(iri, admin);
        assertEquals(afterOwner, tags.auditRecords().size());
    }

    @Test
    void privateLayerTaggingRequiresOwnedPrivateLayer() {
        ArchiveService archives = ArchiveService.inMemory();
        TagService tags = TagService.inMemory(archives);
        String iri = archives.create("Person", java.util.Map.of("https://schema.org/name", "赵六"), zhangsan);
        Tag tag = tags.create("李四私有", lisi);
        assertThrows(RuntimeException.class, () -> tags.tagArchive(iri, tag.id(), "private", lisi));
        archives.putPrivate(iri, java.util.Map.of("https://schema.org/telephone", "13900000000"), lisi);
        tags.tagArchive(iri, tag.id(), "private", lisi);
        assertEquals(1, tags.visibleTags(iri, lisi).size());
    }

    @Test
    void archiveDetailTagsRequireTagAndLayerVisibility() {
        ArchiveService archives = ArchiveService.inMemory();
        TagService tags = TagService.inMemory(archives);
        String iri = archives.create("Person", java.util.Map.of("https://schema.org/name", "赵六"), zhangsan);
        archives.putPrivate(iri, java.util.Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        Tag publicTag = tags.create("公开层标签", zhangsan);
        tags.tagArchive(iri, publicTag.id(), "public", zhangsan);
        Tag privateTag = tags.create("私有层标签", zhangsan);
        tags.tagArchive(iri, privateTag.id(), "private", zhangsan);

        assertEquals(2, tags.visibleTags(iri, zhangsan).size());
        assertTrue(tags.visibleTags(iri, lisi).isEmpty());
        assertEquals(2, tags.visibleTags(iri, admin).size());

        tags.grant(publicTag.id(), "user", "3", zhangsan);
        tags.grant(privateTag.id(), "user", "3", zhangsan);
        List<Tag> lisiTags = tags.visibleTags(iri, lisi);
        assertEquals(1, lisiTags.size());
        assertEquals(publicTag.id(), lisiTags.get(0).id());
    }

    @Test
    void adminDeleteRemovesOnlyTheSpecifiedPrivateAssignment() {
        ArchiveService archives = ArchiveService.inMemory();
        TagService tags = TagService.inMemory(archives);
        String iri = archives.create("Person", java.util.Map.of("https://schema.org/name", "赵六"), zhangsan);
        archives.putPrivate(iri, java.util.Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        archives.putPrivate(iri, java.util.Map.of("https://schema.org/telephone", "13900000000"), lisi);
        Tag shared = tags.create("共用私有标签", admin);
        tags.grant(shared.id(), "user", "2", admin);
        tags.grant(shared.id(), "user", "3", admin);
        tags.tagArchive(iri, shared.id(), "private", lisi);
        tags.tagArchive(iri, shared.id(), "private", zhangsan);
        tags.untagArchive(iri, shared.id(), "private", 2L, admin);
        List<com.archive.tag.VisibleArchiveTag> remaining = tags.visibleArchiveTags(iri, admin);
        assertEquals(1, remaining.size());
        assertEquals("private", remaining.get(0).layer());
        assertEquals(3L, remaining.get(0).assignmentOwnerUserId());
        assertEquals(1, tags.visibleTags(iri, lisi).size());
        assertTrue(tags.visibleTags(iri, zhangsan).isEmpty());
    }

    @Test
    void cannotTagInvisibleArchiveOrUnauthorizedTag() {
        ArchiveService archives = ArchiveService.inMemory();
        TagService tags = TagService.inMemory(archives);
        String iri = archives.create("Person", java.util.Map.of("https://schema.org/name", "赵六"), zhangsan);
        Tag ownerTag = tags.create("张三标签", zhangsan);
        assertThrows(RuntimeException.class, () -> tags.tagArchive(iri, ownerTag.id(), "public", lisi));
        Tag lisiTag = tags.create("李四标签", lisi);
        assertThrows(RuntimeException.class,
            () -> tags.tagArchive("https://archive.local/id/person/missing", lisiTag.id(), "public", lisi));
    }

    @Test
    void persistedTagsSurviveReload() throws Exception {
        Path dir = Files.createTempDirectory("archive-tags");
        ArchiveService archives = ArchiveService.persistent(
            com.archive.ontology.OntologyService.persistent(dir), dir);
        TagService first = TagService.persistent(archives, dir);
        String iri = archives.create("Person", java.util.Map.of("https://schema.org/name", "赵六"), zhangsan);
        Tag tag = first.create("落盘标签", zhangsan);
        first.grant(tag.id(), "user", "3", zhangsan);
        first.tagArchive(iri, tag.id(), "public", zhangsan);

        TagService second = TagService.persistent(
            ArchiveService.persistent(com.archive.ontology.OntologyService.persistent(dir), dir), dir);
        assertTrue(second.canSee(tag.id(), lisi));
        assertEquals(1, second.visibleTags(iri, lisi).size());
        assertEquals("落盘标签", second.visibleTags(iri, lisi).get(0).name());
    }
}

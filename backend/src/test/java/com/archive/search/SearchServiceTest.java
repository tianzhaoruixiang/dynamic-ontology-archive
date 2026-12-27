package com.archive.search;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.tag.Tag;
import com.archive.tag.TagService;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchServiceTest {
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser lisiUser = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read", "archive:import"));
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void searchRequiresAllSelectedTags() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        String both = archives.create("Person", Map.of("https://schema.org/name", "双标签人物"), zhangsan);
        String onlyFocus = archives.create("Person", Map.of("https://schema.org/name", "仅重点关注"), zhangsan);
        Tag focus = tags.create("重点关注", zhangsan);
        Tag pending = tags.create("待核实", zhangsan);
        tags.tagArchive(both, focus.id(), "public", zhangsan);
        tags.tagArchive(both, pending.id(), "public", zhangsan);
        tags.tagArchive(onlyFocus, focus.id(), "public", zhangsan);
        SearchService search = SearchService.inMemory(archives, tags, ontology);
        search.refreshAll();

        SearchPage combined = search.search("Person", null, focus.id() + "," + pending.id(), 1, 20, zhangsan);
        assertEquals(1, combined.total());
        assertEquals(both, combined.items().get(0).iri());

        SearchPage single = search.search("Person", null, focus.id(), 1, 20, zhangsan);
        assertEquals(2, single.total());
    }

    @Test
    void searchHidesOthersPrivatePhoneAndUnauthorizedTag() {
        SearchService search = fixtureWithZhangsanPrivatePhoneAndOwnerOnlyTag();
        SearchPage lisi = search.search("Person", "13800000009", null, 1, 20, lisiUser);
        assertEquals(0, lisi.total());
        SearchPage tagged = search.search("Person", null, "owner-tag-id", 1, 20, lisiUser);
        assertEquals(0, tagged.total());
    }

    @Test
    void privateOnlyPersonListShowsVisibleDisplayNameWithoutLeakingFacts() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        String iri = archives.ingestNew(
            "Person",
            Map.of(
                "https://schema.org/name", "王五",
                "https://schema.org/email", "wangwu-extract@example.com"
            ),
            "private",
            lisiUser
        );
        SearchService search = SearchService.inMemory(archives, tags, ontology);

        SearchPage owner = search.search("Person", "王五", null, 1, 20, lisiUser);
        assertEquals(1, owner.total());
        assertEquals(iri, owner.items().get(0).iri());
        assertEquals("王五", owner.items().get(0).displayName());
        assertFalse(owner.items().get(0).publicValues().containsKey("https://schema.org/name"));
        assertFalse(owner.items().get(0).publicValues().containsKey("https://schema.org/email"));

        SearchPage other = search.search("Person", "王五", null, 1, 20, zhangsan);
        assertEquals(0, other.total());

        SearchPage adminPage = search.search("Person", "王五", null, 1, 20, admin);
        assertEquals(1, adminPage.total());
        assertEquals("王五", adminPage.items().get(0).displayName());
        assertFalse(adminPage.items().get(0).publicValues().containsKey("https://schema.org/email"));
    }

    @Test
    void ownerCanFindOwnPrivatePhoneAndResultsStayPublic() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        String iri = archives.create("Person", Map.of("https://schema.org/name", "张三档案"), zhangsan);
        archives.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        SearchService search = SearchService.inMemory(archives, tags, ontology);

        SearchPage owner = search.search("Person", "13800000009", null, 1, 20, zhangsan);
        assertEquals(1, owner.total());
        assertEquals(iri, owner.items().get(0).iri());
        assertFalse(owner.items().get(0).publicValues().containsKey("https://schema.org/telephone"));
        assertEquals("张三档案", owner.items().get(0).publicValues().get("https://schema.org/name"));
    }

    @Test
    void searchPaginatesWithDefaultAndMaxSize() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        for (int i = 0; i < 25; i++) {
            archives.create("Person", Map.of("https://schema.org/name", "人物" + i), zhangsan);
        }
        SearchService search = SearchService.inMemory(archives, tags, ontology);

        SearchPage first = search.search("Person", null, null, 1, 0, zhangsan);
        assertEquals(20, first.size());
        assertEquals(20, first.items().size());
        assertEquals(25, first.total());

        SearchPage capped = search.search("Person", null, null, 1, 1000, zhangsan);
        assertEquals(100, capped.size());
        assertEquals(25, capped.items().size());
    }

    @Test
    void writesRefreshProjectionAndSearchablePropertyFilters() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        SearchService search = SearchService.inMemory(archives, tags, ontology);
        archives.setChangeListener(search::refreshAll);

        String iri = archives.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/email", "zhao@example.com"
        ), zhangsan);
        SearchPage byEmail = search.search(
            "Person", null, null, null, Map.of("https://schema.org/email", "zhao@example.com"), 1, 20, lisiUser);
        assertEquals(1, byEmail.total());
        assertEquals(iri, byEmail.items().get(0).iri());

        archives.putPublic(iri, Map.of("https://schema.org/email", "new@example.com"), zhangsan);
        SearchPage stale = search.search("Person", "zhao@example.com", null, 1, 20, lisiUser);
        assertEquals(0, stale.total());
        SearchPage updated = search.search("Person", "new@example.com", null, 1, 20, lisiUser);
        assertEquals(1, updated.total());
    }

    @Test
    void personFiltersByRelatedOrgAndOrgByRelatedPerson() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        String orgIri = archives.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);
        String personIri = archives.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/worksFor", orgIri
        ), zhangsan);
        archives.create("Person", Map.of("https://schema.org/name", "无机构"), zhangsan);
        SearchService search = SearchService.inMemory(archives, tags, ontology);

        SearchPage people = search.search("Person", null, null, orgIri, Map.of(), 1, 20, lisiUser);
        assertEquals(1, people.total());
        assertEquals(personIri, people.items().get(0).iri());

        SearchPage orgs = search.search("Organization", null, null, personIri, Map.of(), 1, 20, lisiUser);
        assertEquals(1, orgs.total());
        assertEquals(orgIri, orgs.items().get(0).iri());
    }

    @Test
    void fileBackedProjectionSurvivesReload() throws Exception {
        Path dir = Files.createTempDirectory("archive-search");
        OntologyService ontology = OntologyService.persistent(dir);
        ArchiveService archives = ArchiveService.persistent(ontology, dir);
        TagService tags = TagService.persistent(archives, dir);
        String iri = archives.create("Person", Map.of("https://schema.org/name", "持久化人物"), zhangsan);
        SearchService first = SearchService.persistent(archives, tags, ontology, dir);
        archives.setChangeListener(first::refreshAll);
        tags.setChangeListener(first::refreshAll);
        first.refreshAll();
        assertTrue(Files.exists(dir.resolve("search.json")));

        ArchiveService reloadedArchives = ArchiveService.persistent(OntologyService.persistent(dir), dir);
        TagService reloadedTags = TagService.persistent(reloadedArchives, dir);
        SearchService second = SearchService.persistent(
            reloadedArchives, reloadedTags, OntologyService.persistent(dir), dir);
        SearchPage page = second.search("Person", "持久化人物", null, 1, 20, lisiUser);
        assertEquals(1, page.total());
        assertEquals(iri, page.items().get(0).iri());
    }

    @Test
    void adminSearchOnOthersPrivatePhoneWritesPrivateViewAudit() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        String iri = archives.create("Person", Map.of("https://schema.org/name", "审计人物"), zhangsan);
        archives.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        SearchService search = SearchService.inMemory(archives, tags, ontology);

        SearchPage byName = search.search("Person", "审计人物", null, 1, 20, admin);
        assertEquals(1, byName.total());
        assertEquals(0, archives.auditRecords().size());

        SearchPage byPrivatePhone = search.search("Person", "13800000009", null, 1, 20, admin);
        assertEquals(1, byPrivatePhone.total());
        assertEquals(iri, byPrivatePhone.items().get(0).iri());
        assertFalse(byPrivatePhone.items().get(0).publicValues().containsKey("https://schema.org/telephone"));
        assertEquals(1, archives.auditRecords().size());
        assertEquals(1L, archives.auditRecords().get(0).operatorUserId());
        assertEquals(2L, archives.auditRecords().get(0).targetUserId());
        assertEquals(iri, archives.auditRecords().get(0).subjectIri());
    }

    @Test
    @Timeout(8)
    void concurrentArchiveAndTagWritesDoNotDeadlock() throws Exception {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        SearchService search = SearchService.inMemory(archives, tags, ontology);
        archives.setChangeListener(search::refreshAll);
        tags.setChangeListener(search::refreshAll);
        String iri = archives.create("Person", Map.of("https://schema.org/name", "并发人物"), zhangsan);
        Tag tag = tags.create("并发标签", zhangsan);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<?> archiveWrites = pool.submit(() -> {
            start.await();
            for (int i = 0; i < 40; i++) {
                archives.putPrivate(iri, Map.of("https://schema.org/telephone", "1380000000" + (i % 10)), zhangsan);
            }
            return null;
        });
        Future<?> tagWrites = pool.submit(() -> {
            start.await();
            for (int i = 0; i < 40; i++) {
                tags.tagArchive(iri, tag.id(), "public", zhangsan);
            }
            return null;
        });
        start.countDown();
        archiveWrites.get(6, TimeUnit.SECONDS);
        tagWrites.get(6, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertEquals(1, search.search("Person", "并发人物", null, 1, 20, zhangsan).total());
    }

    @Test
    void writesRefreshProjectionAfterReleasingBusinessLocks() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        SearchService search = SearchService.inMemory(archives, tags, ontology);
        archives.setChangeListener(() -> {
            assertFalse(Thread.holdsLock(archives), "archive refresh ran while archive lock was held");
            search.refreshAll();
        });
        tags.setChangeListener(() -> {
            assertFalse(Thread.holdsLock(tags), "tag refresh ran while tag lock was held");
            search.refreshAll();
        });

        String iri = archives.create("Person", Map.of("https://schema.org/name", "锁顺序人物"), zhangsan);
        archives.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        Tag tag = tags.create("锁顺序标签", zhangsan);
        tags.tagArchive(iri, tag.id(), "public", zhangsan);
        assertEquals(1, search.search("Person", "锁顺序人物", null, 1, 20, zhangsan).total());
    }

    private SearchService fixtureWithZhangsanPrivatePhoneAndOwnerOnlyTag() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        String iri = archives.create("Person", Map.of("https://schema.org/name", "张三档案"), zhangsan);
        archives.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        Tag tag = tags.createWithId("owner-tag-id", "仅创建者可见", zhangsan);
        tags.tagArchive(iri, tag.id(), "public", zhangsan);
        SearchService search = SearchService.inMemory(archives, tags, ontology);
        search.refreshAll();
        return search;
    }
}

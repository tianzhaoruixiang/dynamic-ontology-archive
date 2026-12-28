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

    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser lisiUser = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read", "archive:import"));
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void searchRequiresAllSelectedTags() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        String both = archives.create("Person", Map.of("https://schema.org/name", "双标签人物"), zhangsan);
        String onlyFocus = archives.create("Person", Map.of("https://schema.org/name", "仅重点关注"), zhangsan);
        Tag focus = tags.create("重点关注", zhangsan);
        Tag pending = tags.create("待核实", zhangsan);
        tags.tagArchive(both, focus.id(), "public", zhangsan);
        tags.tagArchive(both, pending.id(), "public", zhangsan);
        tags.tagArchive(onlyFocus, focus.id(), "public", zhangsan);
        SearchService search = hybrid.search;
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
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        String iri = archives.ingestNew(
            "Person",
            Map.of(
                "https://schema.org/name", "王五",
                "https://schema.org/email", "wangwu-extract@example.com"
            ),
            "private",
            lisiUser
        );
        SearchService search = hybrid.search;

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
        assertEquals("wangwu-extract@example.com", owner.items().get(0).visibleValues().get("https://schema.org/email"));
        assertEquals("wangwu-extract@example.com", adminPage.items().get(0).visibleValues().get("https://schema.org/email"));
    }

    @Test
    void ownerCanFindOwnPrivatePhoneAndResultsStayPublic() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        String iri = archives.create("Person", Map.of("https://schema.org/name", "张三档案"), zhangsan);
        archives.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        SearchService search = hybrid.search;

        SearchPage owner = search.search("Person", "13800000009", null, 1, 20, zhangsan);
        assertEquals(1, owner.total());
        assertEquals(iri, owner.items().get(0).iri());
        assertFalse(owner.items().get(0).publicValues().containsKey("https://schema.org/telephone"));
        assertEquals("张三档案", owner.items().get(0).publicValues().get("https://schema.org/name"));
        assertEquals("13800000009", owner.items().get(0).visibleValues().get("https://schema.org/telephone"));
        assertEquals("张三档案", owner.items().get(0).visibleValues().get("https://schema.org/name"));

        SearchPage stranger = search.search("Person", "张三档案", null, 1, 20, lisiUser);
        assertEquals(1, stranger.total());
        assertFalse(stranger.items().get(0).visibleValues().containsKey("https://schema.org/telephone"));
    }

    @Test
    void searchPaginatesWithDefaultAndMaxSize() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        for (int i = 0; i < 25; i++) {
            archives.create("Person", Map.of("https://schema.org/name", "人物" + i), zhangsan);
        }
        SearchService search = hybrid.search;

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
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        SearchService search = hybrid.search;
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
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        String orgIri = archives.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);
        String personIri = archives.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/worksFor", orgIri
        ), zhangsan);
        archives.create("Person", Map.of("https://schema.org/name", "无机构"), zhangsan);
        SearchService search = hybrid.search;

        SearchPage people = search.search("Person", null, null, orgIri, Map.of(), 1, 20, lisiUser);
        assertEquals(1, people.total());
        assertEquals(personIri, people.items().get(0).iri());

        SearchPage orgs = search.search("Organization", null, null, personIri, Map.of(), 1, 20, lisiUser);
        assertEquals(1, orgs.total());
        assertEquals(orgIri, orgs.items().get(0).iri());
    }

    @Test
    void fileBackedProjectionSurvivesReload() throws Exception {
        ArchiveService archives = hybrid.archives;
        String iri = archives.create("Person", Map.of("https://schema.org/name", "持久化人物"), zhangsan);
        hybrid.search.refreshAll();

        ArchiveService reloadedArchives = ArchiveService.open(OntologyService.open(hybrid.store), hybrid.store);
        TagService reloadedTags = TagService.open(reloadedArchives, hybrid.store);
        SearchService second = SearchService.open(
            reloadedArchives, reloadedTags, OntologyService.open(hybrid.store), hybrid.store);
        SearchPage page = second.search("Person", "持久化人物", null, 1, 20, lisiUser);
        assertEquals(1, page.total());
        assertEquals(iri, page.items().get(0).iri());
    }

    @Test
    void adminSearchOnOthersPrivatePhoneDoesNotWriteAudit() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        String iri = archives.create("Person", Map.of("https://schema.org/name", "审计人物"), zhangsan);
        archives.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        SearchService search = hybrid.search;

        SearchPage byName = search.search("Person", "审计人物", null, 1, 20, admin);
        assertEquals(1, byName.total());
        assertEquals(0, archives.auditRecords().size());

        SearchPage byPrivatePhone = search.search("Person", "13800000009", null, 1, 20, admin);
        assertEquals(1, byPrivatePhone.total());
        assertEquals(iri, byPrivatePhone.items().get(0).iri());
        assertFalse(byPrivatePhone.items().get(0).publicValues().containsKey("https://schema.org/telephone"));
        assertEquals(0, archives.auditRecords().size());
    }

    @Test
    @Timeout(120)
    void concurrentArchiveAndTagWritesDoNotDeadlock() throws Exception {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        SearchService search = hybrid.search;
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
        archiveWrites.get(90, TimeUnit.SECONDS);
        tagWrites.get(90, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertEquals(1, search.search("Person", "并发人物", null, 1, 20, zhangsan).total());
    }

    @Test
    void writesRefreshProjectionAfterReleasingBusinessLocks() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        SearchService search = hybrid.search;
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

    @Test
    void personFacetsUsePublicValuesUnknownAndBirthDecades() {
        ArchiveService archives = hybrid.archives;
        String male = archives.create("Person", Map.of(
            "https://schema.org/name", "分面男",
            "https://schema.org/gender", "男",
            "https://schema.org/birthDate", "1984-05-01",
            OntologyService.ARCHIVE_NS + "highestEducation", "本科"
        ), zhangsan);
        String unknown = archives.create("Person", Map.of(
            "https://schema.org/name", "分面未知"
        ), zhangsan);
        archives.putPrivate(unknown, Map.of("https://schema.org/gender", "女"), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();

        SearchPage page = search.search(
            "Person", null, null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("男")),
            1, 20, zhangsan);
        assertEquals(1, page.total());
        assertEquals(male, page.items().get(0).iri());

        SearchPage unknownGender = search.search(
            "Person", null, null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("__unknown__")),
            1, 20, zhangsan);
        assertTrue(unknownGender.items().stream().anyMatch(item -> unknown.equals(item.iri())));
        assertFalse(unknownGender.items().stream().anyMatch(item -> male.equals(item.iri())));

        SearchPage decade = search.search(
            "Person", null, null, null, Map.of(),
            Map.of("birthYear", List.of("1980-1989")),
            1, 20, zhangsan);
        assertEquals(1, decade.total());
        assertEquals(male, decade.items().get(0).iri());

        SearchFacet gender = page.facets().stream()
            .filter(item -> "https://schema.org/gender".equals(item.key()))
            .findFirst()
            .orElseThrow();
        assertEquals("__unknown__", gender.options().get(0).value());
        assertTrue(gender.options().stream().anyMatch(item -> "男".equals(item.value()) && item.count() >= 1));
        assertTrue(page.elapsedMs() >= 0);
    }

    @Test
    void facetCountsIgnoreTheFacetBeingCounted() {
        ArchiveService archives = hybrid.archives;
        archives.create("Person", Map.of(
            "https://schema.org/name", "计数男",
            "https://schema.org/gender", "男",
            OntologyService.ARCHIVE_NS + "highestEducation", "本科"
        ), zhangsan);
        archives.create("Person", Map.of(
            "https://schema.org/name", "计数女",
            "https://schema.org/gender", "女",
            OntologyService.ARCHIVE_NS + "highestEducation", "本科"
        ), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();

        SearchPage page = search.search(
            "Person", "计数", null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("男")),
            1, 20, zhangsan);
        SearchFacet gender = page.facets().stream()
            .filter(item -> "https://schema.org/gender".equals(item.key()))
            .findFirst()
            .orElseThrow();
        assertTrue(gender.options().stream().anyMatch(item -> "女".equals(item.value()) && item.count() == 1));
        SearchFacet education = page.facets().stream()
            .filter(item -> (OntologyService.ARCHIVE_NS + "highestEducation").equals(item.key()))
            .findFirst()
            .orElseThrow();
        assertEquals(1, education.options().stream()
            .filter(item -> "本科".equals(item.value()))
            .findFirst()
            .orElseThrow()
            .count());
    }

    @Test
    void sameFacetValuesAreOrAndDifferentFacetsAreAnd() {
        ArchiveService archives = hybrid.archives;
        String bachelorMale = archives.create("Person", Map.of(
            "https://schema.org/name", "或且甲",
            "https://schema.org/gender", "男",
            OntologyService.ARCHIVE_NS + "highestEducation", "本科"
        ), zhangsan);
        String masterFemale = archives.create("Person", Map.of(
            "https://schema.org/name", "或且乙",
            "https://schema.org/gender", "女",
            OntologyService.ARCHIVE_NS + "highestEducation", "硕士"
        ), zhangsan);
        archives.create("Person", Map.of(
            "https://schema.org/name", "或且丙",
            "https://schema.org/gender", "男",
            OntologyService.ARCHIVE_NS + "highestEducation", "硕士"
        ), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();

        SearchPage eitherGender = search.search(
            "Person", "或且", null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("男", "女")),
            1, 20, zhangsan);
        assertEquals(3, eitherGender.total());

        SearchPage both = search.search(
            "Person", "或且", null, null, Map.of(),
            Map.of(
                "https://schema.org/gender", List.of("男"),
                OntologyService.ARCHIVE_NS + "highestEducation", List.of("本科")
            ),
            1, 20, zhangsan);
        assertEquals(1, both.total());
        assertEquals(bachelorMale, both.items().get(0).iri());
        assertFalse(both.items().stream().anyMatch(item -> masterFemale.equals(item.iri())));
    }

    @Test
    void selectedZeroCountFacetOptionIsStillReturned() {
        ArchiveService archives = hybrid.archives;
        archives.create("Person", Map.of(
            "https://schema.org/name", "零计数男",
            "https://schema.org/gender", "男"
        ), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();

        SearchPage page = search.search(
            "Person", "零计数男", null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("女")),
            1, 20, zhangsan);
        assertEquals(0, page.total());
        SearchFacet gender = page.facets().stream()
            .filter(item -> "https://schema.org/gender".equals(item.key()))
            .findFirst()
            .orElseThrow();
        assertTrue(gender.options().stream().anyMatch(item -> "女".equals(item.value()) && item.count() == 0));
        assertTrue(gender.options().stream().anyMatch(item -> "男".equals(item.value()) && item.count() == 1));
    }

    @Test
    void organizationSearchUsesOrganizationFacets() {
        ArchiveService archives = hybrid.archives;
        String typeIri = OntologyService.ARCHIVE_NS + "organizationType";
        String gov = archives.create("Organization", Map.of(
            "https://schema.org/name", "分面机构甲",
            typeIri, "政府",
            "https://schema.org/foundingDate", "1995-03-01"
        ), zhangsan);
        archives.create("Organization", Map.of(
            "https://schema.org/name", "分面机构乙",
            typeIri, "企业"
        ), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();
        SearchPage orgs = search.search("Organization", "分面机构", null, null, Map.of(),
            Map.of(typeIri, List.of("政府")), 1, 20, zhangsan);
        assertEquals(1, orgs.total());
        assertEquals(gov, orgs.items().get(0).iri());
        assertEquals(FacetFilters.ORG_KEYS, orgs.facets().stream().map(SearchFacet::key).toList());
        SearchPage founded = search.search("Organization", "分面机构", null, null, Map.of(),
            Map.of(FacetFilters.FOUNDING_YEAR, List.of("1990-1999")), 1, 20, zhangsan);
        assertEquals(gov, founded.items().get(0).iri());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
            search.search(
                "Organization", null, null, null, Map.of(),
                Map.of("https://schema.org/gender", List.of("男")),
                1, 20, zhangsan));
    }

    private SearchService fixtureWithZhangsanPrivatePhoneAndOwnerOnlyTag() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        String iri = archives.create("Person", Map.of("https://schema.org/name", "张三档案"), zhangsan);
        archives.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);
        Tag tag = tags.createWithId("owner-tag-id", "仅创建者可见", zhangsan);
        tags.tagArchive(iri, tag.id(), "public", zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();
        return search;
    }
}

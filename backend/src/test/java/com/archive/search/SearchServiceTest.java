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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchServiceTest {
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser lisiUser = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read", "archive:import"));

    @Test
    void searchHidesOthersPrivatePhoneAndUnauthorizedTag() {
        SearchService search = fixtureWithZhangsanPrivatePhoneAndOwnerOnlyTag();
        SearchPage lisi = search.search("Person", "13800000009", null, 1, 20, lisiUser);
        assertEquals(0, lisi.total());
        SearchPage tagged = search.search("Person", null, "owner-tag-id", 1, 20, lisiUser);
        assertEquals(0, tagged.total());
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

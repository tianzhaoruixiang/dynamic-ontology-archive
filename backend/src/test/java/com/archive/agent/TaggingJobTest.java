package com.archive.agent;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.tag.Tag;
import com.archive.tag.TagService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaggingJobTest {
    @Test
    void incrementalTaggingSkipsUnchangedAndAutoAppliesHighConfidence() {
        TaggingJob job = fixture();
        job.markChanged("https://archive.local/id/person/1");
        TaggingRun run = job.runOnce();
        assertEquals(1, run.processed());
        assertEquals(1, run.autoApplied());
        TaggingRun second = job.runOnce();
        assertEquals(0, second.processed());
    }

    private static TaggingJob fixture() {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.createAt(
            "https://archive.local/id/person/1",
            "Person",
            Map.of("https://schema.org/name", "张三"),
            admin);
        TagExpert expert = request -> """
            {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"张三"}]}
            """;
        return TaggingJob.inMemory(archives, tags, expert, admin, 0.90);
    }

    @Test
    void lowConfidenceGoesToReviewInsteadOfAutoApply() {
        Fixture fx = layeredFixture(request -> """
            {"tags":[{"name":"待确认","newTag":true,"confidence":0.40,"evidence":"弱依据"}]}
            """);
        fx.job.markChanged(fx.iri);
        TaggingRun run = fx.job.runOnce();
        assertEquals(1, run.processed());
        assertEquals(0, run.autoApplied());
        assertEquals(1, run.pendingReview());
        assertTrue(fx.tags.visibleTags(fx.iri, fx.admin).isEmpty());
        assertEquals(1, fx.job.listReviews().size());
    }

    @Test
    void autoCreatedTagVisibleOnlyToTaskIdentityOrAdmin() {
        Fixture fx = layeredFixture(request -> """
            {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"张三"}]}
            """);
        fx.job.markChanged(fx.iri);
        fx.job.runOnce();
        List<Tag> adminTags = fx.tags.visibleTags(fx.iri, fx.admin);
        assertEquals(1, adminTags.size());
        assertTrue(adminTags.get(0).auto());
        assertTrue(fx.tags.canSee(adminTags.get(0).id(), fx.admin));
        assertFalse(fx.tags.canSee(adminTags.get(0).id(), fx.lisi));
        assertTrue(fx.tags.visibleTags(fx.iri, fx.lisi).isEmpty());
    }

    @Test
    void manualDeleteOfAutoTagSuppressesRetagUntilHumanReapplies() {
        Fixture fx = layeredFixture(request -> """
            {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"张三"}]}
            """);
        fx.job.markChanged(fx.iri);
        fx.job.runOnce();
        Tag tag = fx.tags.visibleTags(fx.iri, fx.admin).get(0);
        fx.tags.untagArchive(fx.iri, tag.id(), "public", fx.admin);
        assertTrue(fx.tags.visibleTags(fx.iri, fx.admin).isEmpty());
        fx.job.markChanged(fx.iri);
        TaggingRun second = fx.job.runOnce();
        assertEquals(1, second.processed());
        assertEquals(0, second.autoApplied());
        assertTrue(fx.tags.visibleTags(fx.iri, fx.admin).isEmpty());
        fx.tags.tagArchive(fx.iri, tag.id(), "public", fx.admin);
        assertEquals(1, fx.tags.visibleTags(fx.iri, fx.admin).size());
        assertFalse(fx.tags.isSuppressed(fx.iri, tag.name(), "public", null));
    }

    @Test
    void publicTaggingReadsPublicLayerAndPrivateTaggingReadsOwnerPrivateLayer() {
        List<TagCall> calls = new ArrayList<>();
        Fixture fx = layeredFixture(call -> {
            calls.add(call);
            return """
                {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"layer"}]}
                """;
        });
        fx.archives.putPrivate(fx.iri, Map.of("https://schema.org/telephone", "13800000009"), fx.zhangsan);
        fx.job.markChanged(fx.iri);
        fx.job.runOnce();
        TagCall publicCall = calls.stream().filter(call -> "public".equals(call.layer())).findFirst().orElseThrow();
        TagCall privateCall = calls.stream().filter(call -> "private".equals(call.layer())).findFirst().orElseThrow();
        assertFalse(publicCall.properties().containsKey("https://schema.org/telephone"));
        assertEquals("张三", publicCall.properties().get("https://schema.org/name"));
        assertEquals("13800000009", privateCall.properties().get("https://schema.org/telephone"));
        assertEquals("张三", privateCall.properties().get("https://schema.org/name"));
        assertEquals(fx.zhangsan.userId(), privateCall.userId());
    }

    @Test
    void expertFailureDoesNotFallbackToLocalTagging() {
        AtomicInteger calls = new AtomicInteger();
        Fixture fx = layeredFixture(call -> {
            calls.incrementAndGet();
            throw new AgentExpertException("expert failed");
        });
        fx.job.markChanged(fx.iri);
        TaggingRun run = fx.job.runOnce();
        assertEquals("failed", run.status());
        assertEquals(0, run.autoApplied());
        assertEquals(1, calls.get());
        assertTrue(fx.tags.visibleTags(fx.iri, fx.admin).isEmpty());
        assertTrue(fx.job.changedSubjects().contains(fx.iri));
    }

    private static Fixture layeredFixture(TagExpert expert) {
        OntologyService ontology = OntologyService.loadDefault();
        ArchiveService archives = new ArchiveService(ontology);
        TagService tags = TagService.inMemory(archives);
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:import"));
        CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read"));
        String iri = "https://archive.local/id/person/1";
        archives.createAt(iri, "Person", Map.of("https://schema.org/name", "张三"), admin);
        TaggingJob job = TaggingJob.inMemory(archives, tags, expert, admin, 0.90);
        return new Fixture(job, archives, tags, iri, admin, zhangsan, lisi);
    }

    private record Fixture(
        TaggingJob job,
        ArchiveService archives,
        TagService tags,
        String iri,
        CurrentUser admin,
        CurrentUser zhangsan,
        CurrentUser lisi
    ) {
    }
}

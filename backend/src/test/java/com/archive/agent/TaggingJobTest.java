package com.archive.agent;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.tag.Tag;
import com.archive.tag.TagService;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaggingJobTest {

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

    private TaggingJob fixture() {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.createAt(
            "https://archive.local/id/person/1",
            "Person",
            Map.of("https://schema.org/name", "张三"),
            admin);
        TagExpert expert = request -> """
            {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"张三"}]}
            """;
        return TaggingJob.open(archives, tags, expert, admin, 0.90, 2, 10_000, hybrid.store);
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

    @Test
    void privateAutoTagsAreOwnedByLayerOwnerAndPublicAutoTagsByTaskIdentity() {
        Fixture fx = layeredFixture(request -> """
            {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"layer"}]}
            """);
        fx.archives.putPrivate(fx.iri, Map.of("https://schema.org/telephone", "13800000009"), fx.zhangsan);
        fx.job.markChanged(fx.iri);
        fx.job.runOnce();
        List<com.archive.tag.VisibleArchiveTag> zhangsanTags = fx.tags.visibleArchiveTags(fx.iri, fx.zhangsan);
        com.archive.tag.VisibleArchiveTag privateTag = zhangsanTags.stream()
            .filter(tag -> "private".equals(tag.layer()))
            .findFirst()
            .orElseThrow();
        assertEquals(fx.zhangsan.userId(), privateTag.ownerUserId());
        assertEquals(fx.zhangsan.userId(), privateTag.assignmentOwnerUserId());
        assertTrue(fx.tags.canSee(privateTag.id(), fx.zhangsan));
        List<com.archive.tag.VisibleArchiveTag> adminTags = fx.tags.visibleArchiveTags(fx.iri, fx.admin);
        com.archive.tag.VisibleArchiveTag publicTag = adminTags.stream()
            .filter(tag -> "public".equals(tag.layer()))
            .findFirst()
            .orElseThrow();
        assertEquals(fx.admin.userId(), publicTag.ownerUserId());
        assertTrue(publicTag.assignmentOwnerUserId() == null);
    }

    @Test
    void rejectingTagReviewSuppressesLaterAutoApplyUntilHumanRetags() {
        Fixture fx = layeredFixture(request -> """
            {"tags":[{"name":"待确认","newTag":true,"confidence":0.40,"evidence":"弱依据"}]}
            """);
        fx.job.markChanged(fx.iri);
        fx.job.runOnce();
        TagReview review = fx.job.listReviews().get(0);
        fx.job.reject(review.id(), fx.admin);
        assertTrue(fx.tags.isSuppressed(fx.iri, "待确认", "public", null));
        TagExpert high = request -> """
            {"tags":[{"name":"待确认","newTag":false,"confidence":0.95,"evidence":"再次出现"}]}
            """;
        TaggingJob retry = TaggingJob.open(fx.archives, fx.tags, high, fx.admin, 0.90, 2, 10_000, hybrid.store);
        retry.markChanged(fx.iri);
        TaggingRun second = retry.runOnce();
        assertEquals(0, second.autoApplied());
        assertTrue(fx.tags.visibleTags(fx.iri, fx.admin).isEmpty());
        Tag created = fx.tags.create("待确认", fx.admin);
        fx.tags.tagArchive(fx.iri, created.id(), "public", fx.admin);
        assertFalse(fx.tags.isSuppressed(fx.iri, "待确认", "public", null));
        assertEquals(1, fx.tags.visibleTags(fx.iri, fx.admin).size());
    }

    @Test
    void approvingSuppressedTagReviewLiftsSuppressionAndWritesTag() {
        Fixture fx = layeredFixture(request -> """
            {"tags":[{"name":"待确认","newTag":true,"confidence":0.40,"evidence":"弱依据"}]}
            """);
        fx.job.markChanged(fx.iri);
        fx.job.runOnce();
        TagReview review = fx.job.listReviews().get(0);
        fx.tags.suppress(fx.iri, "待确认", "public", null);
        assertTrue(fx.tags.isSuppressed(fx.iri, "待确认", "public", null));
        fx.job.approve(review.id(), fx.admin);
        assertFalse(fx.tags.isSuppressed(fx.iri, "待确认", "public", null));
        assertEquals(1, fx.tags.visibleTags(fx.iri, fx.admin).size());
        assertEquals("待确认", fx.tags.visibleTags(fx.iri, fx.admin).get(0).name());
        assertEquals("approved", fx.job.review(review.id()).status());
    }

    @Test
    void taggingRateLimitWaitsForWindow() {
        AtomicInteger calls = new AtomicInteger();
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.createAt("https://archive.local/id/person/1", "Person", Map.of("https://schema.org/name", "张三"), admin);
        archives.createAt("https://archive.local/id/person/2", "Person", Map.of("https://schema.org/name", "李四"), admin);
        TaggingJob job = TaggingJob.open(
            archives, tags, call -> {
                calls.incrementAndGet();
                return "{\"tags\":[]}";
            }, admin, 0.90, 1, 1, 200, hybrid.store);
        job.markChanged("https://archive.local/id/person/1");
        job.markChanged("https://archive.local/id/person/2");
        long started = System.currentTimeMillis();
        job.runOnce();
        long elapsed = System.currentTimeMillis() - started;
        assertEquals(2, calls.get());
        assertTrue(elapsed >= 180, "rate limit should wait for the window, elapsed=" + elapsed);
    }

    @Test
    void neverTaggedSubjectsEnterIncrementalSetOnStartupIncludingReloadedArchives() throws Exception {
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.createAt("https://archive.local/id/person/1", "Person", Map.of("https://schema.org/name", "张三"), admin);
        ArchiveService reloaded = ArchiveService.open(OntologyService.open(hybrid.store), hybrid.store);
        TagService reloadedTags = TagService.open(reloaded, hybrid.store);
        TaggingJob job = TaggingJob.open(
            reloaded, reloadedTags,
            call -> "{\"tags\":[{\"name\":\"重点关注\",\"newTag\":true,\"confidence\":0.95,\"evidence\":\"disk\"}]}",
            admin, 0.90, 2, 600, hybrid.store);
        job.seedNeverTaggedSubjects();
        assertTrue(job.changedSubjects().contains("https://archive.local/id/person/1"));
        TaggingRun run = job.runOnce();
        assertEquals(1, run.processed());
        TaggingJob second = TaggingJob.open(
            reloaded, reloadedTags, call -> "{\"tags\":[]}", admin, 0.90, 2, 600, hybrid.store);
        second.seedNeverTaggedSubjects();
        assertFalse(second.changedSubjects().contains("https://archive.local/id/person/1"));
        assertEquals(0, second.runOnce().processed());
    }

    @Test
    void publicTaggingAlwaysUsesConfiguredSystemTaskUserId() {
        List<TagCall> calls = new ArrayList<>();
        Fixture fx = layeredFixture(call -> {
            calls.add(call);
            return """
                {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"sys"}]}
                """;
        });
        CurrentUser trigger = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("agent:run", "archive:read"));
        fx.job.markChanged(fx.iri);
        fx.job.runOnce(trigger);
        TagCall publicCall = calls.stream().filter(call -> "public".equals(call.layer())).findFirst().orElseThrow();
        assertEquals(fx.admin.userId(), publicCall.userId());
    }

    @Test
    void reviewerCannotSeeAnotherUsersPrivateTagReview() {
        Fixture fx = layeredFixture(request -> """
            {"tags":[{"name":"待确认","newTag":true,"confidence":0.40,"evidence":"弱依据"}]}
            """);
        fx.archives.putPrivate(fx.iri, Map.of("https://schema.org/telephone", "13800000009"), fx.zhangsan);
        fx.job.markChanged(fx.iri);
        fx.job.runOnce();

        CurrentUser otherReviewer = new CurrentUser(
            3, "lisi", "李四", 10002, List.of("PM"), Set.of("tag:review", "archive:read"));
        List<TagReview> visibleToOther = fx.job.listReviews(otherReviewer);
        assertTrue(visibleToOther.stream().noneMatch(review ->
            "private".equals(review.layer()) && Long.valueOf(fx.zhangsan.userId()).equals(review.ownerUserId())));
        assertTrue(fx.job.listReviews(fx.zhangsan).stream().anyMatch(review ->
            "private".equals(review.layer()) && Long.valueOf(fx.zhangsan.userId()).equals(review.ownerUserId())));
        assertTrue(fx.job.listReviews(fx.admin).stream().anyMatch(review -> "private".equals(review.layer())));
    }

    @Test
    void visibleArchiveTagsExposeAssignmentLayerAndOwner() {
        Fixture fx = layeredFixture(request -> """
            {"tags":[{"name":"重点关注","newTag":true,"confidence":0.95,"evidence":"layer"}]}
            """);
        fx.archives.putPrivate(fx.iri, Map.of("https://schema.org/telephone", "13800000009"), fx.zhangsan);
        fx.job.markChanged(fx.iri);
        fx.job.runOnce();
        List<com.archive.tag.VisibleArchiveTag> adminTags = fx.tags.visibleArchiveTags(fx.iri, fx.admin);
        List<com.archive.tag.VisibleArchiveTag> ownerTags = fx.tags.visibleArchiveTags(fx.iri, fx.zhangsan);
        assertTrue(adminTags.stream().anyMatch(tag -> "public".equals(tag.layer())));
        assertTrue(ownerTags.stream().anyMatch(tag -> "private".equals(tag.layer())
            && Long.valueOf(fx.zhangsan.userId()).equals(tag.assignmentOwnerUserId())));
    }

    private Fixture layeredFixture(TagExpert expert) {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:import"));
        CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read"));
        String iri = "https://archive.local/id/person/1";
        archives.createAt(iri, "Person", Map.of("https://schema.org/name", "张三"), admin);
        TaggingJob job = TaggingJob.open(archives, tags, expert, admin, 0.90, 2, 10_000, hybrid.store);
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

package com.archive.analysis;

import com.archive.archive.ArchiveAuditRecord;
import com.archive.archive.ArchiveNotFoundException;
import com.archive.communication.CommunicationEvent;
import com.archive.communication.CommunicationService;
import com.archive.platform.CurrentUser;
import com.archive.relation.PersonRelation;
import com.archive.relation.RelationService;
import com.archive.store.HybridServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonAnalysisServiceTest {
    private HybridServices hybrid;
    private RelationService relations;
    private CommunicationService communications;
    private PersonAnalysisService analysis;
    private final CurrentUser owner = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());
    private final CurrentUser other = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of());
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @BeforeEach
    void open() {
        hybrid = HybridServices.open();
        relations = RelationService.open(hybrid.store, hybrid.archives, hybrid.ontology);
        communications = CommunicationService.open(hybrid.store, hybrid.archives, hybrid.ontology);
        analysis = new PersonAnalysisService(hybrid.archives, relations, communications, hybrid.ontology);
    }

    @AfterEach
    void close() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    @Test
    void ordinaryUserDoesNotSeeOthersPrivateRelationOrCommunication() {
        CurrentUser owner = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());
        CurrentUser other = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of());
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/priv", left, right, "associate", "private", 2L, 0.99, "b", false));
        communications.write(new CommunicationEvent(
            "evt-priv", left, right, "im", Instant.parse("2026-12-02T01:00:00Z"),
            "unknown", null, 12, "private", 2L, 0.99, "b"));

        PersonAnalysis visibleToOwner = analysis.analyze(left, owner, 1, 20);
        PersonAnalysis visibleToOther = analysis.analyze(left, other, 1, 20);
        assertEquals(1, visibleToOwner.relatedPersons().size());
        assertEquals(1, visibleToOwner.communications().total());
        assertEquals(0, visibleToOther.relatedPersons().size());
        assertEquals(0, visibleToOther.communications().total());
    }

    @Test
    void statsCountVisibleCallsByChannelHourAndPeer() {
        CurrentUser owner = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
        communications.write(new CommunicationEvent(
            "evt-pub", left, right, "call", Instant.parse("2026-12-02T01:00:00Z"),
            "outbound", 30, null, "public", null, 0.99, "b"));
        PersonAnalysis result = analysis.analyze(left, owner, 1, 20);
        assertEquals(1, result.stats().byChannel().get("call"));
        assertEquals(30, result.stats().callDurationSeconds());
        assertEquals(1, result.stats().topPeers().get(0).count());
        assertEquals(1, result.graph().edges().size());
    }

    @Test
    void invisiblePeerHidesRelationCommunicationGraphAndStats() {
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String hidden = hybrid.archives.ingestNew(
            "Person", Map.of("https://schema.org/name", "隐"), "private", owner);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/hidden", left, hidden, "colleague", "public", null, 0.99, "b", false));
        communications.write(new CommunicationEvent(
            "evt-hidden", left, hidden, "sms", Instant.parse("2026-12-02T02:00:00Z"),
            "inbound", null, 4, "public", null, 0.99, "b"));

        PersonAnalysis visibleToOwner = analysis.analyze(left, owner, 1, 20);
        PersonAnalysis visibleToOther = analysis.analyze(left, other, 1, 20);
        assertEquals(1, visibleToOwner.relatedPersons().size());
        assertEquals(1, visibleToOwner.communications().total());
        assertEquals(0, visibleToOther.relatedPersons().size());
        assertEquals(0, visibleToOther.communications().total());
        assertEquals(1, visibleToOther.graph().nodes().size());
        assertEquals(0, visibleToOther.graph().edges().size());
        assertEquals(0, visibleToOther.stats().byChannel().getOrDefault("sms", 0));
        assertTrue(visibleToOther.stats().topPeers().isEmpty());
    }

    @Test
    void adminSeesOthersPrivateRelationAndWritesAuditWhenDetailDidNotCoverOwner() {
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/admin-priv", left, right, "family", "private", 2L, 0.99, "b", false));
        communications.write(new CommunicationEvent(
            "evt-admin-priv", left, right, "email", Instant.parse("2026-12-02T03:00:00Z"),
            "outbound", null, 20, "private", 2L, 0.99, "b"));

        hybrid.archives.getVisible(left, admin);
        int auditsAfterDetail = hybrid.archives.auditRecords().size();

        PersonAnalysis result = analysis.analyze(left, admin, 1, 20);
        assertEquals(1, result.relatedPersons().size());
        assertEquals(1, result.communications().total());
        assertTrue(hybrid.archives.auditRecords().size() > auditsAfterDetail);
        ArchiveAuditRecord audit = hybrid.archives.auditRecords().get(hybrid.archives.auditRecords().size() - 1);
        assertEquals(1L, audit.operatorUserId());
        assertEquals(2L, audit.targetUserId());
        assertEquals(left, audit.subjectIri());
    }

    @Test
    void organizationReturnsEmptyAnalysis() {
        String org = hybrid.archives.create("Organization", Map.of("https://schema.org/name", "某研究所"), owner);
        PersonAnalysis result = analysis.analyze(org, owner, 1, 20);
        assertTrue(result.relatedPersons().isEmpty());
        assertTrue(result.graph().nodes().isEmpty());
        assertEquals(0, result.communications().total());
    }

    @Test
    void invisiblePersonThrowsNotFound() {
        String hidden = hybrid.archives.ingestNew(
            "Person", Map.of("https://schema.org/name", "仅私有"), "private", owner);
        assertThrows(ArchiveNotFoundException.class, () -> analysis.analyze(hidden, other, 1, 20));
    }

    @Test
    void superiorDirectionLabelsFollowCurrentPersonRole() {
        String boss = hybrid.archives.create("Person", Map.of("https://schema.org/name", "上级甲"), owner);
        String staff = hybrid.archives.create("Person", Map.of("https://schema.org/name", "下级乙"), owner);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/sup", boss, staff, "superior", "public", null, 0.99, "b", false));

        PersonAnalysis bossView = analysis.analyze(boss, owner, 1, 20);
        PersonAnalysis staffView = analysis.analyze(staff, owner, 1, 20);
        assertEquals("下级", bossView.relatedPersons().get(0).directionLabel());
        assertEquals("上级", staffView.relatedPersons().get(0).directionLabel());
        assertEquals("上下级", bossView.relatedPersons().get(0).typeLabel());
    }

    @Test
    void hourAndWeekdayUseServerLocalTimezoneMondayFirst() {
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
        Instant occurredAt = Instant.parse("2026-12-02T01:00:00Z");
        communications.write(new CommunicationEvent(
            "evt-time", left, right, "call", occurredAt, "outbound", 10, null, "public", null, 0.99, "b"));

        PersonAnalysis result = analysis.analyze(left, owner, 1, 20);
        ZonedDateTime local = occurredAt.atZone(ZoneId.systemDefault());
        assertEquals(24, result.stats().byHour().size());
        assertEquals(1, result.stats().byHour().get(local.getHour()));
        assertEquals(7, result.stats().byWeekday().size());
        int weekdayIndex = local.getDayOfWeek().getValue() - DayOfWeek.MONDAY.getValue();
        assertEquals(1, result.stats().byWeekday().get(weekdayIndex));
    }

    @Test
    void communicationsArePagedNewestFirstAndSizeIsCapped() {
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
        communications.write(new CommunicationEvent(
            "evt-old", left, right, "sms", Instant.parse("2026-12-01T01:00:00Z"),
            "inbound", null, 3, "public", null, 0.99, "b"));
        communications.write(new CommunicationEvent(
            "evt-new", left, right, "im", Instant.parse("2026-12-03T01:00:00Z"),
            "unknown", null, 8, "public", null, 0.99, "b"));

        PersonAnalysis page = analysis.analyze(left, owner, 1, 1);
        assertEquals(2, page.communications().total());
        assertEquals(1, page.communications().items().size());
        assertEquals("evt-new", page.communications().items().get(0).id());
        assertEquals(1, page.communications().page());
        assertEquals(1, page.communications().size());

        PersonAnalysis capped = analysis.analyze(left, owner, 1, 500);
        assertEquals(100, capped.communications().size());
    }

    @Test
    void communicationOnlyPeerGetsCommunicationGraphEdge() {
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
        communications.write(new CommunicationEvent(
            "evt-im-1", left, right, "im", Instant.parse("2026-12-02T01:00:00Z"),
            "unknown", null, 1, "public", null, 0.99, "b"));
        communications.write(new CommunicationEvent(
            "evt-im-2", left, right, "im", Instant.parse("2026-12-02T02:00:00Z"),
            "unknown", null, 1, "public", null, 0.99, "b"));
        communications.write(new CommunicationEvent(
            "evt-sms", left, right, "sms", Instant.parse("2026-12-02T03:00:00Z"),
            "inbound", null, 1, "public", null, 0.99, "b"));

        PersonAnalysis result = analysis.analyze(left, owner, 1, 20);
        assertEquals(1, result.graph().edges().size());
        assertEquals("communication", result.graph().edges().get(0).kind());
        assertEquals("im", result.graph().edges().get(0).channel());
        assertEquals(2, result.graph().nodes().size());
        assertTrue(result.graph().nodes().stream().anyMatch(PersonAnalysis.GraphNode::center));
        assertFalse(result.relatedPersons().stream().anyMatch(item -> right.equals(item.iri())));
    }

    @Test
    void peerAnalysisListFlipsInboundAndOutbound() {
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
        communications.write(new CommunicationEvent(
            "evt-dir", left, right, "call", Instant.parse("2026-12-02T01:00:00Z"),
            "outbound", 10, null, "public", null, 0.99, "b"));

        PersonAnalysis subjectView = analysis.analyze(left, owner, 1, 20);
        PersonAnalysis peerView = analysis.analyze(right, owner, 1, 20);
        assertEquals("outbound", subjectView.communications().items().get(0).direction());
        assertEquals("inbound", peerView.communications().items().get(0).direction());
    }

    @Test
    void relatedPersonIncludesNameTypeAndLayer() {
        String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
        String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/col", left, right, "colleague", "public", null, 0.99, "b", false));

        PersonAnalysis result = analysis.analyze(left, owner, 1, 20);
        PersonAnalysis.RelatedPerson related = result.relatedPersons().get(0);
        assertEquals(right, related.iri());
        assertEquals("乙", related.name());
        assertEquals("colleague", related.type());
        assertEquals("同事", related.typeLabel());
        assertEquals("", related.directionLabel());
        assertEquals("public", related.layer());
        assertEquals("relation", result.graph().edges().get(0).kind());
    }
}

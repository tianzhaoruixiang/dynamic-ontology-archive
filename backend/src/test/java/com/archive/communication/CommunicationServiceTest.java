package com.archive.communication;

import com.archive.platform.CurrentUser;
import com.archive.store.HybridServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CommunicationServiceTest {
    private HybridServices hybrid;
    private CommunicationService communications;
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());

    @BeforeEach
    void open() {
        hybrid = HybridServices.open();
        communications = CommunicationService.open(hybrid.store, hybrid.archives, hybrid.ontology);
    }

    @AfterEach
    void close() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    @Test
    void eventIsVisibleFromBothSubjectAndPeer() {
        String subject = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String peer = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        communications.write(new CommunicationEvent(
            "evt-1", subject, peer, "call", Instant.parse("2026-12-01T02:15:00Z"),
            "outbound", 42, null, "public", null, 0.97, "batch-1"));

        assertEquals(1, communications.listByPerson(subject).size());
        assertEquals(1, communications.listByPerson(peer).size());
        assertEquals("call", communications.listByPerson(peer).get(0).channel());
        assertEquals(subject, communications.listByPerson(peer).get(0).subjectIri());
    }

    @Test
    void listByPersonReturnsNewestFirst() {
        String subject = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String peer = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        communications.write(new CommunicationEvent(
            "evt-old", subject, peer, "sms", Instant.parse("2026-12-01T01:00:00Z"),
            "inbound", null, 12, "public", null, 0.9, "batch-1"));
        communications.write(new CommunicationEvent(
            "evt-new", subject, peer, "im", Instant.parse("2026-12-01T03:00:00Z"),
            "unknown", null, 8, "public", null, 0.91, "batch-1"));

        List<CommunicationEvent> events = communications.listByPerson(subject);
        assertEquals(2, events.size());
        assertEquals("evt-new", events.get(0).id());
        assertEquals("evt-old", events.get(1).id());
    }

    @Test
    void writeRejectsUnknownChannelMissingTimeOrInvalidDirection() {
        String subject = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String peer = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        assertThrows(IllegalArgumentException.class, () -> communications.write(new CommunicationEvent(
            "evt-bad-channel", subject, peer, "fax", Instant.parse("2026-12-01T02:15:00Z"),
            "outbound", 42, null, "public", null, 0.9, "batch-1")));
        assertThrows(IllegalArgumentException.class, () -> communications.write(new CommunicationEvent(
            "evt-no-time", subject, peer, "call", null,
            "outbound", 42, null, "public", null, 0.9, "batch-1")));
        assertThrows(IllegalArgumentException.class, () -> communications.write(new CommunicationEvent(
            "evt-bad-direction", subject, peer, "call", Instant.parse("2026-12-01T02:15:00Z"),
            "sideways", 42, null, "public", null, 0.9, "batch-1")));
        assertEquals(0, communications.listByPerson(subject).size());
    }

    @Test
    void writeRejectsMissingOrNonPersonEndpoints() {
        String person = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String org = hybrid.archives.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);
        assertThrows(IllegalArgumentException.class, () -> communications.write(new CommunicationEvent(
            "evt-missing", person, "https://archive.local/id/person/missing", "email",
            Instant.parse("2026-12-01T02:15:00Z"), "inbound", null, 20, "public", null, 0.9, "batch-1")));
        assertThrows(IllegalArgumentException.class, () -> communications.write(new CommunicationEvent(
            "evt-org", person, org, "email", Instant.parse("2026-12-01T02:15:00Z"),
            "inbound", null, 20, "public", null, 0.9, "batch-1")));
        assertEquals(0, communications.listByPerson(person).size());
    }

    @Test
    void listByPersonNullDoesNotThrow() {
        assertEquals(List.of(), communications.listByPerson(null));
    }
}

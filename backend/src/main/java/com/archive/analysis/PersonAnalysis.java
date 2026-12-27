package com.archive.analysis;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record PersonAnalysis(
        List<RelatedPerson> relatedPersons,
        Graph graph,
        Communications communications,
        Stats stats,
        String statsError) {

    public record RelatedPerson(
            String iri,
            String name,
            String type,
            String typeLabel,
            String directionLabel,
            String layer) {
    }

    public record Graph(List<GraphNode> nodes, List<GraphEdge> edges) {
    }

    public record GraphNode(String iri, String label, boolean center) {
    }

    public record GraphEdge(String from, String to, String label, String kind, String channel) {
    }

    public record Communications(List<CommunicationItem> items, int total, int page, int size) {
    }

    public record CommunicationItem(
            String id,
            String peerIri,
            String peerName,
            String channel,
            Instant occurredAt,
            String direction,
            Integer durationSeconds,
            Integer size,
            String layer) {
    }

    public record Stats(
            Map<String, Integer> byChannel,
            int callDurationSeconds,
            List<Integer> byHour,
            List<Integer> byWeekday,
            List<TopPeer> topPeers) {
    }

    public record TopPeer(String iri, String name, int count) {
    }

    public static PersonAnalysis empty(int page, int size) {
        return new PersonAnalysis(
            List.of(),
            new Graph(List.of(), List.of()),
            new Communications(List.of(), 0, page, size),
            new Stats(emptyChannels(), 0, zeros(24), zeros(7), List.of()),
            null);
    }

    static Map<String, Integer> emptyChannels() {
        return Map.of("call", 0, "sms", 0, "email", 0, "im", 0);
    }

    static List<Integer> zeros(int length) {
        return java.util.Collections.nCopies(length, 0);
    }
}

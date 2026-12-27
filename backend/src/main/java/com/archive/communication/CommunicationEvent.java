package com.archive.communication;

import java.time.Instant;

public record CommunicationEvent(
        String id,
        String subjectIri,
        String peerIri,
        String channel,
        Instant occurredAt,
        String direction,
        Integer durationSeconds,
        Integer size,
        String layer,
        Long ownerUserId,
        double confidence,
        String sourceBatchId) {
}

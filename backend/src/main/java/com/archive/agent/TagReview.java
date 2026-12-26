package com.archive.agent;

import java.time.Instant;

public record TagReview(
    String id,
    String archiveIri,
    String tagName,
    String layer,
    Long ownerUserId,
    double confidence,
    String evidence,
    boolean newTag,
    String status,
    Instant createdAt
) {
}

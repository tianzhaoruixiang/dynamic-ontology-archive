package com.archive.extract;

import java.time.Instant;

public record BatchTask(
    String batchId,
    String status,
    int total,
    int success,
    int failed,
    int pendingReview,
    String layer,
    String kind,
    String filename,
    Instant createdAt,
    String error
) {
}

package com.archive.extract;

import java.time.Instant;
import java.util.Map;

public record ExtractReview(
    String id,
    String batchId,
    String taskId,
    String type,
    String layer,
    long ownerUserId,
    String status,
    String reason,
    String rejectReason,
    Map<String, Object> candidate,
    Instant createdAt,
    Instant decidedAt
) {
}

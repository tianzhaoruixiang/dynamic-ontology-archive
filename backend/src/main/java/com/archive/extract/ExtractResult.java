package com.archive.extract;

public record ExtractResult(
    String batchId,
    String status,
    int ingested,
    int pendingReview,
    int failed,
    int total
) {
}

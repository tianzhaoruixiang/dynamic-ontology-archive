package com.archive.extract;

public record BatchProgress(
    String batchId,
    String status,
    int total,
    int success,
    int failed,
    int pendingReview,
    String error
) {
}

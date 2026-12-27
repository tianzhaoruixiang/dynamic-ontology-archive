package com.archive.export;

public record ExportJobView(
    String jobId,
    String status,
    int total,
    String error
) {
}

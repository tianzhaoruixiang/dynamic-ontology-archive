package com.archive.archive;

import java.time.Instant;

public record ArchiveAuditRecord(
    long operatorUserId,
    long targetUserId,
    String subjectIri,
    Instant time
) {
}

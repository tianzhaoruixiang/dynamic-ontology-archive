package com.archive.store;

import com.archive.archive.ArchiveAuditRecord;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class PostgresAuditRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public PostgresAuditRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void replaceArchiveAudits(List<ArchiveAuditRecord> audits) {
        jdbc.update("DELETE FROM archive_audit WHERE kind = ?", "archive");
        if (audits == null) {
            return;
        }
        for (ArchiveAuditRecord audit : audits) {
            insert("archive", audit.operatorUserId(), audit.targetUserId(), audit.subjectIri(), audit.time(), null);
        }
    }

    public List<ArchiveAuditRecord> loadArchiveAudits() {
        return jdbc.query(
            "SELECT operator_user_id, target_user_id, subject_iri, created_at FROM archive_audit WHERE kind = ? ORDER BY created_at, id",
            (rs, rowNum) -> new ArchiveAuditRecord(
                rs.getLong("operator_user_id"),
                rs.getLong("target_user_id"),
                rs.getString("subject_iri"),
                rs.getTimestamp("created_at").toInstant()),
            "archive");
    }

    public void insert(String kind, long operatorUserId, Long targetUserId, String subjectIri, Instant time, Object payload) {
        String json = null;
        if (payload != null) {
            try {
                json = mapper.writeValueAsString(payload);
            } catch (Exception ex) {
                json = String.valueOf(payload);
            }
        }
        jdbc.update(
            "INSERT INTO archive_audit(id, kind, operator_user_id, target_user_id, subject_iri, created_at, payload) VALUES (?,?,?,?,?,?,?::jsonb)",
            UUID.randomUUID().toString(),
            kind,
            operatorUserId,
            targetUserId,
            subjectIri,
            Timestamp.from(time == null ? Instant.now() : time),
            json);
    }

    public List<String> kinds() {
        return new ArrayList<>(jdbc.query("SELECT DISTINCT kind FROM archive_audit", (rs, rowNum) -> rs.getString(1)));
    }
}

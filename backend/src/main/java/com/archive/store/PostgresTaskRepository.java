package com.archive.store;

import org.springframework.jdbc.core.JdbcTemplate;

public class PostgresTaskRepository {
    private final JdbcTemplate jdbc;

    public PostgresTaskRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void saveSnapshot(String id, String status, String json) {
        jdbc.update("DELETE FROM archive_extract_batch WHERE id = ?", id);
        jdbc.update(
            "INSERT INTO archive_extract_batch(id, owner_user_id, layer, status, payload) VALUES (?,?,?,?,?::jsonb)",
            id, 0L, "snapshot", status, json);
    }

    public String loadSnapshot(String id) {
        return jdbc.query(
            "SELECT payload::text FROM archive_extract_batch WHERE id = ?",
            rs -> rs.next() ? rs.getString(1) : null,
            id);
    }

    public void saveExportJob(String id, long ownerUserId, String status, String json) {
        jdbc.update("DELETE FROM archive_export_job WHERE id = ?", id);
        jdbc.update(
            "INSERT INTO archive_export_job(id, owner_user_id, status, payload) VALUES (?,?,?,?::jsonb)",
            id, ownerUserId, status, json);
    }

    public void saveTaggingRun(String id, String status, String json) {
        jdbc.update("DELETE FROM archive_tagging_run WHERE id = ?", id);
        jdbc.update(
            "INSERT INTO archive_tagging_run(id, status, payload) VALUES (?,?,?::jsonb)",
            id, status, json);
    }

    public String loadTaggingRun(String id) {
        return jdbc.query(
            "SELECT payload::text FROM archive_tagging_run WHERE id = ?",
            rs -> rs.next() ? rs.getString(1) : null,
            id);
    }

    public java.util.List<String> loadExportJobs() {
        return jdbc.query(
            "SELECT payload::text FROM archive_export_job ORDER BY id",
            (rs, rowNum) -> rs.getString(1));
    }

    public void saveSourceDocument(
            String id, String batchId, long ownerUserId, String objectKey, String sha256, String contentType) {
        jdbc.update("DELETE FROM archive_source_document WHERE id = ?", id);
        jdbc.update(
            "INSERT INTO archive_source_document(id, batch_id, owner_user_id, object_key, sha256, content_type) VALUES (?,?,?,?,?,?)",
            id, batchId, ownerUserId, objectKey, sha256, contentType);
    }
}

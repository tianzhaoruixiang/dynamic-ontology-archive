package com.archive.store;

import com.archive.communication.CommunicationEvent;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.List;

public class PostgresCommunicationRepository {
    private final JdbcTemplate jdbc;

    public PostgresCommunicationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(CommunicationEvent event) {
        jdbc.update(
            """
            INSERT INTO archive_communication_event(
              id, subject_iri, peer_iri, channel, occurred_at, direction,
              duration_seconds, size, layer, owner_user_id, confidence, source_batch_id)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """,
            event.id(),
            event.subjectIri(),
            event.peerIri(),
            event.channel(),
            Timestamp.from(event.occurredAt()),
            event.direction(),
            event.durationSeconds(),
            event.size(),
            event.layer(),
            event.ownerUserId(),
            event.confidence(),
            event.sourceBatchId());
    }

    public void delete(String id) {
        if (id == null || id.isBlank()) {
            return;
        }
        jdbc.update("DELETE FROM archive_communication_event WHERE id = ?", id);
    }

    public List<CommunicationEvent> listByPerson(String personIri) {
        if (personIri == null) {
            return List.of();
        }
        return jdbc.query(
            """
            SELECT id, subject_iri, peer_iri, channel, occurred_at, direction,
                   duration_seconds, size, layer, owner_user_id, confidence, source_batch_id
            FROM archive_communication_event
            WHERE subject_iri = ? OR peer_iri = ?
            ORDER BY occurred_at DESC
            """,
            (rs, rowNum) -> new CommunicationEvent(
                rs.getString("id"),
                rs.getString("subject_iri"),
                rs.getString("peer_iri"),
                rs.getString("channel"),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getString("direction"),
                (Integer) rs.getObject("duration_seconds"),
                (Integer) rs.getObject("size"),
                rs.getString("layer"),
                (Long) rs.getObject("owner_user_id"),
                rs.getDouble("confidence"),
                rs.getString("source_batch_id")),
            personIri,
            personIri);
    }
}

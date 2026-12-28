package com.archive.store;

import com.archive.tag.Tag;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class PostgresTagRepository {
    private final JdbcTemplate jdbc;

    public PostgresTagRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void replaceAll(
            List<Tag> tags,
            List<GrantRow> grants,
            List<AssignmentRow> assignments,
            List<SuppressionRow> suppressions) {
        jdbc.update("DELETE FROM archive_tag_grant");
        jdbc.update("DELETE FROM archive_tag_assignment");
        jdbc.update("DELETE FROM archive_tag_suppression");
        jdbc.update("DELETE FROM archive_tag");
        for (Tag tag : tags) {
            jdbc.update(
                "INSERT INTO archive_tag(id, name, owner_user_id, auto) VALUES (?,?,?,?)",
                tag.id(), tag.name(), tag.ownerUserId(), tag.auto());
        }
        for (GrantRow grant : grants) {
            jdbc.update(
                "INSERT INTO archive_tag_grant(tag_id, principal_type, principal_id) VALUES (?,?,?)",
                grant.tagId(), grant.principalType(), grant.principalId());
        }
        List<Object[]> assignmentRows = new ArrayList<>();
        for (AssignmentRow assignment : assignments) {
            assignmentRows.add(new Object[] {
                assignment.archiveIri(),
                assignment.tagId(),
                assignment.layer(),
                assignment.ownerUserId() == null ? 0L : assignment.ownerUserId(),
                assignment.assignedBy()});
        }
        if (!assignmentRows.isEmpty()) {
            jdbc.batchUpdate(
                "INSERT INTO archive_tag_assignment(archive_iri, tag_id, layer, owner_user_id, assigned_by) VALUES (?,?,?,?,?)",
                assignmentRows);
        }
        for (SuppressionRow suppression : suppressions) {
            jdbc.update(
                "INSERT INTO archive_tag_suppression(archive_iri, tag_id, layer, owner_user_id) VALUES (?,?,?,?)",
                suppression.archiveIri(),
                suppression.tagId(),
                suppression.layer(),
                suppression.ownerUserId() == null ? 0L : suppression.ownerUserId());
        }
    }

    public List<Tag> loadTags() {
        return jdbc.query(
            "SELECT id, name, owner_user_id, auto FROM archive_tag",
            (rs, rowNum) -> new Tag(
                rs.getString("id"),
                rs.getString("name"),
                rs.getLong("owner_user_id"),
                rs.getBoolean("auto")));
    }

    public List<GrantRow> loadGrants() {
        return jdbc.query(
            "SELECT tag_id, principal_type, principal_id FROM archive_tag_grant",
            (rs, rowNum) -> new GrantRow(
                rs.getString("tag_id"),
                rs.getString("principal_type"),
                rs.getString("principal_id")));
    }

    public List<AssignmentRow> loadAssignments() {
        return jdbc.query(
            "SELECT archive_iri, tag_id, layer, owner_user_id, assigned_by FROM archive_tag_assignment",
            (rs, rowNum) -> {
                long owner = rs.getLong("owner_user_id");
                return new AssignmentRow(
                    rs.getString("archive_iri"),
                    rs.getString("tag_id"),
                    rs.getString("layer"),
                    owner == 0L ? null : owner,
                    rs.getLong("assigned_by"));
            });
    }

    public List<SuppressionRow> loadSuppressions() {
        return jdbc.query(
            "SELECT archive_iri, tag_id, layer, owner_user_id FROM archive_tag_suppression",
            (rs, rowNum) -> {
                long owner = rs.getLong("owner_user_id");
                return new SuppressionRow(
                    rs.getString("archive_iri"),
                    rs.getString("tag_id"),
                    rs.getString("layer"),
                    owner == 0L ? null : owner);
            });
    }

    public Map<String, List<AssignmentRow>> assignmentsByArchive() {
        Map<String, List<AssignmentRow>> grouped = new LinkedHashMap<>();
        for (AssignmentRow row : loadAssignments()) {
            grouped.computeIfAbsent(row.archiveIri(), key -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    public record GrantRow(String tagId, String principalType, String principalId) {
    }

    public record AssignmentRow(String archiveIri, String tagId, String layer, Long ownerUserId, long assignedBy) {
    }

    public record SuppressionRow(String archiveIri, String tagId, String layer, Long ownerUserId) {
    }
}

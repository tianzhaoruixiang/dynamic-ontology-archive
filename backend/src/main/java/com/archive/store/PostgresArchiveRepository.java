package com.archive.store;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class PostgresArchiveRepository {
    public static final List<String> PERSON_KEYS = List.of(
        "https://schema.org/identifier", "https://schema.org/email", "https://schema.org/telephone");
    public static final List<String> ORG_KEYS = List.of(
        "https://schema.org/leiCode", "https://schema.org/taxID", "https://schema.org/duns",
        "https://schema.org/identifier");

    private final JdbcTemplate jdbc;

    public PostgresArchiveRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(SubjectRow subject, List<FactAlign> facts) {
        jdbc.update(
            """
            INSERT INTO archive_subject(iri, subject_type, display_name, created_by) VALUES (?,?,?,?)
            ON CONFLICT (iri) DO UPDATE SET
              subject_type = EXCLUDED.subject_type,
              display_name = EXCLUDED.display_name,
              created_by = EXCLUDED.created_by,
              updated_at = NOW()
            """,
            subject.iri(), subject.type(), subject.displayName(), subject.createdBy());
        jdbc.update("DELETE FROM archive_alignment_key WHERE iri = ?", subject.iri());
        jdbc.update("DELETE FROM archive_private_owner WHERE iri = ?", subject.iri());
        writeFacts(subject, facts == null ? List.of() : facts);
    }

    public void upsertBatch(List<SubjectRow> subjects, Map<String, List<FactAlign>> factsByIri) {
        if (subjects.isEmpty()) {
            return;
        }
        List<Object[]> subjectRows = new ArrayList<>();
        List<Object[]> iris = new ArrayList<>();
        List<Object[]> keyRows = new ArrayList<>();
        List<Object[]> ownerRows = new ArrayList<>();
        for (SubjectRow subject : subjects) {
            subjectRows.add(new Object[] {subject.iri(), subject.type(), subject.displayName(), subject.createdBy()});
            iris.add(new Object[] {subject.iri()});
            Set<Long> owners = new LinkedHashSet<>();
            Set<String> insertedKeys = new LinkedHashSet<>();
            List<String> keys = "Organization".equals(subject.type()) ? ORG_KEYS : PERSON_KEYS;
            for (FactAlign fact : factsByIri.getOrDefault(subject.iri(), List.of())) {
                if ("private".equals(fact.layer()) && fact.ownerUserId() != null) {
                    owners.add(fact.ownerUserId());
                }
                if (keys.contains(fact.propertyIri())) {
                    for (String value : valuesOf(fact.value())) {
                        if (insertedKeys.add(fact.propertyIri() + "\0" + value)) {
                            keyRows.add(new Object[] {subject.type(), fact.propertyIri(), value, subject.iri()});
                        }
                    }
                }
            }
            for (Long owner : owners) {
                ownerRows.add(new Object[] {subject.iri(), owner});
            }
        }
        jdbc.batchUpdate(
            """
            INSERT INTO archive_subject(iri, subject_type, display_name, created_by) VALUES (?,?,?,?)
            ON CONFLICT (iri) DO UPDATE SET
              subject_type = EXCLUDED.subject_type,
              display_name = EXCLUDED.display_name,
              created_by = EXCLUDED.created_by,
              updated_at = NOW()
            """, subjectRows);
        jdbc.batchUpdate("DELETE FROM archive_alignment_key WHERE iri = ?", iris);
        jdbc.batchUpdate("DELETE FROM archive_private_owner WHERE iri = ?", iris);
        if (!keyRows.isEmpty()) {
            jdbc.batchUpdate(
                "INSERT INTO archive_alignment_key(subject_type, key_iri, key_value, iri) VALUES (?,?,?,?)", keyRows);
        }
        if (!ownerRows.isEmpty()) {
            jdbc.batchUpdate("INSERT INTO archive_private_owner(iri, owner_user_id) VALUES (?,?)", ownerRows);
        }
    }

    public void delete(String iri) {
        jdbc.update("DELETE FROM archive_alignment_key WHERE iri = ?", iri);
        jdbc.update("DELETE FROM archive_private_owner WHERE iri = ?", iri);
        jdbc.update("DELETE FROM archive_subject WHERE iri = ?", iri);
    }

    public void replaceAll(List<SubjectRow> subjects, Map<String, List<FactAlign>> factsByIri) {
        jdbc.update("DELETE FROM archive_alignment_key");
        jdbc.update("DELETE FROM archive_private_owner");
        jdbc.update("DELETE FROM archive_subject");
        for (SubjectRow subject : subjects) {
            upsert(subject, factsByIri.getOrDefault(subject.iri(), List.of()));
        }
    }

    private void writeFacts(SubjectRow subject, List<FactAlign> facts) {
        Set<Long> owners = new LinkedHashSet<>();
        List<String> keys = "Organization".equals(subject.type()) ? ORG_KEYS : PERSON_KEYS;
        Set<String> insertedKeys = new LinkedHashSet<>();
        for (FactAlign fact : facts) {
            if ("private".equals(fact.layer()) && fact.ownerUserId() != null) {
                owners.add(fact.ownerUserId());
            }
            if (keys.contains(fact.propertyIri())) {
                for (String value : valuesOf(fact.value())) {
                    String dedupe = fact.propertyIri() + "\0" + value;
                    if (!insertedKeys.add(dedupe)) {
                        continue;
                    }
                    jdbc.update(
                        "INSERT INTO archive_alignment_key(subject_type, key_iri, key_value, iri) VALUES (?,?,?,?)",
                        subject.type(), fact.propertyIri(), value, subject.iri());
                }
            }
        }
        for (Long owner : owners) {
            jdbc.update(
                "INSERT INTO archive_private_owner(iri, owner_user_id) VALUES (?,?)",
                subject.iri(), owner);
        }
    }

    public List<SubjectRow> loadSubjects() {
        return jdbc.query(
            "SELECT iri, subject_type, display_name, created_by FROM archive_subject ORDER BY iri",
            (rs, rowNum) -> new SubjectRow(
                rs.getString("iri"),
                rs.getString("subject_type"),
                rs.getString("display_name"),
                rs.getLong("created_by")));
    }

    public List<String> listIrisByType(String type) {
        return jdbc.query(
            "SELECT iri FROM archive_subject WHERE subject_type = ? ORDER BY iri",
            (rs, rowNum) -> rs.getString("iri"),
            type);
    }

    public List<String> findIrisByDisplayNamePrefix(String type, String prefix) {
        String needle = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        return jdbc.query(
            "SELECT iri FROM archive_subject WHERE subject_type = ? AND LOWER(display_name) LIKE ? ORDER BY iri",
            (rs, rowNum) -> rs.getString("iri"),
            type, "%" + needle + "%");
    }

    public List<String> findIrisByAlignmentPrefix(String type, String prefix) {
        String needle = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        return jdbc.query(
            "SELECT DISTINCT iri FROM archive_alignment_key WHERE subject_type = ? AND key_value LIKE ? ORDER BY iri",
            (rs, rowNum) -> rs.getString("iri"),
            type, "%" + needle + "%");
    }

    public List<String> findIrisByAlignment(String type, String keyIri, String keyValue) {
        String needle = keyValue == null ? "" : keyValue.trim().toLowerCase(Locale.ROOT);
        return jdbc.query(
            "SELECT DISTINCT iri FROM archive_alignment_key WHERE subject_type = ? AND key_iri = ? AND key_value = ? ORDER BY iri",
            (rs, rowNum) -> rs.getString("iri"),
            type, keyIri, needle);
    }

    public int subjectCount() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class);
        return count == null ? 0 : count;
    }

    private static List<String> valuesOf(Object value) {
        List<String> values = new ArrayList<>();
        if (value instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                String normalized = normalize(item);
                if (!normalized.isEmpty()) {
                    values.add(normalized);
                }
            }
            return values;
        }
        String normalized = normalize(value);
        if (!normalized.isEmpty()) {
            values.add(normalized);
        }
        return values;
    }

    private static String normalize(Object value) {
        return value == null ? "" : String.valueOf(value).trim().toLowerCase(Locale.ROOT);
    }

    public record SubjectRow(String iri, String type, String displayName, long createdBy) {
    }

    public record FactAlign(String propertyIri, Object value, String layer, Long ownerUserId) {
    }
}

package com.archive.store;

import com.archive.archive.ArchiveAuditRecord;
import com.archive.archive.ArchiveFact;
import com.archive.tag.Tag;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class JsonToHybridMigrator {
    public static final String MIGRATION_ID = "json-import-v1";

    private JsonToHybridMigrator() {
    }

    public static void migrateIfNeeded(HybridStore store, Path dataDir) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        if (alreadyMigrated(store)) {
            return;
        }
        if (dataDir == null || !Files.isDirectory(dataDir) || !hasLegacyFiles(dataDir)) {
            return;
        }
        Integer subjects = store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class);
        if (subjects != null && subjects > 0) {
            return;
        }
        try {
            importOntology(store, dataDir);
            importArchives(store, dataDir);
            importTags(store, dataDir);
            importExtract(store, dataDir);
            store.jdbc().update("INSERT INTO archive_schema_migration(id) VALUES (?)", MIGRATION_ID);
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("failed to import legacy JSON store: " + ex.getMessage(), ex);
        }
    }

    private static boolean alreadyMigrated(HybridStore store) {
        Integer count = store.jdbc().queryForObject(
            "SELECT COUNT(*) FROM archive_schema_migration WHERE id = ?", Integer.class, MIGRATION_ID);
        return count != null && count > 0;
    }

    private static boolean hasLegacyFiles(Path dataDir) {
        return Files.isRegularFile(dataDir.resolve("archives.json"))
            || Files.isRegularFile(dataDir.resolve("tags.json"))
            || Files.isRegularFile(dataDir.resolve("extract.json"))
            || Files.isDirectory(dataDir.resolve("ontology"));
    }

    private static void importOntology(HybridStore store, Path dataDir) throws Exception {
        Path ontologyDir = dataDir.resolve("ontology");
        if (!Files.isDirectory(ontologyDir)) {
            return;
        }
        Path currentFile = ontologyDir.resolve("current.txt");
        Path publishedFile = ontologyDir.resolve("published.ttl");
        String version = "1";
        Path snapshotTtl = publishedFile;
        if (Files.isRegularFile(currentFile)) {
            version = Files.readString(currentFile).trim();
            Path versioned = ontologyDir.resolve("snapshots").resolve(version).resolve("published.ttl");
            if (Files.isRegularFile(versioned)) {
                snapshotTtl = versioned;
            }
        } else if (Files.isRegularFile(ontologyDir.resolve("version.txt"))) {
            String stored = Files.readString(ontologyDir.resolve("version.txt")).trim();
            if (!stored.isBlank()) {
                version = stored;
            }
        }
        if (!Files.isRegularFile(snapshotTtl)) {
            return;
        }
        Model model = ModelFactory.createDefaultModel();
        RDFDataMgr.read(model, snapshotTtl.toUri().toString(), Lang.TURTLE);
        new Tdb2OntologyStore(store.dataset()).publish(model, version);
    }

    private static void importArchives(HybridStore store, Path dataDir) throws Exception {
        Path file = dataDir.resolve("archives.json");
        if (!Files.isRegularFile(file)) {
            return;
        }
        ObjectMapper mapper = new ObjectMapper();
        JsonNode root = mapper.readTree(file.toFile());
        Tdb2FactStore factStore = new Tdb2FactStore(store.dataset());
        PostgresArchiveRepository archives = new PostgresArchiveRepository(store.jdbc());
        PostgresAuditRepository audits = new PostgresAuditRepository(store.jdbc());
        List<PostgresArchiveRepository.SubjectRow> subjects = new ArrayList<>();
        Map<String, List<ArchiveFact>> factsByIri = new LinkedHashMap<>();
        Map<String, List<PostgresArchiveRepository.FactAlign>> aligns = new LinkedHashMap<>();
        if (root.path("subjects").isArray()) {
            for (JsonNode subject : root.path("subjects")) {
                String iri = subject.path("iri").asText();
                subjects.add(new PostgresArchiveRepository.SubjectRow(
                    iri,
                    subject.path("type").asText(),
                    subject.path("displayName").asText(""),
                    subject.path("createdBy").asLong()));
            }
        }
        JsonNode facts = root.path("facts");
        if (facts.isObject()) {
            facts.fields().forEachRemaining(entry -> {
                List<ArchiveFact> list = new ArrayList<>();
                List<PostgresArchiveRepository.FactAlign> align = new ArrayList<>();
                for (JsonNode fact : entry.getValue()) {
                    Object value = mapper.convertValue(fact.get("value"), Object.class);
                    String layer = fact.path("layer").asText("public");
                    Long owner = fact.path("ownerUserId").isNull() || fact.path("ownerUserId").isMissingNode()
                        ? null : fact.path("ownerUserId").asLong();
                    list.add(new ArchiveFact(fact.path("propertyIri").asText(), value, layer, owner));
                    align.add(new PostgresArchiveRepository.FactAlign(
                        fact.path("propertyIri").asText(), value, layer, owner));
                }
                factsByIri.put(entry.getKey(), list);
                aligns.put(entry.getKey(), align);
            });
        }
        factStore.replaceAllFacts(factsByIri);
        archives.replaceAll(subjects, aligns);
        if (root.path("audits").isArray()) {
            List<ArchiveAuditRecord> records = new ArrayList<>();
            for (JsonNode audit : root.path("audits")) {
                Instant time = audit.path("time").asText("").isBlank()
                    ? Instant.EPOCH : Instant.parse(audit.path("time").asText());
                records.add(new ArchiveAuditRecord(
                    audit.path("operatorUserId").asLong(),
                    audit.path("targetUserId").asLong(),
                    audit.path("subjectIri").asText(),
                    time));
            }
            audits.replaceArchiveAudits(records);
        }
    }

    private static void importTags(HybridStore store, Path dataDir) throws Exception {
        Path file = dataDir.resolve("tags.json");
        if (!Files.isRegularFile(file)) {
            return;
        }
        ObjectMapper mapper = new ObjectMapper();
        JsonNode root = mapper.readTree(file.toFile());
        List<Tag> tags = new ArrayList<>();
        if (root.path("tags").isArray()) {
            for (JsonNode tag : root.path("tags")) {
                tags.add(new Tag(
                    tag.path("id").asText(),
                    tag.path("name").asText(),
                    tag.path("ownerUserId").asLong(),
                    tag.path("auto").asBoolean(false)));
            }
        }
        List<PostgresTagRepository.GrantRow> grants = new ArrayList<>();
        if (root.path("grants").isArray()) {
            for (JsonNode grant : root.path("grants")) {
                grants.add(new PostgresTagRepository.GrantRow(
                    grant.path("tagId").asText(),
                    grant.path("subjectType").asText(),
                    grant.path("subjectId").asText()));
            }
        }
        List<PostgresTagRepository.AssignmentRow> assignments = new ArrayList<>();
        Map<String, List<Tdb2FactStore.TagAssertion>> tagsByArchive = new LinkedHashMap<>();
        if (root.path("assignments").isArray()) {
            for (JsonNode assignment : root.path("assignments")) {
                Long owner = assignment.path("ownerUserId").isNull() || assignment.path("ownerUserId").isMissingNode()
                    ? null : assignment.path("ownerUserId").asLong();
                assignments.add(new PostgresTagRepository.AssignmentRow(
                    assignment.path("archiveIri").asText(),
                    assignment.path("tagId").asText(),
                    assignment.path("layer").asText(),
                    owner,
                    0L));
                tagsByArchive.computeIfAbsent(assignment.path("archiveIri").asText(), key -> new ArrayList<>())
                    .add(new Tdb2FactStore.TagAssertion(
                        assignment.path("tagId").asText(), assignment.path("layer").asText(), owner));
            }
        }
        List<PostgresTagRepository.SuppressionRow> suppressions = new ArrayList<>();
        if (root.path("suppressions").isArray()) {
            for (JsonNode suppression : root.path("suppressions")) {
                String tagName = suppression.path("tagName").asText();
                String tagId = tags.stream()
                    .filter(tag -> tag.name().equals(tagName))
                    .map(Tag::id)
                    .findFirst()
                    .orElse(tagName);
                Long owner = suppression.path("ownerUserId").isNull() || suppression.path("ownerUserId").isMissingNode()
                    ? null : suppression.path("ownerUserId").asLong();
                suppressions.add(new PostgresTagRepository.SuppressionRow(
                    suppression.path("archiveIri").asText(),
                    tagId,
                    suppression.path("layer").asText(),
                    owner));
            }
        }
        new PostgresTagRepository(store.jdbc()).replaceAll(tags, grants, assignments, suppressions);
        Tdb2FactStore factStore = new Tdb2FactStore(store.dataset());
        for (Map.Entry<String, List<Tdb2FactStore.TagAssertion>> entry : tagsByArchive.entrySet()) {
            factStore.replaceTags(entry.getKey(), entry.getValue());
        }
        if (root.path("audits").isArray()) {
            PostgresAuditRepository audits = new PostgresAuditRepository(store.jdbc());
            for (JsonNode audit : root.path("audits")) {
                Instant time = audit.path("time").asText("").isBlank()
                    ? Instant.EPOCH : Instant.parse(audit.path("time").asText());
                audits.insert("tag", audit.path("operatorUserId").asLong(), null, audit.path("archiveIri").asText(), time, audit);
            }
        }
    }

    private static void importExtract(HybridStore store, Path dataDir) throws Exception {
        Path file = dataDir.resolve("extract.json");
        if (!Files.isRegularFile(file)) {
            return;
        }
        String json = Files.readString(file);
        new PostgresTaskRepository(store.jdbc()).saveSnapshot("extract-snapshot", "active", json);
    }
}

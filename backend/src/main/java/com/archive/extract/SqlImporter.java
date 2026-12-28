package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;
import com.archive.platform.CurrentUser;
import com.archive.relation.PersonRelation;
import com.archive.relation.RelationService;
import com.archive.tag.TagService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.Reader;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** SQL 导入批次的映射、对齐与批量写入。 */
final class SqlImporter {
    static final int CHUNK_SIZE = 500;
    private static final ObjectMapper JSON = new ObjectMapper();

    interface Progress {
        void chunkDone(List<Outcome> outcomes, int cursor);
    }

    record Outcome(int index, int line, String status, String error, Map<String, Object> review, String reason) {
    }

    record Context(String batchId, String filename, String layer, CurrentUser user, Instant createdAt) {
    }

    private final OntologyService ontology;
    private final ArchiveService archives;
    private final RelationService relations;
    private final TagService tags;
    private final Context context;
    private final PersonSqlMapper mapper;
    private final boolean personProvenance;
    private final boolean orgProvenance;
    private final boolean remarkWritable;
    private final boolean canCreateOrganizations;

    private final Map<String, Set<String>> byCode = new HashMap<>();
    private final Map<String, Set<String>> byNameBirth = new HashMap<>();
    private final Map<String, Set<String>> byName = new HashMap<>();
    private final Map<String, Set<String>> births = new HashMap<>();
    private final Map<String, String> organizations = new HashMap<>();

    private final List<SideEffects> sideEffects = new ArrayList<>();

    private record SideEffects(String personIri, List<PersonSqlMapper.RelationCandidate> relations, List<String> tags) {
    }

    private record Pending(SqlDumpParser.Row row, PersonSqlMapper.MappedPerson person, String iri, boolean create,
                           int writeIndex) {
    }

    SqlImporter(OntologyService ontology, ArchiveService archives, RelationService relations, TagService tags,
                Context context) {
        this.ontology = ontology;
        this.archives = archives;
        this.relations = relations;
        this.tags = tags;
        this.context = context;
        UiSchema personSchema = ontology.uiSchema("Person");
        this.mapper = new PersonSqlMapper(personSchema);
        this.personProvenance = writable(personSchema, PersonSqlMapper.PROVENANCE);
        this.remarkWritable = writable(personSchema, PersonSqlMapper.REMARK);
        UiSchema orgSchema = ontology.uiSchema("Organization");
        this.orgProvenance = writable(orgSchema, PersonSqlMapper.PROVENANCE);
        this.canCreateOrganizations = orgSchema.properties().stream().noneMatch(property ->
            property.required() && !property.deprecated() && !PersonSqlMapper.NAME.equals(property.iri()));
        loadIndex();
    }

    private static boolean writable(UiSchema schema, String iri) {
        for (UiProperty property : schema.properties()) {
            if (property.iri().equals(iri)) {
                return !property.deprecated();
            }
        }
        return false;
    }

    private void loadIndex() {
        Set<String> keys = new HashSet<>(PersonSqlMapper.IDENTITY_KEYS);
        keys.add(PersonSqlMapper.NAME);
        keys.add(PersonSqlMapper.BIRTH_DATE);
        archives.alignmentSnapshot("Person", keys, context.user())
            .forEach((iri, values) -> index(iri, values));
        archives.alignmentSnapshot("Organization", Set.of(PersonSqlMapper.NAME), context.user())
            .forEach((iri, values) -> {
                for (Object name : values.getOrDefault(PersonSqlMapper.NAME, List.of())) {
                    organizations.putIfAbsent(String.valueOf(name).trim(), iri);
                }
            });
    }

    private void index(String iri, Map<String, List<Object>> values) {
        for (String key : PersonSqlMapper.IDENTITY_KEYS) {
            for (Object value : values.getOrDefault(key, List.of())) {
                String code = code(key, value);
                if (code != null) {
                    byCode.computeIfAbsent(code, k -> new LinkedHashSet<>()).add(iri);
                }
            }
        }
        for (Object birth : values.getOrDefault(PersonSqlMapper.BIRTH_DATE, List.of())) {
            String date = PersonSqlMapper.date(String.valueOf(birth));
            if (date != null) {
                births.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(date);
            }
        }
        for (Object name : values.getOrDefault(PersonSqlMapper.NAME, List.of())) {
            String normalized = normalize(name);
            byName.computeIfAbsent(normalized, k -> new LinkedHashSet<>()).add(iri);
            for (String birth : births.getOrDefault(iri, Set.of())) {
                byNameBirth.computeIfAbsent(normalized + "\0" + birth, k -> new LinkedHashSet<>()).add(iri);
            }
        }
    }

    private static String code(String key, Object value) {
        String text = normalize(value);
        if (text.isEmpty() || PersonSqlMapper.placeholder(text)) {
            return null;
        }
        return key + "\0" + text;
    }

    private static String normalize(Object value) {
        return value == null ? "" : String.valueOf(value).trim().toLowerCase(Locale.ROOT);
    }

    /** 流式读取并按块写入。only 为 null 时处理 cursor 之后的全部行。 */
    int run(Reader reader, int cursor, Set<Integer> only, Progress progress) {
        List<SqlDumpParser.Row> chunk = new ArrayList<>();
        int total = SqlDumpParser.parse(reader, row -> {
            if (row.index() <= cursor || (only != null && !only.contains(row.index()))) {
                return;
            }
            chunk.add(row);
            if (chunk.size() >= CHUNK_SIZE) {
                flush(chunk, progress);
            }
        });
        if (!chunk.isEmpty()) {
            flush(chunk, progress);
        }
        finishSideEffects();
        return total;
    }

    private void flush(List<SqlDumpParser.Row> chunk, Progress progress) {
        List<Outcome> outcomes = new ArrayList<>();
        List<ArchiveService.IngestWrite> writes = new ArrayList<>();
        List<Pending> pending = new ArrayList<>();
        Map<String, Integer> newOrganizations = new LinkedHashMap<>();

        List<Map.Entry<SqlDumpParser.Row, PersonSqlMapper.MappedPerson>> mapped = new ArrayList<>();
        for (SqlDumpParser.Row row : chunk) {
            if (row.error() != null) {
                outcomes.add(failed(row, row.error()));
                continue;
            }
            try {
                mapped.add(Map.entry(row, mapper.map(row.values())));
            } catch (RuntimeException ex) {
                outcomes.add(failed(row, "第 " + row.line() + " 行：" + ex.getMessage()));
            }
        }

        for (var entry : mapped) {
            for (List<String> names : entry.getValue().organizations().values()) {
                for (String name : names) {
                    if (organizations.containsKey(name) || !canCreateOrganizations) {
                        continue;
                    }
                    String iri = ArchiveService.newSubjectIri("Organization");
                    organizations.put(name, iri);
                    Map<String, Object> values = new LinkedHashMap<>();
                    values.put(PersonSqlMapper.NAME, name);
                    if (orgProvenance) {
                        values.put(PersonSqlMapper.PROVENANCE, provenance(entry.getKey(), entry.getValue(),
                            Map.of("organization", name), List.of()));
                    }
                    newOrganizations.put(name, writes.size());
                    writes.add(new ArchiveService.IngestWrite(iri, "Organization", true, values));
                }
            }
        }

        for (var entry : mapped) {
            SqlDumpParser.Row row = entry.getKey();
            PersonSqlMapper.MappedPerson person = entry.getValue();
            Map<String, Object> values = person.asValues();
            person.organizations().forEach((property, names) -> {
                List<String> iris = names.stream().map(organizations::get).filter(java.util.Objects::nonNull).toList();
                if (iris.size() < names.size()) {
                    person.warnings().add("部分机构缺少必填属性，未能新建");
                }
                if (!iris.isEmpty()) {
                    values.put(property, iris.size() == 1 ? iris.get(0) : iris);
                }
            });
            if (personProvenance) {
                values.put(PersonSqlMapper.PROVENANCE,
                    provenance(row, person, person.originalValues(), person.warnings()));
            }
            Decision decision = decide(person);
            if (decision.reason() != null) {
                outcomes.add(new Outcome(row.index(), row.line(), "pending_review", null,
                    reviewCandidate(row, person, values, decision), decision.reason()));
                continue;
            }
            boolean create = decision.existing() == null;
            String iri = create ? ArchiveService.newSubjectIri("Person") : decision.existing();
            index(iri, person.values());
            pending.add(new Pending(row, person, iri, create, writes.size()));
            writes.add(new ArchiveService.IngestWrite(iri, "Person", create, values));
        }

        List<String> errors = writes.isEmpty() ? List.of() : archives.ingestBatch(writes, context.layer(), context.user());
        for (Map.Entry<String, Integer> org : newOrganizations.entrySet()) {
            if (errors.get(org.getValue()) != null) {
                organizations.remove(org.getKey());
            }
        }
        for (Pending item : pending) {
            String error = errors.get(item.writeIndex());
            if (error != null) {
                if (item.create()) {
                    forget(item.iri());
                }
                outcomes.add(failed(item.row(), "第 " + item.row().line() + " 行：" + error));
                continue;
            }
            outcomes.add(new Outcome(item.row().index(), item.row().line(), "success", null, null, null));
            if (!item.person().relations().isEmpty() || !item.person().tags().isEmpty()) {
                sideEffects.add(new SideEffects(item.iri(), item.person().relations(), item.person().tags()));
            }
        }
        outcomes.sort((left, right) -> Integer.compare(left.index(), right.index()));
        int cursor = chunk.get(chunk.size() - 1).index();
        chunk.clear();
        progress.chunkDone(outcomes, cursor);
    }

    private void forget(String iri) {
        byCode.values().forEach(set -> set.remove(iri));
        byName.values().forEach(set -> set.remove(iri));
        byNameBirth.values().forEach(set -> set.remove(iri));
        births.remove(iri);
    }

    private static Outcome failed(SqlDumpParser.Row row, String error) {
        return new Outcome(row.index(), row.line(), "failed", error, null, null);
    }

    private record Decision(String existing, List<String> candidates, String reason) {
    }

    private Decision decide(PersonSqlMapper.MappedPerson person) {
        Set<String> matched = new LinkedHashSet<>();
        boolean multiple = false;
        for (String key : PersonSqlMapper.IDENTITY_KEYS) {
            for (Object value : person.values().getOrDefault(key, List.of())) {
                String code = code(key, value);
                Set<String> hits = code == null ? null : byCode.get(code);
                if (hits == null || hits.isEmpty()) {
                    continue;
                }
                multiple |= hits.size() > 1;
                matched.addAll(hits);
            }
        }
        if (multiple) {
            return new Decision(null, List.copyOf(matched), "码址命中多个已有人物，需人工确认");
        }
        if (matched.size() > 1) {
            return new Decision(null, List.copyOf(matched), "码址分别指向不同人物，需人工确认");
        }
        if (matched.size() == 1) {
            String existing = matched.iterator().next();
            Set<String> known = births.getOrDefault(existing, Set.of());
            if (person.birthDate() != null && !known.isEmpty() && !known.contains(person.birthDate())) {
                return new Decision(null, List.of(existing), "码址命中已有人物但出生日期不同，需人工确认");
            }
            return new Decision(existing, List.of(), null);
        }
        if (person.birthDate() != null) {
            Set<String> same = byNameBirth.get(normalize(person.name()) + "\0" + person.birthDate());
            if (same != null && !same.isEmpty()) {
                return new Decision(null, List.copyOf(same), "存在同名同出生日期的人物，需人工确认");
            }
        }
        return new Decision(null, List.of(), null);
    }

    private Map<String, Object> provenance(SqlDumpParser.Row row, PersonSqlMapper.MappedPerson person,
                                           Map<String, String> originals, List<String> warnings) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("sourceFile", context.filename());
        record.put("rowNumber", row.line());
        if (person.sourceId() != null) {
            record.put("sourceId", person.sourceId());
        }
        record.put("displayName", person.name());
        CurrentUser user = context.user();
        String operator = user.trueName() != null && !user.trueName().isBlank() ? user.trueName() : user.loginName();
        record.put("importedBy", (operator == null ? "" : operator) + "（" + user.userId() + "）");
        record.put("importedAt", context.createdAt().toString());
        record.put("batchId", context.batchId());
        record.put("originalValues", toJson(originals));
        if (!warnings.isEmpty()) {
            record.put("warnings", String.join("；", warnings));
        }
        return record;
    }

    private Map<String, Object> reviewCandidate(SqlDumpParser.Row row, PersonSqlMapper.MappedPerson person,
                                                Map<String, Object> values, Decision decision) {
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("type", "Person");
        candidate.put("values", values);
        candidate.put("held", List.of());
        candidate.put("existingIri", decision.candidates().size() == 1 ? decision.candidates().get(0) : null);
        candidate.put("candidates", decision.candidates());
        candidate.put("batchId", context.batchId());
        String evidence = context.filename() + " 第 " + row.line() + " 行"
            + (person.sourceId() == null ? "" : "，源编号 " + person.sourceId()) + "，" + person.name();
        candidate.put("evidence", evidence);
        Map<String, Object> sql = new LinkedHashMap<>();
        sql.put("tags", person.tags());
        List<Map<String, Object>> relationList = new ArrayList<>();
        for (PersonSqlMapper.RelationCandidate relation : person.relations()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", relation.name());
            item.put("type", relation.type());
            item.put("usable", relation.usable());
            item.put("text", relation.text());
            item.put("identity", relation.identity());
            relationList.add(item);
        }
        sql.put("relations", relationList);
        candidate.put("sqlImport", sql);
        return candidate;
    }

    void applyReviewed(String personIri, Map<String, Object> sql) {
        List<String> tagNames = new ArrayList<>();
        if (sql.get("tags") instanceof Collection<?> list) {
            list.forEach(item -> tagNames.add(String.valueOf(item)));
        }
        List<PersonSqlMapper.RelationCandidate> candidates = new ArrayList<>();
        if (sql.get("relations") instanceof Collection<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, String> identity = new LinkedHashMap<>();
                    if (map.get("identity") instanceof Map<?, ?> raw) {
                        raw.forEach((key, value) -> identity.put(String.valueOf(key), String.valueOf(value)));
                    }
                    candidates.add(new PersonSqlMapper.RelationCandidate(
                        map.get("name") == null ? null : String.valueOf(map.get("name")),
                        String.valueOf(map.get("type")),
                        Boolean.TRUE.equals(map.get("usable")),
                        String.valueOf(map.get("text")),
                        identity));
                }
            }
        }
        sideEffects.add(new SideEffects(personIri, candidates, tagNames));
        finishSideEffects();
    }

    private void finishSideEffects() {
        if (sideEffects.isEmpty()) {
            return;
        }
        List<PersonRelation> links = new ArrayList<>();
        Map<String, List<String>> remarks = new LinkedHashMap<>();
        Map<String, Set<String>> tagNames = new LinkedHashMap<>();
        Long owner = "private".equals(context.layer()) ? context.user().userId() : null;
        for (SideEffects effect : sideEffects) {
            if (!effect.tags().isEmpty()) {
                tagNames.computeIfAbsent(effect.personIri(), key -> new LinkedHashSet<>()).addAll(effect.tags());
            }
            for (PersonSqlMapper.RelationCandidate relation : effect.relations()) {
                String target = relations == null || !relation.usable() ? null : alignRelation(relation);
                if (target != null && !target.equals(effect.personIri())) {
                    String type = ontology.analysisCatalog().hasRelationType(relation.type())
                        ? relation.type() : "associate";
                    links.add(new PersonRelation(null, effect.personIri(), target, type, context.layer(), owner,
                        1.0, context.batchId(), false));
                } else {
                    remarks.computeIfAbsent(effect.personIri(), key -> new ArrayList<>()).add(relation.text());
                }
            }
        }
        sideEffects.clear();
        if (remarkWritable && !remarks.isEmpty()) {
            List<ArchiveService.IngestWrite> writes = new ArrayList<>();
            remarks.forEach((iri, texts) -> writes.add(new ArchiveService.IngestWrite(
                iri, "Person", false, Map.of(PersonSqlMapper.REMARK, List.copyOf(new LinkedHashSet<>(texts))))));
            archives.ingestBatch(writes, context.layer(), context.user());
        }
        if (relations != null && !links.isEmpty()) {
            relations.writeMissing(links);
        }
        if (tags != null && !tagNames.isEmpty()) {
            tags.importTags(tagNames, context.layer(), context.user());
        }
    }

    private String alignRelation(PersonSqlMapper.RelationCandidate relation) {
        Set<String> matched = new LinkedHashSet<>();
        boolean hasCode = false;
        for (Map.Entry<String, String> entry : relation.identity().entrySet()) {
            if (!PersonSqlMapper.IDENTITY_KEYS.contains(entry.getKey())) {
                continue;
            }
            String code = code(entry.getKey(), entry.getValue());
            if (code == null) {
                continue;
            }
            hasCode = true;
            matched.addAll(byCode.getOrDefault(code, Set.of()));
        }
        if (!matched.isEmpty()) {
            return matched.size() == 1 ? matched.iterator().next() : null;
        }
        if (hasCode) {
            return null;
        }
        String name = normalize(relation.name());
        String birth = PersonSqlMapper.date(relation.identity().get(PersonSqlMapper.BIRTH_DATE));
        Set<String> named = birth == null
            ? byName.getOrDefault(name, Set.of())
            : byNameBirth.getOrDefault(name + "\0" + birth, Set.of());
        return named.size() == 1 ? named.iterator().next() : null;
    }

    private static String toJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return String.valueOf(value);
        }
    }
}

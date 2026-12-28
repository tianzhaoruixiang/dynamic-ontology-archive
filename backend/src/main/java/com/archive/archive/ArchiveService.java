package com.archive.archive;

import com.archive.ontology.OntologyService;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.archive.store.PostgresArchiveRepository;
import com.archive.store.Tdb2FactStore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Lock order: OntologyService monitor, then ArchiveService monitor.
 * Archive methods must not call OntologyService while holding this monitor.
 */
public class ArchiveService {
    static final String PERSON_IRI_PREFIX = "https://archive.local/id/person/";
    static final String ORG_IRI_PREFIX = "https://archive.local/id/org/";
    private static final String NAME_IRI = "https://schema.org/name";
    private static final Map<String, String> REVERSE_PROPERTIES = Map.of(
        "https://schema.org/worksFor", "https://schema.org/employee",
        "https://schema.org/employee", "https://schema.org/worksFor",
        "https://schema.org/alumniOf", "https://schema.org/alumni",
        "https://schema.org/alumni", "https://schema.org/alumniOf",
        "https://schema.org/affiliation", "https://schema.org/member",
        "https://schema.org/member", "https://schema.org/affiliation"
    );

    private final OntologyService ontologyService;
    private final Map<String, Subject> subjects = new ConcurrentHashMap<>();
    private final Map<String, List<ArchiveFact>> factsByIri = new ConcurrentHashMap<>();
    private final List<ArchiveAuditRecord> audits = new CopyOnWriteArrayList<>();
    private final Path storeFile;
    private final HybridStore hybridStore;
    private final PostgresArchiveRepository archiveRepository;
    private final Tdb2FactStore factStore;
    private final ObjectMapper mapper;
    private volatile Runnable changeListener = () -> {
    };
    private volatile java.util.function.Consumer<String> subjectChangeListener = iri -> {
    };
    private volatile java.util.function.Consumer<Collection<String>> subjectsChangeListener;
    /** 本次变更涉及的主体；为 null 时按全量持久化。 */
    private java.util.Set<String> dirty;

    public ArchiveService(OntologyService ontologyService) {
        this(ontologyService, null);
    }

    private ArchiveService(OntologyService ontologyService, Path storeFile) {
        this(ontologyService, storeFile, null);
    }

    private ArchiveService(OntologyService ontologyService, Path storeFile, HybridStore hybridStore) {
        this.ontologyService = ontologyService;
        this.ontologyService.bindFactChecker(this::hasFactsForProperty);
        this.storeFile = storeFile;
        this.hybridStore = hybridStore;
        this.archiveRepository = hybridStore == null ? null : new PostgresArchiveRepository(hybridStore.jdbc());
        this.factStore = hybridStore == null ? null : new Tdb2FactStore(hybridStore.dataset());
        this.mapper = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(SerializationFeature.INDENT_OUTPUT);
    }

    public static ArchiveService inMemory() {
        return new ArchiveService(OntologyService.loadDefault());
    }

    public static ArchiveService open(OntologyService ontologyService, HybridStore store) {
        if (ontologyService == null) {
            throw new IllegalArgumentException("ontology is required");
        }
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        ArchiveService service = new ArchiveService(ontologyService, null, store);
        service.loadHybrid();
        return service;
    }

    public synchronized void reloadFromStore() {
        if (hybridStore != null) {
            loadHybrid();
        }
    }

    public static ArchiveService persistent(OntologyService ontologyService, Path dataDir) {
        if (dataDir == null) {
            throw new IllegalArgumentException("data directory is required");
        }
        ArchiveService service = new ArchiveService(ontologyService, dataDir.resolve("archives.json"));
        service.load();
        return service;
    }

    public void setChangeListener(Runnable listener) {
        this.changeListener = listener == null ? () -> {
        } : listener;
    }

    public void setSubjectChangeListener(java.util.function.Consumer<String> listener) {
        this.subjectChangeListener = listener == null ? iri -> {
        } : listener;
    }

    public void setSubjectsChangeListener(java.util.function.Consumer<Collection<String>> listener) {
        this.subjectsChangeListener = listener;
    }

    public static String newSubjectIri(String type) {
        return newIri(requireType(type));
    }

    public synchronized List<String> subjectIris() {
        List<String> iris = new ArrayList<>(subjects.keySet());
        iris.sort(String::compareTo);
        return List.copyOf(iris);
    }

    public synchronized String subjectType(String iri) {
        Subject subject = iri == null ? null : subjects.get(iri);
        if (subject == null) {
            throw new ArchiveNotFoundException("archive not found");
        }
        return subject.type();
    }

    public synchronized Map<String, Object> publicValues(String iri) {
        Subject subject = requireSubject(iri);
        List<ArchiveFact> facts = factsByIri.getOrDefault(subject.iri(), List.of());
        Map<String, List<Object>> buckets = new LinkedHashMap<>();
        for (ArchiveFact fact : facts) {
            if (fact.isPublic()) {
                buckets.computeIfAbsent(fact.propertyIri(), key -> new ArrayList<>()).add(fact.value());
            }
        }
        Map<String, Object> values = new LinkedHashMap<>();
        collapseValues(buckets, values);
        return values;
    }

    public synchronized Map<String, Object> privateValuesFor(String iri, long userId) {
        requireSubject(iri);
        List<ArchiveFact> facts = factsByIri.getOrDefault(iri, List.of());
        Map<String, List<Object>> buckets = new LinkedHashMap<>();
        for (ArchiveFact fact : facts) {
            if (fact.isPrivate() && fact.ownerUserId() != null && fact.ownerUserId() == userId) {
                buckets.computeIfAbsent(fact.propertyIri(), key -> new ArrayList<>()).add(fact.value());
            }
        }
        Map<String, Object> values = new LinkedHashMap<>();
        collapseValues(buckets, values);
        return values;
    }

    public synchronized List<Long> privateOwnerIds(String iri) {
        requireSubject(iri);
        LinkedHashSet<Long> owners = new LinkedHashSet<>();
        for (ArchiveFact fact : factsByIri.getOrDefault(iri, List.of())) {
            if (fact.isPrivate() && fact.ownerUserId() != null) {
                owners.add(fact.ownerUserId());
            }
        }
        return List.copyOf(owners);
    }

    public synchronized List<IndexedArchive> indexedArchives() {
        List<IndexedArchive> indexed = new ArrayList<>();
        for (Subject subject : subjects.values()) {
            List<IndexedFact> facts = new ArrayList<>();
            for (ArchiveFact fact : factsByIri.getOrDefault(subject.iri(), List.of())) {
                facts.add(new IndexedFact(fact.propertyIri(), fact.value(), fact.layer(), fact.ownerUserId()));
            }
            indexed.add(new IndexedArchive(subject.iri(), subject.type(), subject.createdBy(), List.copyOf(facts)));
        }
        indexed.sort((left, right) -> left.iri().compareTo(right.iri()));
        return List.copyOf(indexed);
    }

    public String create(String type, Map<String, Object> publicValues, CurrentUser user) {
        return createAt(newIri(requireType(type)), type, publicValues, user);
    }

    public String createAt(String iri, String type, Map<String, Object> publicValues, CurrentUser user) {
        String normalizedType = requireType(type);
        if (iri == null || iri.isBlank()) {
            throw new IllegalArgumentException("iri is required");
        }
        Map<String, Object> values = publicValues == null ? Map.of() : publicValues;
        requireName(values);
        UiSchema schema = ontologyService.uiSchema(normalizedType);
        validateWritable(schema, values);
        validateRequired(schema, values, true);
        synchronized (this) {
            if (subjects.containsKey(iri)) {
                throw new IllegalArgumentException("archive already exists");
            }
            mutateAndPersist(() -> {
                subjects.put(iri, new Subject(iri, normalizedType, displayName(values), user.userId()));
                List<ArchiveFact> facts = new ArrayList<>();
                factsByIri.put(iri, facts);
                writeValues(iri, normalizedType, values, ArchiveFact.PUBLIC, null, facts);
            });
        }
        notifyChanged(iri);
        return iri;
    }

    public void putPrivate(String iri, Map<String, Object> values, CurrentUser user) {
        Map<String, Object> incoming = values == null ? Map.of() : values;
        String type;
        synchronized (this) {
            type = requireWritable(iri, user).type();
        }
        UiSchema schema = ontologyService.uiSchema(type);
        validateWritable(schema, incoming);
        synchronized (this) {
            Subject subject = requireWritable(iri, user);
            Map<String, Object> accepted = clearRequiredPrivate(iri, schema, incoming);
            mutateAndPersist(() -> {
                List<ArchiveFact> facts = factsByIri.computeIfAbsent(iri, key -> new ArrayList<>());
                replaceLayerValues(iri, facts, accepted.keySet(), ArchiveFact.PRIVATE, user.userId());
                writeValues(iri, subject.type(), accepted, ArchiveFact.PRIVATE, user.userId(), facts);
            });
        }
        notifyChanged(iri);
    }

    /** 公开层已有值时，必填属性可以从私有层清空；空白内容统一成空列表，避免写成空的私有值。 */
    private Map<String, Object> clearRequiredPrivate(String iri, UiSchema schema, Map<String, Object> values) {
        Map<String, Object> accepted = new LinkedHashMap<>(values);
        List<ArchiveFact> facts = factsByIri.getOrDefault(iri, List.of());
        for (UiProperty property : schema.properties()) {
            if (!property.required() || property.deprecated() || !values.containsKey(property.iri())
                    || hasPresentValue(values.get(property.iri()))) {
                continue;
            }
            boolean hasPublicValue = facts.stream().anyMatch(fact -> fact.isPublic()
                && property.iri().equals(fact.propertyIri()) && hasPresentValue(fact.value()));
            if (!hasPublicValue) {
                throw new IllegalArgumentException("该档案没有公开的「" + property.label() + "」，不能清空私有值");
            }
            accepted.put(property.iri(), List.of());
        }
        return accepted;
    }

    public void putPublic(String iri, Map<String, Object> values, CurrentUser user) {
        Map<String, Object> incoming = values == null ? Map.of() : values;
        if (incoming.containsKey(NAME_IRI)) {
            requireName(incoming);
        }
        String type;
        synchronized (this) {
            type = requireWritable(iri, user).type();
        }
        UiSchema schema = ontologyService.uiSchema(type);
        validateWritable(schema, incoming);
        validateRequired(schema, incoming, false);
        synchronized (this) {
            Subject subject = requireWritable(iri, user);
            mutateAndPersist(() -> {
                List<ArchiveFact> facts = factsByIri.computeIfAbsent(iri, key -> new ArrayList<>());
                replaceLayerValues(iri, facts, incoming.keySet(), ArchiveFact.PUBLIC, null);
                writeValues(iri, subject.type(), incoming, ArchiveFact.PUBLIC, null, facts);
            });
        }
        notifyChanged(iri);
    }

    public synchronized List<ArchiveAuditRecord> auditRecords() {
        return List.copyOf(audits);
    }

    public ArchiveView getVisible(String iri, CurrentUser user) {
        ArchiveView view;
        synchronized (this) {
            Subject subject = requireVisible(iri, user);
            List<ArchiveFact> facts = factsByIri.getOrDefault(iri, List.of());
            view = VisibilityFilter.apply(iri, subject.type(), facts, user);
        }
        return view.withOntologyVersion(ontologyService.publishedVersion());
    }

    public synchronized boolean hasOwnedPrivateLayer(String iri, long userId) {
        List<ArchiveFact> facts = factsByIri.getOrDefault(iri, List.of());
        for (ArchiveFact fact : facts) {
            if (fact.isPrivate() && fact.ownerUserId() != null && fact.ownerUserId() == userId) {
                return true;
            }
        }
        return false;
    }

    public synchronized List<String> findByAlignment(String type, String keyIri, String keyValue) {
        if (archiveRepository == null) {
            return List.of();
        }
        return archiveRepository.findIrisByAlignment(requireType(type), keyIri, keyValue);
    }

    public synchronized List<String> findIrisByProperty(
            String type, String propertyIri, Object value, CurrentUser user) {
        String normalizedType = requireType(type);
        String needle = normalizeMatchValue(value);
        if (propertyIri == null || propertyIri.isBlank() || needle.isEmpty() || user == null) {
            return List.of();
        }
        List<String> matches = new ArrayList<>();
        for (Subject subject : subjects.values()) {
            if (!normalizedType.equals(subject.type())) {
                continue;
            }
            List<ArchiveFact> facts = factsByIri.getOrDefault(subject.iri(), List.of());
            boolean matched = false;
            for (ArchiveFact fact : facts) {
                if (propertyIri.equals(fact.propertyIri())
                        && needle.equals(normalizeMatchValue(fact.value()))
                        && factVisibleForAlignment(fact, user)) {
                    matched = true;
                    break;
                }
            }
            if (matched) {
                matches.add(subject.iri());
            }
        }
        matches.sort(String::compareTo);
        return matches;
    }

    private static boolean factVisibleForAlignment(ArchiveFact fact, CurrentUser user) {
        if (fact.isPublic()) {
            return true;
        }
        if (!fact.isPrivate() || fact.ownerUserId() == null) {
            return false;
        }
        return user.isAdmin() || fact.ownerUserId() == user.userId();
    }

    public synchronized int subjectCount() {
        return subjects.size();
    }

    public synchronized Object checkpoint() {
        return capture();
    }

    public void restoreCheckpoint(Object checkpoint) {
        if (!(checkpoint instanceof MemoryState state)) {
            throw new IllegalArgumentException("invalid archive checkpoint");
        }
        synchronized (this) {
            restore(state);
            persist();
        }
        notifyChanged(null);
    }

    public synchronized Object captureSubjectState(String iri) {
        if (iri == null || !subjects.containsKey(iri)) {
            return null;
        }
        return new SubjectState(subjects.get(iri), new ArrayList<>(factsByIri.getOrDefault(iri, List.of())));
    }

    public void rollbackExtractItem(java.util.Collection<String> createdIris, Map<String, Object> previousStates) {
        synchronized (this) {
            if (createdIris != null) {
                for (String iri : createdIris) {
                    subjects.remove(iri);
                    factsByIri.remove(iri);
                }
            }
            if (previousStates != null) {
                for (Map.Entry<String, Object> entry : previousStates.entrySet()) {
                    if (!(entry.getValue() instanceof SubjectState state)) {
                        continue;
                    }
                    subjects.put(entry.getKey(), state.subject());
                    factsByIri.put(entry.getKey(), new ArrayList<>(state.facts()));
                }
            }
            persist();
        }
        notifyChanged(null);
        if (createdIris != null) {
            for (String iri : createdIris) {
                subjectChangeListener.accept(iri);
            }
        }
        if (previousStates != null) {
            for (String iri : previousStates.keySet()) {
                subjectChangeListener.accept(iri);
            }
        }
    }

    public synchronized boolean hasSubject(String iri) {
        return iri != null && subjects.containsKey(iri);
    }

    public synchronized boolean urlVisibleTo(String url, CurrentUser user) {
        if (url == null || url.isBlank() || user == null) {
            return false;
        }
        boolean referenced = false;
        for (Subject subject : subjects.values()) {
            List<ArchiveFact> facts = factsByIri.getOrDefault(subject.iri(), List.of());
            for (ArchiveFact fact : facts) {
                if (valueHasUrl(fact.value(), url)) {
                    referenced = true;
                    break;
                }
            }
            if (!referenced) {
                continue;
            }
            ArchiveView view = VisibilityFilter.apply(subject.iri(), subject.type(), facts, user);
            if (containsUrl(view.publicValues(), url) || containsUrl(view.privateValues(), url)) {
                return true;
            }
            if (user.isAdmin() && view.adminPrivateByUser() != null) {
                for (Map<String, Object> values : view.adminPrivateByUser().values()) {
                    if (containsUrl(values, url)) {
                        return true;
                    }
                }
            }
            referenced = false;
        }
        return false;
    }

    public synchronized boolean urlReferenced(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        for (List<ArchiveFact> facts : factsByIri.values()) {
            for (ArchiveFact fact : facts) {
                if (valueHasUrl(fact.value(), url)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean containsUrl(Map<String, Object> values, String url) {
        return values != null && valueHasUrl(values, url);
    }

    private static boolean valueHasUrl(Object value, String url) {
        if (value instanceof Map<?, ?> map) {
            return map.values().stream().anyMatch(item -> valueHasUrl(item, url));
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().anyMatch(item -> valueHasUrl(item, url));
        }
        return url.equals(String.valueOf(value));
    }

    public String ingestNew(String type, Map<String, Object> values, String layer, CurrentUser user) {
        String normalizedType = requireType(type);
        String normalizedLayer = requireLayer(layer);
        Map<String, Object> incoming = values == null ? Map.of() : values;
        requireName(incoming);
        UiSchema schema = ontologyService.uiSchema(normalizedType);
        validateWritable(schema, incoming);
        validateRequired(schema, incoming, true);
        String iri;
        synchronized (this) {
            iri = newIri(normalizedType);
            mutateAndPersist(() -> {
                subjects.put(iri, new Subject(iri, normalizedType, displayName(incoming), user.userId()));
                List<ArchiveFact> facts = new ArrayList<>();
                factsByIri.put(iri, facts);
                if (ArchiveFact.PUBLIC.equals(normalizedLayer)) {
                    writeValues(iri, normalizedType, incoming, ArchiveFact.PUBLIC, null, facts);
                } else {
                    writeValues(iri, normalizedType, incoming, ArchiveFact.PRIVATE, user.userId(), facts);
                }
            });
        }
        notifyChanged(iri);
        return iri;
    }

    public void ingestExisting(String iri, Map<String, Object> values, String layer, CurrentUser user) {
        Map<String, Object> incoming = values == null ? Map.of() : values;
        String normalizedLayer = requireLayer(layer);
        if (incoming.containsKey(NAME_IRI)) {
            requireName(incoming);
        }
        String type;
        synchronized (this) {
            type = requireSubject(iri).type();
        }
        UiSchema schema = ontologyService.uiSchema(type);
        validateWritable(schema, incoming);
        validateRequired(schema, incoming, false);
        synchronized (this) {
            Subject subject = requireSubject(iri);
            mutateAndPersist(() -> {
                List<ArchiveFact> facts = factsByIri.computeIfAbsent(iri, key -> new ArrayList<>());
                if (ArchiveFact.PUBLIC.equals(normalizedLayer)) {
                    Map<String, Object> merged = mergeIncomingLayerValues(
                        schema, facts, incoming, ArchiveFact.PUBLIC, null);
                    replaceLayerValues(iri, facts, merged.keySet(), ArchiveFact.PUBLIC, null);
                    writeValues(iri, subject.type(), merged, ArchiveFact.PUBLIC, null, facts);
                } else {
                    Map<String, Object> merged = mergeIncomingLayerValues(
                        schema, facts, incoming, ArchiveFact.PRIVATE, user.userId());
                    replaceLayerValues(iri, facts, merged.keySet(), ArchiveFact.PRIVATE, user.userId());
                    writeValues(iri, subject.type(), merged, ArchiveFact.PRIVATE, user.userId(), facts);
                }
            });
        }
        notifyChanged(iri);
    }

    public record IngestWrite(String iri, String type, boolean create, Map<String, Object> values) {
    }

    /**
     * 一次提交多条导入写入。单条校验失败只记录该条错误，其余照常写入。
     *
     * @return 与 writes 一一对应的错误信息，成功为 null
     */
    public List<String> ingestBatch(List<IngestWrite> writes, String layer, CurrentUser user) {
        String normalizedLayer = requireLayer(layer);
        Map<String, UiSchema> schemas = Map.of(
            "Person", ontologyService.uiSchema("Person"),
            "Organization", ontologyService.uiSchema("Organization"));
        List<String> errors = new ArrayList<>();
        for (IngestWrite write : writes) {
            try {
                Map<String, Object> values = write.values() == null ? Map.of() : write.values();
                UiSchema schema = schemas.get(requireType(write.type()));
                if (write.create() || values.containsKey(NAME_IRI)) {
                    requireName(values);
                }
                validateWritable(schema, values);
                validateRequired(schema, values, write.create());
                errors.add(null);
            } catch (RuntimeException ex) {
                errors.add(ex.getMessage() == null ? "写入校验失败" : ex.getMessage());
            }
        }
        Long owner = ArchiveFact.PUBLIC.equals(normalizedLayer) ? null : user.userId();
        java.util.Set<String> changed;
        synchronized (this) {
            java.util.Set<String> touched = new LinkedHashSet<>();
            mutateAndPersist(() -> {
                for (int i = 0; i < writes.size(); i++) {
                    if (errors.get(i) != null) {
                        continue;
                    }
                    IngestWrite write = writes.get(i);
                    Map<String, Object> values = write.values() == null ? Map.of() : write.values();
                    String iri = write.iri();
                    if (write.create()) {
                        if (subjects.containsKey(iri)) {
                            errors.set(i, "archive already exists");
                            continue;
                        }
                        subjects.put(iri, new Subject(iri, write.type(), displayName(values), user.userId()));
                        List<ArchiveFact> facts = new ArrayList<>();
                        factsByIri.put(iri, facts);
                        writeValues(iri, write.type(), values, normalizedLayer, owner, facts);
                    } else {
                        Subject subject = subjects.get(iri);
                        if (subject == null || !subject.type().equals(write.type())) {
                            errors.set(i, "archive not found");
                            continue;
                        }
                        List<ArchiveFact> facts = factsByIri.computeIfAbsent(iri, key -> new ArrayList<>());
                        Map<String, Object> merged = mergeIncomingLayerValues(
                            schemas.get(subject.type()), facts, values, normalizedLayer, owner);
                        replaceLayerValues(iri, facts, merged.keySet(), normalizedLayer, owner);
                        writeValues(iri, subject.type(), merged, normalizedLayer, owner, facts);
                    }
                }
                touched.addAll(dirty);
            });
            changed = touched;
        }
        if (!changed.isEmpty()) {
            changeListener.run();
            java.util.function.Consumer<Collection<String>> batchListener = subjectsChangeListener;
            if (batchListener != null) {
                batchListener.accept(List.copyOf(changed));
            } else {
                changed.forEach(subjectChangeListener);
            }
        }
        return errors;
    }

    /** 返回当前用户可用于对齐的属性值，供批量导入建立索引。 */
    public synchronized Map<String, Map<String, List<Object>>> alignmentSnapshot(
            String type, java.util.Set<String> propertyIris, CurrentUser user) {
        String normalizedType = requireType(type);
        Map<String, Map<String, List<Object>>> snapshot = new LinkedHashMap<>();
        List<String> iris = new ArrayList<>(subjects.keySet());
        iris.sort(String::compareTo);
        for (String iri : iris) {
            if (!normalizedType.equals(subjects.get(iri).type())) {
                continue;
            }
            Map<String, List<Object>> values = new LinkedHashMap<>();
            for (ArchiveFact fact : factsByIri.getOrDefault(iri, List.of())) {
                if (propertyIris.contains(fact.propertyIri()) && fact.value() != null
                        && factVisibleForAlignment(fact, user)) {
                    values.computeIfAbsent(fact.propertyIri(), key -> new ArrayList<>()).add(fact.value());
                }
            }
            if (!values.isEmpty()) {
                snapshot.put(iri, values);
            }
        }
        return snapshot;
    }

    /** 导入融合时保留同层已有多值，避免后一次导入把职务、任职机构等静默覆盖掉。 */
    private Map<String, Object> mergeIncomingLayerValues(
            UiSchema schema,
            List<ArchiveFact> facts,
            Map<String, Object> incoming,
            String layer,
            Long ownerUserId) {
        Map<String, UiProperty> byIri = new LinkedHashMap<>();
        for (UiProperty property : schema.properties()) {
            byIri.put(property.iri(), property);
        }
        Map<String, Object> merged = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : incoming.entrySet()) {
            UiProperty property = byIri.get(entry.getKey());
            if (property == null || !property.multiValued()) {
                merged.put(entry.getKey(), entry.getValue());
                continue;
            }
            LinkedHashSet<Object> values = new LinkedHashSet<>();
            for (ArchiveFact fact : facts) {
                if (!entry.getKey().equals(fact.propertyIri()) || !layer.equals(fact.layer())) {
                    continue;
                }
                boolean sameOwner = ownerUserId == null
                    ? fact.ownerUserId() == null
                    : ownerUserId.equals(fact.ownerUserId());
                if (sameOwner && fact.value() != null) {
                    values.add(fact.value());
                }
            }
            values.addAll(flatten(entry.getValue()));
            if (values.size() == 1) {
                merged.put(entry.getKey(), values.iterator().next());
            } else {
                merged.put(entry.getKey(), new ArrayList<>(values));
            }
        }
        return merged;
    }

    public synchronized boolean hasFactsForProperty(String propertyIri) {
        if (propertyIri == null) {
            return false;
        }
        for (List<ArchiveFact> facts : factsByIri.values()) {
            for (ArchiveFact fact : facts) {
                if (propertyIri.equals(fact.propertyIri())) {
                    return true;
                }
            }
        }
        return false;
    }

    public synchronized List<ArchiveListItem> listVisible(String type, CurrentUser user) {
        String normalizedType = requireType(type);
        List<ArchiveListItem> views = new ArrayList<>();
        for (Subject subject : subjects.values()) {
            if (!normalizedType.equals(subject.type())) {
                continue;
            }
            if (!isVisible(subject.iri(), subject, user)) {
                continue;
            }
            List<ArchiveFact> facts = factsByIri.getOrDefault(subject.iri(), List.of());
            ArchiveView view = VisibilityFilter.apply(subject.iri(), subject.type(), facts, user);
            views.add(new ArchiveListItem(
                subject.iri(),
                subject.type(),
                view.publicValues(),
                visibleDisplayName(view, user),
                visibleListValues(view, user)
            ));
        }
        views.sort((left, right) -> left.iri().compareTo(right.iri()));
        return views;
    }

    public Map<String, List<ArchiveOption>> objectOptions(String type, CurrentUser user) {
        UiSchema schema = ontologyService.uiSchema(requireType(type));
        Map<String, String> ranges = new LinkedHashMap<>();
        for (UiProperty property : schema.properties()) {
            if (!"object".equals(property.valueType()) || property.deprecated()) {
                continue;
            }
            ranges.put(property.iri(), ontologyService.objectRange(property.iri()));
        }
        synchronized (this) {
            Map<String, List<ArchiveOption>> options = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : ranges.entrySet()) {
                options.put(entry.getKey(), optionsForRange(entry.getValue(), user));
            }
            return options;
        }
    }

    private List<ArchiveOption> optionsForRange(String range, CurrentUser user) {
        boolean persons = rangeIncludes(range, "Person");
        boolean orgs = rangeIncludes(range, "Organization");
        List<ArchiveOption> options = new ArrayList<>();
        for (Subject subject : subjects.values()) {
            if (!isVisible(subject.iri(), subject, user)) {
                continue;
            }
            if (("Person".equals(subject.type()) && persons) || ("Organization".equals(subject.type()) && orgs)) {
                String label = subject.displayName() == null || subject.displayName().isBlank()
                    ? subject.iri()
                    : subject.displayName();
                options.add(new ArchiveOption(subject.iri(), label));
            }
        }
        options.sort((left, right) -> left.label().compareTo(right.label()));
        return options;
    }

    private static boolean rangeIncludes(String range, String type) {
        if (range == null || range.isBlank() || range.endsWith("Thing") || "Union".equals(range)) {
            return true;
        }
        if ("Person".equals(type)) {
            return range.contains("Person");
        }
        return range.contains("Organization");
    }

    private Subject requireVisible(String iri, CurrentUser user) {
        Subject subject = subjects.get(iri);
        if (subject == null) {
            throw new ArchiveNotFoundException("archive not found");
        }
        if (!isVisible(iri, subject, user)) {
            throw new ArchiveNotFoundException("archive not found");
        }
        return subject;
    }

    private Subject requireSubject(String iri) {
        Subject subject = subjects.get(iri);
        if (subject == null) {
            throw new ArchiveNotFoundException("archive not found");
        }
        return subject;
    }

    private Subject requireWritable(String iri, CurrentUser user) {
        Subject subject = subjects.get(iri);
        if (subject == null) {
            throw new ArchiveNotFoundException("archive not found");
        }
        if (isVisible(iri, subject, user) || subject.createdBy() == user.userId()) {
            return subject;
        }
        throw new ArchiveNotFoundException("archive not found");
    }

    private boolean isVisible(String iri, Subject subject, CurrentUser user) {
        List<ArchiveFact> facts = factsByIri.getOrDefault(iri, List.of());
        ArchiveView view = VisibilityFilter.apply(iri, subject.type(), facts, user);
        return VisibilityFilter.hasVisibleContent(view, user);
    }

    private void replaceLayerValues(
            String subjectIri,
            List<ArchiveFact> facts,
            Iterable<String> propertyIris,
            String layer,
            Long ownerUserId) {
        List<ArchiveFact> removed = new ArrayList<>();
        facts.removeIf(fact -> {
            boolean sameLayer = layer.equals(fact.layer());
            boolean sameOwner = ownerUserId == null
                ? fact.ownerUserId() == null
                : ownerUserId.equals(fact.ownerUserId());
            boolean sameProperty = false;
            for (String iri : propertyIris) {
                if (iri.equals(fact.propertyIri())) {
                    sameProperty = true;
                    break;
                }
            }
            boolean match = sameLayer && sameOwner && sameProperty;
            if (match) {
                removed.add(fact);
            }
            return match;
        });
        markDirty(subjectIri);
        for (ArchiveFact fact : removed) {
            removeReverse(subjectIri, fact.propertyIri(), fact.value(), fact.layer(), fact.ownerUserId());
        }
    }

    private void writeValues(
            String iri,
            String type,
            Map<String, Object> values,
            String layer,
            Long ownerUserId,
            List<ArchiveFact> facts) {
        markDirty(iri);
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            for (Object value : flatten(entry.getValue())) {
                ArchiveFact fact = ArchiveFact.PUBLIC.equals(layer)
                    ? ArchiveFact.publicValue(entry.getKey(), value)
                    : ArchiveFact.privateValue(entry.getKey(), value, ownerUserId);
                facts.add(fact);
                writeReverse(iri, type, entry.getKey(), value, layer, ownerUserId);
            }
        }
        if (values.containsKey(NAME_IRI) && ArchiveFact.PUBLIC.equals(layer)) {
            Subject current = subjects.get(iri);
            if (current != null) {
                subjects.put(iri, new Subject(iri, type, displayName(values), current.createdBy()));
            }
        }
    }

    private void writeReverse(
            String sourceIri,
            String sourceType,
            String propertyIri,
            Object value,
            String layer,
            Long ownerUserId) {
        String reverseIri = REVERSE_PROPERTIES.get(propertyIri);
        if (reverseIri == null || !(value instanceof String targetIri)) {
            return;
        }
        Subject target = subjects.get(targetIri);
        if (target == null) {
            return;
        }
        if ("Person".equals(sourceType) && !"Organization".equals(target.type())) {
            return;
        }
        if ("Organization".equals(sourceType) && !"Person".equals(target.type())
                && !"Organization".equals(target.type())) {
            return;
        }
        List<ArchiveFact> targetFacts = factsByIri.computeIfAbsent(targetIri, key -> new ArrayList<>());
        boolean exists = targetFacts.stream().anyMatch(fact ->
            reverseIri.equals(fact.propertyIri())
                && sourceIri.equals(fact.value())
                && layer.equals(fact.layer())
                && ((ownerUserId == null && fact.ownerUserId() == null)
                    || (ownerUserId != null && ownerUserId.equals(fact.ownerUserId()))));
        if (exists) {
            return;
        }
        markDirty(targetIri);
        targetFacts.add(ArchiveFact.PUBLIC.equals(layer)
            ? ArchiveFact.publicValue(reverseIri, sourceIri)
            : ArchiveFact.privateValue(reverseIri, sourceIri, ownerUserId));
    }

    private void removeReverse(
            String sourceIri,
            String propertyIri,
            Object value,
            String layer,
            Long ownerUserId) {
        String reverseIri = REVERSE_PROPERTIES.get(propertyIri);
        if (reverseIri == null || !(value instanceof String targetIri)) {
            return;
        }
        List<ArchiveFact> targetFacts = factsByIri.get(targetIri);
        if (targetFacts == null) {
            return;
        }
        markDirty(targetIri);
        targetFacts.removeIf(fact ->
            reverseIri.equals(fact.propertyIri())
                && sourceIri.equals(fact.value())
                && layer.equals(fact.layer())
                && ((ownerUserId == null && fact.ownerUserId() == null)
                    || (ownerUserId != null && ownerUserId.equals(fact.ownerUserId()))));
    }

    private static void requireName(Map<String, Object> values) {
        Object name = values.get(NAME_IRI);
        if (name == null) {
            throw new IllegalArgumentException("https://schema.org/name is required");
        }
        if (name instanceof Collection<?> collection) {
            boolean hasValue = collection.stream().anyMatch(item -> item != null && !String.valueOf(item).isBlank());
            if (!hasValue) {
                throw new IllegalArgumentException("https://schema.org/name is required");
            }
            return;
        }
        if (String.valueOf(name).isBlank()) {
            throw new IllegalArgumentException("https://schema.org/name is required");
        }
    }

    private void validateWritable(UiSchema schema, Map<String, Object> values) {
        Map<String, UiProperty> byIri = new LinkedHashMap<>();
        for (UiProperty property : schema.properties()) {
            byIri.put(property.iri(), property);
        }
        for (String iri : values.keySet()) {
            UiProperty property = byIri.get(iri);
            if (property == null) {
                throw new IllegalArgumentException("unknown property IRI: " + iri);
            }
            if (property.deprecated()) {
                throw new IllegalArgumentException("deprecated property IRI: " + iri);
            }
            validateValueType(property, values.get(iri));
        }
    }

    private void validateValueType(UiProperty property, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                validateScalarType(property, item);
            }
            return;
        }
        validateScalarType(property, value);
    }

    private void validateScalarType(UiProperty property, Object value) {
        if (value == null) {
            return;
        }
        String type = property.valueType() == null ? "string" : property.valueType();
        switch (type) {
            case "number" -> {
                if (!(value instanceof Number) && !isNumeric(String.valueOf(value))) {
                    throw new IllegalArgumentException(property.iri() + " must be a number");
                }
            }
            case "boolean" -> {
                if (!(value instanceof Boolean)
                    && !"true".equalsIgnoreCase(String.valueOf(value))
                    && !"false".equalsIgnoreCase(String.valueOf(value))) {
                    throw new IllegalArgumentException(property.iri() + " must be a boolean");
                }
            }
            case "date" -> {
                try {
                    java.time.LocalDate.parse(String.valueOf(value));
                } catch (RuntimeException ex) {
                    throw new IllegalArgumentException(property.iri() + " must be a date");
                }
            }
            case "object" -> {
                String text = String.valueOf(value);
                if (!text.startsWith("https://archive.local/id/")) {
                    throw new IllegalArgumentException(property.iri() + " must be an archive IRI");
                }
            }
            case "record" -> RecordValidator.validate(property, value);
            default -> {
                if (!(value instanceof String) && !(value instanceof Number) && !(value instanceof Boolean)) {
                    throw new IllegalArgumentException(property.iri() + " must be a string");
                }
            }
        }
    }

    private static boolean isNumeric(String value) {
        try {
            Double.parseDouble(value);
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private void validateRequired(UiSchema schema, Map<String, Object> values, boolean creating) {
        for (UiProperty property : schema.properties()) {
            if (!property.required() || property.deprecated()) {
                continue;
            }
            if (creating) {
                if (!hasPresentValue(values.get(property.iri()))) {
                    throw new IllegalArgumentException(property.iri() + " is required");
                }
            } else if (values.containsKey(property.iri()) && !hasPresentValue(values.get(property.iri()))) {
                throw new IllegalArgumentException(property.iri() + " is required");
            }
        }
    }

    private static boolean hasPresentValue(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().anyMatch(item -> item != null && !String.valueOf(item).isBlank());
        }
        return !String.valueOf(value).isBlank();
    }

    private void markDirty(String iri) {
        if (dirty != null) {
            dirty.add(iri);
        }
    }

    private void mutateAndPersist(Runnable mutation) {
        MemoryState backup = capture();
        dirty = new LinkedHashSet<>();
        try {
            mutation.run();
            persist();
        } catch (RuntimeException ex) {
            dirty = null;
            restore(backup);
            if (hybridStore != null) {
                try {
                    persistHybrid();
                } catch (RuntimeException ignored) {
                    factStore.replaceAllFacts(factsByIri);
                }
            }
            throw ex;
        } finally {
            dirty = null;
        }
    }

    private void notifyChanged() {
        notifyChanged(null);
    }

    private void notifyChanged(String iri) {
        changeListener.run();
        if (iri != null) {
            subjectChangeListener.accept(iri);
        }
    }

    private static void collapseValues(Map<String, List<Object>> buckets, Map<String, Object> target) {
        for (Map.Entry<String, List<Object>> entry : buckets.entrySet()) {
            List<Object> values = entry.getValue();
            if (values.size() == 1) {
                target.put(entry.getKey(), values.get(0));
            } else {
                target.put(entry.getKey(), List.copyOf(values));
            }
        }
    }

    private MemoryState capture() {
        Map<String, Subject> subjectCopy = new LinkedHashMap<>(subjects);
        Map<String, List<ArchiveFact>> factCopy = new LinkedHashMap<>();
        for (Map.Entry<String, List<ArchiveFact>> entry : factsByIri.entrySet()) {
            factCopy.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return new MemoryState(subjectCopy, factCopy, new ArrayList<>(audits));
    }

    private void restore(MemoryState state) {
        subjects.clear();
        subjects.putAll(state.subjects());
        factsByIri.clear();
        factsByIri.putAll(state.facts());
        audits.clear();
        audits.addAll(state.audits());
    }

    private static List<Object> flatten(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof Collection<?> collection) {
            List<Object> items = new ArrayList<>();
            for (Object item : collection) {
                if (item != null) {
                    items.add(item);
                }
            }
            return items;
        }
        if (value instanceof Object[] array) {
            List<Object> items = new ArrayList<>();
            for (Object item : array) {
                if (item != null) {
                    items.add(item);
                }
            }
            return items;
        }
        return List.of(value);
    }

    private static Map<String, Object> visibleListValues(ArchiveView view, CurrentUser user) {
        Map<String, Object> values = new LinkedHashMap<>();
        mergeVisibleValues(values, view.publicValues());
        mergeVisibleValues(values, view.privateValues());
        if (user != null && user.isAdmin() && view.adminPrivateByUser() != null) {
            for (Map<String, Object> extra : view.adminPrivateByUser().values()) {
                mergeVisibleValues(values, extra);
            }
        }
        return values;
    }

    private static void mergeVisibleValues(Map<String, Object> target, Map<String, Object> source) {
        if (source == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (entry.getValue() == null || target.containsKey(entry.getKey())) {
                continue;
            }
            target.put(entry.getKey(), entry.getValue());
        }
    }

    private static String visibleDisplayName(ArchiveView view, CurrentUser user) {
        String publicName = displayName(view.publicValues());
        if (!publicName.isBlank()) {
            return publicName;
        }
        String ownPrivateName = displayName(view.privateValues());
        if (!ownPrivateName.isBlank()) {
            return ownPrivateName;
        }
        if (user != null && user.isAdmin() && view.adminPrivateByUser() != null) {
            for (Map<String, Object> values : view.adminPrivateByUser().values()) {
                String name = displayName(values);
                if (!name.isBlank()) {
                    return name;
                }
            }
        }
        return "";
    }

    private static String displayName(Map<String, Object> values) {
        Object name = values.get(NAME_IRI);
        if (name == null) {
            return "";
        }
        if (name instanceof Collection<?> collection && !collection.isEmpty()) {
            return String.valueOf(collection.iterator().next());
        }
        return String.valueOf(name);
    }

    private static String newIri(String type) {
        String uuid = UUID.randomUUID().toString();
        return "Person".equals(type) ? PERSON_IRI_PREFIX + uuid : ORG_IRI_PREFIX + uuid;
    }

    private static String requireType(String type) {
        if ("Person".equals(type) || "Organization".equals(type)) {
            return type;
        }
        throw new IllegalArgumentException("type must be Person or Organization");
    }

    private static String requireLayer(String layer) {
        if (ArchiveFact.PUBLIC.equals(layer) || ArchiveFact.PRIVATE.equals(layer)) {
            return layer;
        }
        throw new IllegalArgumentException("layer must be public or private");
    }

    private static String normalizeMatchValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                String normalized = normalizeMatchValue(item);
                if (!normalized.isEmpty()) {
                    return normalized;
                }
            }
            return "";
        }
        return String.valueOf(value).trim().toLowerCase();
    }

    private void persist() {
        if (hybridStore != null) {
            persistHybrid();
            return;
        }
        if (storeFile == null) {
            return;
        }
        try {
            Files.createDirectories(storeFile.getParent());
            StoreSnapshot snapshot = new StoreSnapshot();
            snapshot.subjects = new ArrayList<>();
            for (Subject subject : subjects.values()) {
                snapshot.subjects.add(new SubjectSnapshot(
                    subject.iri(), subject.type(), subject.displayName(), subject.createdBy()));
            }
            snapshot.facts = new LinkedHashMap<>();
            for (Map.Entry<String, List<ArchiveFact>> entry : factsByIri.entrySet()) {
                List<FactSnapshot> facts = new ArrayList<>();
                for (ArchiveFact fact : entry.getValue()) {
                    facts.add(new FactSnapshot(fact.propertyIri(), fact.value(), fact.layer(), fact.ownerUserId()));
                }
                snapshot.facts.put(entry.getKey(), facts);
            }
            snapshot.audits = new ArrayList<>();
            for (ArchiveAuditRecord audit : audits) {
                snapshot.audits.add(new AuditSnapshot(
                    audit.operatorUserId(), audit.targetUserId(), audit.subjectIri(),
                    audit.time() == null ? null : audit.time().toString()));
            }
            Path temp = storeFile.resolveSibling(storeFile.getFileName() + ".tmp");
            mapper.writeValue(temp.toFile(), snapshot);
            atomicReplace(temp, storeFile);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist archives: " + ex.getMessage(), ex);
        }
    }

    private static void atomicReplace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void persistHybrid() {
        Collection<String> targets = dirty != null ? dirty : subjects.keySet();
        Map<String, List<ArchiveFact>> factBatch = new LinkedHashMap<>();
        List<PostgresArchiveRepository.SubjectRow> subjectRows = new ArrayList<>();
        Map<String, List<PostgresArchiveRepository.FactAlign>> alignBatch = new LinkedHashMap<>();
        for (String iri : targets) {
            Subject subject = subjects.get(iri);
            if (subject == null) {
                continue;
            }
            List<ArchiveFact> current = new ArrayList<>(factsByIri.getOrDefault(iri, List.of()));
            factBatch.put(iri, current);
            List<PostgresArchiveRepository.FactAlign> facts = new ArrayList<>();
            for (ArchiveFact fact : current) {
                facts.add(new PostgresArchiveRepository.FactAlign(
                    fact.propertyIri(), fact.value(), fact.layer(), fact.ownerUserId()));
            }
            subjectRows.add(new PostgresArchiveRepository.SubjectRow(
                subject.iri(), subject.type(), subject.displayName(), subject.createdBy()));
            alignBatch.put(iri, facts);
        }
        factStore.replaceFactsBatch(factBatch);
        archiveRepository.upsertBatch(subjectRows, alignBatch);
        if (dirty != null) {
            return;
        }
        java.util.Set<String> current = new java.util.LinkedHashSet<>(subjects.keySet());
        for (PostgresArchiveRepository.SubjectRow existing : archiveRepository.loadSubjects()) {
            if (!current.contains(existing.iri())) {
                archiveRepository.delete(existing.iri());
                factStore.deleteSubject(existing.iri());
            }
        }
    }

    private void loadHybrid() {
        subjects.clear();
        factsByIri.clear();
        audits.clear();
        for (PostgresArchiveRepository.SubjectRow subject : archiveRepository.loadSubjects()) {
            subjects.put(subject.iri(), new Subject(subject.iri(), subject.type(), subject.displayName(), subject.createdBy()));
        }
        factsByIri.putAll(factStore.readAllFacts());
    }

    private void load() {
        if (hybridStore != null) {
            loadHybrid();
            return;
        }
        if (storeFile == null || !Files.exists(storeFile)) {
            return;
        }
        try {
            StoreSnapshot snapshot = mapper.readValue(storeFile.toFile(), StoreSnapshot.class);
            subjects.clear();
            factsByIri.clear();
            audits.clear();
            if (snapshot.subjects != null) {
                for (SubjectSnapshot subject : snapshot.subjects) {
                    subjects.put(subject.iri, new Subject(subject.iri, subject.type, subject.displayName, subject.createdBy));
                }
            }
            if (snapshot.facts != null) {
                for (Map.Entry<String, List<FactSnapshot>> entry : snapshot.facts.entrySet()) {
                    List<ArchiveFact> facts = new ArrayList<>();
                    if (entry.getValue() != null) {
                        for (FactSnapshot fact : entry.getValue()) {
                            facts.add(new ArchiveFact(fact.propertyIri, fact.value, fact.layer, fact.ownerUserId));
                        }
                    }
                    factsByIri.put(entry.getKey(), facts);
                }
            }
            if (snapshot.audits != null) {
                for (AuditSnapshot audit : snapshot.audits) {
                    Instant time = audit.time == null || audit.time.isBlank() ? Instant.EPOCH : Instant.parse(audit.time);
                    audits.add(new ArchiveAuditRecord(audit.operatorUserId, audit.targetUserId, audit.subjectIri, time));
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("failed to load archives: " + ex.getMessage(), ex);
        }
    }

    private record Subject(String iri, String type, String displayName, long createdBy) {
    }

    public record IndexedArchive(String iri, String type, long createdBy, List<IndexedFact> facts) {
    }

    public record IndexedFact(String propertyIri, Object value, String layer, Long ownerUserId) {
        public boolean isPublic() {
            return ArchiveFact.PUBLIC.equals(layer);
        }

        public boolean isPrivate() {
            return ArchiveFact.PRIVATE.equals(layer);
        }
    }

    private record MemoryState(
        Map<String, Subject> subjects,
        Map<String, List<ArchiveFact>> facts,
        List<ArchiveAuditRecord> audits
    ) {
    }

    private record SubjectState(Subject subject, List<ArchiveFact> facts) {
    }

    private static final class StoreSnapshot {
        public List<SubjectSnapshot> subjects;
        public Map<String, List<FactSnapshot>> facts;
        public List<AuditSnapshot> audits;
    }

    private static final class SubjectSnapshot {
        public String iri;
        public String type;
        public String displayName;
        public long createdBy;

        public SubjectSnapshot() {
        }

        public SubjectSnapshot(String iri, String type, String displayName, long createdBy) {
            this.iri = iri;
            this.type = type;
            this.displayName = displayName;
            this.createdBy = createdBy;
        }
    }

    private static final class FactSnapshot {
        public String propertyIri;
        public Object value;
        public String layer;
        public Long ownerUserId;

        public FactSnapshot() {
        }

        public FactSnapshot(String propertyIri, Object value, String layer, Long ownerUserId) {
            this.propertyIri = propertyIri;
            this.value = value;
            this.layer = layer;
            this.ownerUserId = ownerUserId;
        }
    }

    private static final class AuditSnapshot {
        public long operatorUserId;
        public long targetUserId;
        public String subjectIri;
        public String time;

        public AuditSnapshot() {
        }

        public AuditSnapshot(long operatorUserId, long targetUserId, String subjectIri, String time) {
            this.operatorUserId = operatorUserId;
            this.targetUserId = targetUserId;
            this.subjectIri = subjectIri;
            this.time = time;
        }
    }
}

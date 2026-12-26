package com.archive.archive;

import com.archive.ontology.OntologyService;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;
import com.archive.platform.CurrentUser;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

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

    public ArchiveService(OntologyService ontologyService) {
        this.ontologyService = ontologyService;
    }

    public static ArchiveService inMemory() {
        return new ArchiveService(OntologyService.loadDefault());
    }

    public synchronized String create(String type, Map<String, Object> publicValues, CurrentUser user) {
        String normalizedType = requireType(type);
        Map<String, Object> values = publicValues == null ? Map.of() : publicValues;
        validateWritable(normalizedType, values);
        String iri = newIri(normalizedType);
        subjects.put(iri, new Subject(iri, normalizedType, displayName(values), user.userId()));
        List<ArchiveFact> facts = new ArrayList<>();
        factsByIri.put(iri, facts);
        writeValues(iri, normalizedType, values, ArchiveFact.PUBLIC, null, facts);
        return iri;
    }

    public synchronized void putPrivate(String iri, Map<String, Object> values, CurrentUser user) {
        Subject subject = requireWritable(iri, user);
        Map<String, Object> incoming = values == null ? Map.of() : values;
        validateWritable(subject.type(), incoming);
        List<ArchiveFact> facts = factsByIri.computeIfAbsent(iri, key -> new ArrayList<>());
        replaceLayerValues(iri, facts, incoming.keySet(), ArchiveFact.PRIVATE, user.userId());
        writeValues(iri, subject.type(), incoming, ArchiveFact.PRIVATE, user.userId(), facts);
    }

    public synchronized void putPublic(String iri, Map<String, Object> values, CurrentUser user) {
        Subject subject = requireWritable(iri, user);
        Map<String, Object> incoming = values == null ? Map.of() : values;
        validateWritable(subject.type(), incoming);
        List<ArchiveFact> facts = factsByIri.computeIfAbsent(iri, key -> new ArrayList<>());
        replaceLayerValues(iri, facts, incoming.keySet(), ArchiveFact.PUBLIC, null);
        writeValues(iri, subject.type(), incoming, ArchiveFact.PUBLIC, null, facts);
    }

    public synchronized List<ArchiveAuditRecord> auditRecords() {
        return List.copyOf(audits);
    }

    public synchronized ArchiveView getVisible(String iri, CurrentUser user) {
        Subject subject = requireVisible(iri, user);
        List<ArchiveFact> facts = factsByIri.getOrDefault(iri, List.of());
        ArchiveView view = VisibilityFilter.apply(iri, subject.type(), facts, user);
        recordAdminPrivateViews(iri, user, view);
        return view;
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
            views.add(new ArchiveListItem(subject.iri(), subject.type(), view.publicValues()));
        }
        views.sort((left, right) -> left.iri().compareTo(right.iri()));
        return views;
    }

    public synchronized Map<String, List<ArchiveOption>> objectOptions(String type, CurrentUser user) {
        UiSchema schema = ontologyService.uiSchema(requireType(type));
        Map<String, List<ArchiveOption>> options = new LinkedHashMap<>();
        for (UiProperty property : schema.properties()) {
            if (!"object".equals(property.valueType()) || property.deprecated()) {
                continue;
            }
            options.put(property.iri(), optionsForRange(ontologyService.objectRange(property.iri()), user));
        }
        return options;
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

    private void recordAdminPrivateViews(String iri, CurrentUser user, ArchiveView view) {
        if (!user.isAdmin()) {
            return;
        }
        Instant now = Instant.now();
        for (String ownerKey : view.adminPrivateByUser().keySet()) {
            long targetUserId = Long.parseLong(ownerKey);
            if (targetUserId == user.userId()) {
                continue;
            }
            audits.add(new ArchiveAuditRecord(user.userId(), targetUserId, iri, now));
        }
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
        targetFacts.removeIf(fact ->
            reverseIri.equals(fact.propertyIri())
                && sourceIri.equals(fact.value())
                && layer.equals(fact.layer())
                && ((ownerUserId == null && fact.ownerUserId() == null)
                    || (ownerUserId != null && ownerUserId.equals(fact.ownerUserId()))));
    }

    private void validateWritable(String type, Map<String, Object> values) {
        UiSchema schema = ontologyService.uiSchema(type);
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
        }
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

    private record Subject(String iri, String type, String displayName, long createdBy) {
    }
}

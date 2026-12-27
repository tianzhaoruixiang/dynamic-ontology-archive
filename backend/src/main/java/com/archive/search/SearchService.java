package com.archive.search;

import com.archive.archive.ArchiveListItem;
import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.archive.store.PostgresArchiveRepository;
import com.archive.tag.TagService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class SearchService {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    private static final String PERSON_IRI_PREFIX = "https://archive.local/id/person/";
    private static final String ORG_IRI_PREFIX = "https://archive.local/id/org/";
    private static final Set<String> ALWAYS_SEARCHABLE = Set.of(
        "https://schema.org/name",
        "https://schema.org/alternateName"
    );

    private final ArchiveService archiveService;
    private final TagService tagService;
    private final OntologyService ontologyService;
    private final Path storeFile;
    private PostgresArchiveRepository archiveRepository;
    private final ObjectMapper mapper;
    private final Object refreshLock = new Object();
    private final Map<String, SearchDocument> documents = new LinkedHashMap<>();

    private SearchService(
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            Path storeFile) {
        this.archiveService = archiveService;
        this.tagService = tagService;
        this.ontologyService = ontologyService;
        this.storeFile = storeFile;
        this.mapper = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(SerializationFeature.INDENT_OUTPUT);
    }

    public static SearchService inMemory(
            ArchiveService archiveService, TagService tagService, OntologyService ontologyService) {
        SearchService service = new SearchService(archiveService, tagService, ontologyService, null);
        service.refreshAll();
        return service;
    }

    public static SearchService persistent(
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            Path dataDir) {
        if (dataDir == null) {
            throw new IllegalArgumentException("data directory is required");
        }
        SearchService service = new SearchService(
            archiveService, tagService, ontologyService, dataDir.resolve("search.json"));
        service.load();
        service.refreshAll();
        return service;
    }

    public static SearchService open(
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            HybridStore store) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        SearchService service = new SearchService(archiveService, tagService, ontologyService, null);
        service.archiveRepository = new PostgresArchiveRepository(store.jdbc());
        service.refreshAll();
        return service;
    }

    public void refreshAll() {
        synchronized (refreshLock) {
            List<ArchiveService.IndexedArchive> archives = archiveService.indexedArchives();
            List<TagService.IndexedAssignment> assignments = tagService.indexedAssignments();
            Map<String, List<TagService.IndexedAssignment>> tagsByArchive = new LinkedHashMap<>();
            for (TagService.IndexedAssignment assignment : assignments) {
                tagsByArchive.computeIfAbsent(assignment.archiveIri(), key -> new ArrayList<>()).add(assignment);
            }
            Map<String, SearchDocument> next = new LinkedHashMap<>();
            for (ArchiveService.IndexedArchive archive : archives) {
                next.put(archive.iri(), new SearchDocument(
                    archive.iri(),
                    archive.type(),
                    archive.createdBy(),
                    List.copyOf(archive.facts()),
                    List.copyOf(tagsByArchive.getOrDefault(archive.iri(), List.of()))
                ));
            }
            synchronized (this) {
                documents.clear();
                documents.putAll(next);
                persist();
            }
        }
    }

    public SearchPage search(String type, String q, String tag, int page, int size, CurrentUser user) {
        return search(type, q, tag, null, Map.of(), page, size, user);
    }

    public SearchPage search(
            String type,
            String q,
            String tag,
            String relatedIri,
            Map<String, String> filters,
            int page,
            int size,
            CurrentUser user) {
        if (user == null) {
            throw new IllegalArgumentException("user is required");
        }
        String normalizedType = requireType(type);
        int normalizedPage = page <= 0 ? 1 : page;
        int normalizedSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        String needle = normalize(q);
        List<String> tagIds = parseTagIds(tag);
        for (String tagId : tagIds) {
            if (!tagService.canSee(tagId, user)) {
                return new SearchPage(List.of(), 0, normalizedPage, normalizedSize);
            }
        }
        Map<String, String> propertyFilters = filters == null ? Map.of() : filters;
        Set<String> searchable = searchableIris(normalizedType);
        List<ArchiveListItem> matched = new ArrayList<>();
        List<String> privateHits = new ArrayList<>();
        synchronized (this) {
            java.util.Set<String> postgresIris = null;
            if (archiveRepository != null) {
                postgresIris = new java.util.LinkedHashSet<>(archiveRepository.listIrisByType(normalizedType));
                if (!needle.isEmpty()) {
                    java.util.Set<String> hits = new java.util.LinkedHashSet<>(
                        archiveRepository.findIrisByDisplayNamePrefix(normalizedType, needle));
                    hits.addAll(archiveRepository.findIrisByAlignmentPrefix(normalizedType, needle));
                    postgresIris.retainAll(hits);
                }
            }
            for (SearchDocument document : documents.values()) {
                if (!normalizedType.equals(document.type())) {
                    continue;
                }
                if (postgresIris != null && !postgresIris.contains(document.iri())
                        && !matchesQuery(document, needle, searchable, user)
                        && propertyFilters.isEmpty()) {
                    continue;
                }
                if (!isVisible(document, user)) {
                    continue;
                }
                if (!matchesQuery(document, needle, searchable, user)) {
                    continue;
                }
                if (!matchesFilters(document, propertyFilters, searchable, user)) {
                    continue;
                }
                if (!matchesTags(document, tagIds, user)) {
                    continue;
                }
                if (!matchesRelated(document, relatedIri, user)) {
                    continue;
                }
                Map<String, Object> values = publicValues(document);
                VisibleDisplayName visibleName = visibleDisplayName(document, user, values);
                matched.add(new ArchiveListItem(
                    document.iri(),
                    document.type(),
                    values,
                    visibleName.value()
                ));
                if (visibleName.fromOthersPrivate()) {
                    privateHits.add(document.iri());
                }
                if (user.isAdmin() && dependsOnOthersPrivateFacts(
                        document, needle, propertyFilters, relatedIri, searchable, user)
                    && !privateHits.contains(document.iri())) {
                    privateHits.add(document.iri());
                }
            }
        }
        for (String iri : privateHits) {
            archiveService.recordAdminPrivateSearch(iri, user);
        }
        matched.sort((left, right) -> left.iri().compareTo(right.iri()));
        int total = matched.size();
        int from = Math.min((normalizedPage - 1) * normalizedSize, total);
        int to = Math.min(from + normalizedSize, total);
        return new SearchPage(List.copyOf(matched.subList(from, to)), total, normalizedPage, normalizedSize);
    }

    private static boolean dependsOnOthersPrivateFacts(
            SearchDocument document,
            String needle,
            Map<String, String> filters,
            String relatedIri,
            Set<String> searchable,
            CurrentUser user) {
        boolean hasOthersPrivate = false;
        for (ArchiveService.IndexedFact fact : document.facts()) {
            if (fact.isPrivate() && fact.ownerUserId() != null && fact.ownerUserId() != user.userId()) {
                hasOthersPrivate = true;
                break;
            }
        }
        if (!hasOthersPrivate) {
            return false;
        }
        boolean publicQuery = matchesQuery(document, needle, searchable, user, true);
        boolean publicFilters = matchesFilters(document, filters, searchable, user, true);
        boolean publicRelated = matchesRelated(document, relatedIri, user, true);
        return !(publicQuery && publicFilters && publicRelated);
    }

    private Set<String> searchableIris(String type) {
        UiSchema schema = ontologyService.uiSchema(type);
        Set<String> iris = new LinkedHashSet<>(ALWAYS_SEARCHABLE);
        for (UiProperty property : schema.properties()) {
            if (property.searchable() && !property.deprecated()) {
                iris.add(property.iri());
            }
        }
        return iris;
    }

    private static boolean isVisible(SearchDocument document, CurrentUser user) {
        boolean publicContent = false;
        boolean ownPrivate = false;
        boolean adminPrivate = false;
        for (ArchiveService.IndexedFact fact : document.facts()) {
            if (fact.isPublic()) {
                publicContent = true;
            } else if (fact.isPrivate() && fact.ownerUserId() != null) {
                if (fact.ownerUserId() == user.userId()) {
                    ownPrivate = true;
                }
                if (user.isAdmin()) {
                    adminPrivate = true;
                }
            }
        }
        return publicContent || ownPrivate || adminPrivate;
    }

    private static boolean matchesQuery(
            SearchDocument document, String needle, Set<String> searchable, CurrentUser user) {
        return matchesQuery(document, needle, searchable, user, false);
    }

    private static boolean matchesQuery(
            SearchDocument document,
            String needle,
            Set<String> searchable,
            CurrentUser user,
            boolean publicOnly) {
        if (needle.isEmpty()) {
            return true;
        }
        for (ArchiveService.IndexedFact fact : document.facts()) {
            if (!searchable.contains(fact.propertyIri()) || !factVisible(fact, user, publicOnly)) {
                continue;
            }
            if (normalize(fact.value()).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesFilters(
            SearchDocument document,
            Map<String, String> filters,
            Set<String> searchable,
            CurrentUser user) {
        return matchesFilters(document, filters, searchable, user, false);
    }

    private static boolean matchesFilters(
            SearchDocument document,
            Map<String, String> filters,
            Set<String> searchable,
            CurrentUser user,
            boolean publicOnly) {
        for (Map.Entry<String, String> entry : filters.entrySet()) {
            String propertyIri = entry.getKey();
            String needle = normalize(entry.getValue());
            if (propertyIri == null || propertyIri.isBlank() || needle.isEmpty()) {
                continue;
            }
            if (!searchable.contains(propertyIri)) {
                return false;
            }
            boolean matched = false;
            for (ArchiveService.IndexedFact fact : document.facts()) {
                if (propertyIri.equals(fact.propertyIri())
                        && factVisible(fact, user, publicOnly)
                        && normalize(fact.value()).contains(needle)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                return false;
            }
        }
        return true;
    }

    private static List<String> parseTagIds(String tag) {
        if (tag == null || tag.isBlank()) {
            return List.of();
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (String part : tag.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                ids.add(trimmed);
            }
        }
        return List.copyOf(ids);
    }

    private static boolean matchesTags(SearchDocument document, List<String> tagIds, CurrentUser user) {
        for (String tagId : tagIds) {
            if (!matchesTag(document, tagId, user)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesTag(SearchDocument document, String tagId, CurrentUser user) {
        if (tagId == null) {
            return true;
        }
        for (TagService.IndexedAssignment assignment : document.tags()) {
            if (!tagId.equals(assignment.tagId())) {
                continue;
            }
            if (assignmentVisible(assignment, user)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesRelated(SearchDocument document, String relatedIri, CurrentUser user) {
        return matchesRelated(document, relatedIri, user, false);
    }

    private static boolean matchesRelated(
            SearchDocument document, String relatedIri, CurrentUser user, boolean publicOnly) {
        if (relatedIri == null || relatedIri.isBlank()) {
            return true;
        }
        String related = relatedIri.trim();
        boolean expectOrg = "Person".equals(document.type());
        for (ArchiveService.IndexedFact fact : document.facts()) {
            if (!factVisible(fact, user, publicOnly) || !(fact.value() instanceof String value)) {
                continue;
            }
            if (!related.equals(value)) {
                continue;
            }
            if (expectOrg && value.startsWith(ORG_IRI_PREFIX)) {
                return true;
            }
            if (!expectOrg && value.startsWith(PERSON_IRI_PREFIX)) {
                return true;
            }
        }
        return false;
    }

    private static VisibleDisplayName visibleDisplayName(
            SearchDocument document, CurrentUser user, Map<String, Object> publicValues) {
        String publicName = firstName(publicValues.get("https://schema.org/name"));
        if (!publicName.isBlank()) {
            return new VisibleDisplayName(publicName, false);
        }
        String ownPrivateName = "";
        String othersPrivateName = "";
        for (ArchiveService.IndexedFact fact : document.facts()) {
            if (!"https://schema.org/name".equals(fact.propertyIri()) || !fact.isPrivate()) {
                continue;
            }
            String name = firstName(fact.value());
            if (name.isBlank()) {
                continue;
            }
            if (fact.ownerUserId() != null && fact.ownerUserId() == user.userId()) {
                ownPrivateName = name;
            } else if (user.isAdmin() && fact.ownerUserId() != null) {
                othersPrivateName = name;
            }
        }
        if (!ownPrivateName.isBlank()) {
            return new VisibleDisplayName(ownPrivateName, false);
        }
        if (!othersPrivateName.isBlank()) {
            return new VisibleDisplayName(othersPrivateName, true);
        }
        return new VisibleDisplayName("", false);
    }

    private static String firstName(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof List<?> list && !list.isEmpty()) {
            return String.valueOf(list.get(0)).trim();
        }
        return String.valueOf(value).trim();
    }

    private record VisibleDisplayName(String value, boolean fromOthersPrivate) {
    }

    private static Map<String, Object> publicValues(SearchDocument document) {
        Map<String, List<Object>> buckets = new LinkedHashMap<>();
        for (ArchiveService.IndexedFact fact : document.facts()) {
            if (fact.isPublic()) {
                buckets.computeIfAbsent(fact.propertyIri(), key -> new ArrayList<>()).add(fact.value());
            }
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<String, List<Object>> entry : buckets.entrySet()) {
            List<Object> items = entry.getValue();
            if (items.size() == 1) {
                values.put(entry.getKey(), items.get(0));
            } else {
                values.put(entry.getKey(), List.copyOf(items));
            }
        }
        return values;
    }

    private static boolean factVisible(ArchiveService.IndexedFact fact, CurrentUser user) {
        return factVisible(fact, user, false);
    }

    private static boolean factVisible(ArchiveService.IndexedFact fact, CurrentUser user, boolean publicOnly) {
        if (fact.isPublic()) {
            return true;
        }
        if (publicOnly || !fact.isPrivate() || fact.ownerUserId() == null) {
            return false;
        }
        return user.isAdmin() || fact.ownerUserId() == user.userId();
    }

    private static boolean assignmentVisible(TagService.IndexedAssignment assignment, CurrentUser user) {
        if ("public".equals(assignment.layer())) {
            return true;
        }
        if (!"private".equals(assignment.layer()) || assignment.ownerUserId() == null) {
            return false;
        }
        return user.isAdmin() || assignment.ownerUserId() == user.userId();
    }

    private static String requireType(String type) {
        if ("Person".equals(type) || "Organization".equals(type)) {
            return type;
        }
        throw new IllegalArgumentException("type must be Person or Organization");
    }

    private static String normalize(Object value) {
        if (value == null) {
            return "";
        }
        return String.valueOf(value).trim().toLowerCase(Locale.ROOT);
    }

    private void persist() {
        if (storeFile == null) {
            return;
        }
        try {
            Files.createDirectories(storeFile.getParent());
            StoreSnapshot snapshot = new StoreSnapshot();
            snapshot.documents = new ArrayList<>();
            for (SearchDocument document : documents.values()) {
                DocumentSnapshot item = new DocumentSnapshot();
                item.iri = document.iri();
                item.type = document.type();
                item.createdBy = document.createdBy();
                item.facts = new ArrayList<>();
                for (ArchiveService.IndexedFact fact : document.facts()) {
                    item.facts.add(new FactSnapshot(fact.propertyIri(), fact.value(), fact.layer(), fact.ownerUserId()));
                }
                item.tags = new ArrayList<>();
                for (TagService.IndexedAssignment assignment : document.tags()) {
                    item.tags.add(new TagSnapshot(
                        assignment.archiveIri(), assignment.tagId(), assignment.layer(), assignment.ownerUserId()));
                }
                snapshot.documents.add(item);
            }
            Path temp = storeFile.resolveSibling(storeFile.getFileName() + ".tmp");
            mapper.writeValue(temp.toFile(), snapshot);
            atomicReplace(temp, storeFile);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist search projection: " + ex.getMessage(), ex);
        }
    }

    private static void atomicReplace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void load() {
        if (storeFile == null || !Files.exists(storeFile)) {
            return;
        }
        try {
            StoreSnapshot snapshot = mapper.readValue(storeFile.toFile(), StoreSnapshot.class);
            documents.clear();
            if (snapshot.documents == null) {
                return;
            }
            for (DocumentSnapshot item : snapshot.documents) {
                List<ArchiveService.IndexedFact> facts = new ArrayList<>();
                if (item.facts != null) {
                    for (FactSnapshot fact : item.facts) {
                        facts.add(new ArchiveService.IndexedFact(
                            fact.propertyIri, fact.value, fact.layer, fact.ownerUserId));
                    }
                }
                List<TagService.IndexedAssignment> tags = new ArrayList<>();
                if (item.tags != null) {
                    for (TagSnapshot tag : item.tags) {
                        tags.add(new TagService.IndexedAssignment(
                            tag.archiveIri, tag.tagId, tag.layer, tag.ownerUserId));
                    }
                }
                documents.put(item.iri, new SearchDocument(
                    item.iri, item.type, item.createdBy, List.copyOf(facts), List.copyOf(tags)));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("failed to load search projection: " + ex.getMessage(), ex);
        }
    }

    private record SearchDocument(
        String iri,
        String type,
        long createdBy,
        List<ArchiveService.IndexedFact> facts,
        List<TagService.IndexedAssignment> tags
    ) {
    }

    private static final class StoreSnapshot {
        public List<DocumentSnapshot> documents;
    }

    private static final class DocumentSnapshot {
        public String iri;
        public String type;
        public long createdBy;
        public List<FactSnapshot> facts;
        public List<TagSnapshot> tags;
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

    private static final class TagSnapshot {
        public String archiveIri;
        public String tagId;
        public String layer;
        public Long ownerUserId;

        public TagSnapshot() {
        }

        public TagSnapshot(String archiveIri, String tagId, String layer, Long ownerUserId) {
            this.archiveIri = archiveIri;
            this.tagId = tagId;
            this.layer = layer;
            this.ownerUserId = ownerUserId;
        }
    }
}

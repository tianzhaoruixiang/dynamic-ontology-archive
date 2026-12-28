package com.archive.tag;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.archive.store.PostgresTagRepository;
import com.archive.store.Tdb2FactStore;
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
import java.util.UUID;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class TagService {
    private final ArchiveService archiveService;
    private final Map<String, Tag> tags = new ConcurrentHashMap<>();
    private final Map<String, List<Grant>> grantsByTag = new ConcurrentHashMap<>();
    private final List<Assignment> assignments = new CopyOnWriteArrayList<>();
    private final List<TagAuditRecord> audits = new CopyOnWriteArrayList<>();
    private final Set<Suppression> suppressions = ConcurrentHashMap.newKeySet();
    private final Path storeFile;
    private final HybridStore hybridStore;
    private final PostgresTagRepository tagRepository;
    private final Tdb2FactStore factStore;
    private final ObjectMapper mapper;
    private volatile Runnable changeListener = () -> {
    };
    private volatile java.util.function.Consumer<String> subjectChangeListener = iri -> {
    };

    public TagService(ArchiveService archiveService) {
        this(archiveService, null);
    }

    private TagService(ArchiveService archiveService, Path storeFile) {
        this(archiveService, storeFile, null);
    }

    private TagService(ArchiveService archiveService, Path storeFile, HybridStore hybridStore) {
        this.archiveService = archiveService;
        this.storeFile = storeFile;
        this.hybridStore = hybridStore;
        this.tagRepository = hybridStore == null ? null : new PostgresTagRepository(hybridStore.jdbc());
        this.factStore = hybridStore == null ? null : new Tdb2FactStore(hybridStore.dataset());
        this.mapper = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(SerializationFeature.INDENT_OUTPUT);
    }

    public static TagService inMemory() {
        return inMemory(ArchiveService.inMemory());
    }

    public static TagService inMemory(ArchiveService archiveService) {
        return new TagService(archiveService);
    }

    public static TagService open(ArchiveService archiveService, HybridStore store) {
        if (archiveService == null) {
            throw new IllegalArgumentException("archive service is required");
        }
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        TagService service = new TagService(archiveService, null, store);
        service.loadHybrid();
        return service;
    }

    public synchronized void reloadFromStore() {
        if (hybridStore != null) {
            loadHybrid();
        }
    }

    public static TagService persistent(ArchiveService archiveService, Path dataDir) {
        if (dataDir == null) {
            throw new IllegalArgumentException("data directory is required");
        }
        TagService service = new TagService(archiveService, dataDir.resolve("tags.json"));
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

    public Tag create(String name, CurrentUser user) {
        return createWithId(UUID.randomUUID().toString(), name, user);
    }

    public Tag createWithId(String id, String name, CurrentUser user) {
        requireUser(user);
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("tag id is required");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("tag name is required");
        }
        Tag tag;
        synchronized (this) {
            if (tags.containsKey(id)) {
                throw new IllegalArgumentException("tag id already exists");
            }
            tag = new Tag(id, name.trim(), user.userId(), false);
            mutateAndPersist(() -> {
                tags.put(tag.id(), tag);
                grantsByTag.put(tag.id(), new ArrayList<>());
            });
        }
        notifyChanged();
        return tag;
    }

    public synchronized List<IndexedAssignment> indexedAssignments() {
        List<IndexedAssignment> indexed = new ArrayList<>();
        for (Assignment assignment : assignments) {
            indexed.add(new IndexedAssignment(
                assignment.archiveIri(), assignment.tagId(), assignment.layer(), assignment.ownerUserId()));
        }
        return List.copyOf(indexed);
    }

    public void grant(String tagId, String subjectType, String subjectId, CurrentUser user) {
        requireUser(user);
        String type = normalizeSubjectType(subjectType);
        if (subjectId == null || subjectId.isBlank()) {
            throw new IllegalArgumentException("subjectId is required");
        }
        synchronized (this) {
            Tag tag = requireTag(tagId);
            requireManage(tag, user);
            mutateAndPersist(() -> {
                List<Grant> grants = grantsByTag.computeIfAbsent(tag.id(), key -> new ArrayList<>());
                boolean exists = grants.stream().anyMatch(grant ->
                    type.equals(grant.subjectType()) && subjectId.equals(grant.subjectId()));
                if (!exists) {
                    grants.add(new Grant(tag.id(), type, subjectId));
                }
            });
        }
        notifyChanged();
    }

    public void tagArchive(String archiveIri, String tagId, String layer, CurrentUser user) {
        requireUser(user);
        String normalizedLayer = normalizeLayer(layer);
        archiveService.getVisible(archiveIri, user);
        if ("private".equals(normalizedLayer) && !canTagPrivateLayer(archiveIri, user)) {
            throw new IllegalArgumentException("private layer is required");
        }
        synchronized (this) {
            Tag tag = requireVisibleTag(tagId, user);
            mutateAndPersist(() -> {
                Long ownerUserId = "private".equals(normalizedLayer) ? user.userId() : null;
                boolean exists = assignments.stream().anyMatch(assignment ->
                    archiveIri.equals(assignment.archiveIri())
                        && tag.id().equals(assignment.tagId())
                        && normalizedLayer.equals(assignment.layer())
                        && ((ownerUserId == null && assignment.ownerUserId() == null)
                            || (ownerUserId != null && ownerUserId.equals(assignment.ownerUserId()))));
                if (!exists) {
                    assignments.add(new Assignment(archiveIri, tag.id(), normalizedLayer, ownerUserId, false));
                }
                suppressions.remove(new Suppression(archiveIri, tag.name(), normalizedLayer, ownerUserId));
            });
        }
        notifyChanged(archiveIri);
    }

    /** 批量按名称打标签：复用当前用户可见的同名标签，否则由导入人新建。 */
    public void importTags(Map<String, ? extends java.util.Collection<String>> namesByArchive, String layer,
                           CurrentUser user) {
        requireUser(user);
        String normalizedLayer = normalizeLayer(layer);
        if (namesByArchive == null || namesByArchive.isEmpty()) {
            return;
        }
        Map<String, java.util.Collection<String>> accepted = new LinkedHashMap<>();
        for (Map.Entry<String, ? extends java.util.Collection<String>> entry : namesByArchive.entrySet()) {
            if (entry.getValue() == null || entry.getValue().isEmpty()) {
                continue;
            }
            archiveService.getVisible(entry.getKey(), user);
            if ("private".equals(normalizedLayer) && !canTagPrivateLayer(entry.getKey(), user)) {
                continue;
            }
            accepted.put(entry.getKey(), entry.getValue());
        }
        if (accepted.isEmpty()) {
            return;
        }
        Long ownerUserId = "private".equals(normalizedLayer) ? user.userId() : null;
        synchronized (this) {
            mutateAndPersist(() -> {
                Map<String, Tag> byName = new LinkedHashMap<>();
                for (Tag tag : listVisibleUnlocked(user)) {
                    Tag known = byName.get(tag.name());
                    if (known == null || tag.ownerUserId() == user.userId()) {
                        byName.put(tag.name(), tag);
                    }
                }
                Set<String> existing = new java.util.HashSet<>();
                for (Assignment assignment : assignments) {
                    if (normalizedLayer.equals(assignment.layer()) && sameOwner(ownerUserId, assignment.ownerUserId())) {
                        existing.add(assignment.archiveIri() + "\0" + assignment.tagId());
                    }
                }
                List<Assignment> added = new ArrayList<>();
                for (Map.Entry<String, java.util.Collection<String>> entry : accepted.entrySet()) {
                    for (String raw : entry.getValue()) {
                        String name = raw == null ? "" : raw.trim();
                        if (name.isEmpty()) {
                            continue;
                        }
                        Tag tag = byName.get(name);
                        if (tag == null) {
                            tag = new Tag(UUID.randomUUID().toString(), name, user.userId(), false);
                            tags.put(tag.id(), tag);
                            grantsByTag.put(tag.id(), new ArrayList<>());
                            byName.put(name, tag);
                        }
                        if (existing.add(entry.getKey() + "\0" + tag.id())) {
                            added.add(new Assignment(entry.getKey(), tag.id(), normalizedLayer, ownerUserId, false));
                        }
                        suppressions.remove(new Suppression(entry.getKey(), tag.name(), normalizedLayer, ownerUserId));
                    }
                }
                assignments.addAll(added);
            });
        }
        changeListener.run();
    }

    public List<Tag> visibleTags(String archiveIri, CurrentUser user) {
        List<Tag> visible = new ArrayList<>();
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (VisibleArchiveTag tag : visibleArchiveTags(archiveIri, user)) {
            if (ids.add(tag.id())) {
                visible.add(new Tag(tag.id(), tag.name(), tag.ownerUserId(), tag.auto()));
            }
        }
        return List.copyOf(visible);
    }

    public List<VisibleArchiveTag> visibleArchiveTags(String archiveIri, CurrentUser user) {
        requireUser(user);
        archiveService.getVisible(archiveIri, user);
        synchronized (this) {
            List<VisibleArchiveTag> visible = new ArrayList<>();
            for (Assignment assignment : assignments) {
                if (!archiveIri.equals(assignment.archiveIri())) {
                    continue;
                }
                if (!layerVisible(assignment, user)) {
                    continue;
                }
                if (!canSeeUnlocked(assignment.tagId(), user)) {
                    continue;
                }
                Tag tag = tags.get(assignment.tagId());
                if (tag != null) {
                    visible.add(new VisibleArchiveTag(
                        tag.id(),
                        tag.name(),
                        tag.ownerUserId(),
                        assignment.auto() || tag.auto(),
                        assignment.layer(),
                        assignment.ownerUserId()));
                }
            }
            return List.copyOf(visible);
        }
    }

    public boolean canSee(String tagId, CurrentUser user) {
        synchronized (this) {
            return canSeeUnlocked(tagId, user);
        }
    }

    public List<Tag> listVisible(CurrentUser user) {
        requireUser(user);
        synchronized (this) {
            List<Tag> visible = new ArrayList<>();
            for (Tag tag : tags.values()) {
                if (canSeeUnlocked(tag.id(), user)) {
                    visible.add(tag);
                }
            }
            visible.sort((left, right) -> left.name().compareTo(right.name()));
            return List.copyOf(visible);
        }
    }

    public List<Tag> listManageable(CurrentUser user) {
        requireUser(user);
        synchronized (this) {
            if (!canManageAll(user)) {
                return listVisibleUnlocked(user);
            }
            List<Tag> all = new ArrayList<>(tags.values());
            all.sort((left, right) -> left.name().compareTo(right.name()));
            return List.copyOf(all);
        }
    }

    public Tag findByName(String name) {
        return findByNameOwnedBy(name, null);
    }

    public Tag findByNameOwnedBy(String name, Long ownerUserId) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String needle = name.trim();
        synchronized (this) {
            for (Tag tag : tags.values()) {
                if (!needle.equals(tag.name())) {
                    continue;
                }
                if (ownerUserId == null || tag.ownerUserId() == ownerUserId) {
                    return tag;
                }
            }
            return null;
        }
    }

    public Tag createAuto(String name, CurrentUser owner) {
        requireUser(owner);
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("tag name is required");
        }
        Tag existing = findByNameOwnedBy(name, owner.userId());
        if (existing != null) {
            return existing;
        }
        Tag tag;
        synchronized (this) {
            existing = null;
            for (Tag candidate : tags.values()) {
                if (name.trim().equals(candidate.name()) && candidate.ownerUserId() == owner.userId()) {
                    existing = candidate;
                    break;
                }
            }
            if (existing != null) {
                return existing;
            }
            tag = new Tag(UUID.randomUUID().toString(), name.trim(), owner.userId(), true);
            mutateAndPersist(() -> {
                tags.put(tag.id(), tag);
                grantsByTag.put(tag.id(), new ArrayList<>());
            });
        }
        notifyChanged();
        return tag;
    }

    public boolean isSuppressed(String archiveIri, String tagName, String layer, Long ownerUserId) {
        return suppressions.contains(new Suppression(archiveIri, tagName, normalizeLayer(layer), ownerUserId));
    }

    public void suppress(String archiveIri, String tagName, String layer, Long ownerUserId) {
        if (archiveIri == null || tagName == null || tagName.isBlank()) {
            return;
        }
        synchronized (this) {
            mutateAndPersist(() -> suppressions.add(
                new Suppression(archiveIri, tagName.trim(), normalizeLayer(layer), ownerUserId)));
        }
    }

    public void clearSuppression(String archiveIri, String tagName, String layer, Long ownerUserId) {
        if (archiveIri == null || tagName == null || tagName.isBlank()) {
            return;
        }
        synchronized (this) {
            mutateAndPersist(() -> suppressions.remove(
                new Suppression(archiveIri, tagName.trim(), normalizeLayer(layer), ownerUserId)));
        }
    }

    public void applyAutoTag(String archiveIri, String tagId, String layer, Long ownerUserId, CurrentUser taskUser) {
        requireUser(taskUser);
        String normalizedLayer = normalizeLayer(layer);
        archiveService.getVisible(archiveIri, taskUser);
        synchronized (this) {
            Tag tag = requireTag(tagId);
            if (isSuppressedUnlocked(archiveIri, tag.name(), normalizedLayer, ownerUserId)) {
                return;
            }
            mutateAndPersist(() -> {
                boolean exists = assignments.stream().anyMatch(assignment ->
                    archiveIri.equals(assignment.archiveIri())
                        && tag.id().equals(assignment.tagId())
                        && normalizedLayer.equals(assignment.layer())
                        && ((ownerUserId == null && assignment.ownerUserId() == null)
                            || (ownerUserId != null && ownerUserId.equals(assignment.ownerUserId()))));
                if (!exists) {
                    assignments.add(new Assignment(archiveIri, tag.id(), normalizedLayer, ownerUserId, true));
                }
            });
        }
        notifyChanged(archiveIri);
    }

    public void untagArchive(String archiveIri, String tagId, String layer, CurrentUser user) {
        untagArchive(archiveIri, tagId, layer, null, user);
    }

    public void untagArchive(
            String archiveIri, String tagId, String layer, Long assignmentOwnerUserId, CurrentUser user) {
        requireUser(user);
        String normalizedLayer = normalizeLayer(layer);
        archiveService.getVisible(archiveIri, user);
        Long ownerUserId = resolveAssignmentOwner(normalizedLayer, assignmentOwnerUserId, user);
        synchronized (this) {
            Tag tag = requireVisibleTag(tagId, user);
            mutateAndPersist(() -> {
                Assignment removed = null;
                for (Assignment assignment : assignments) {
                    if (archiveIri.equals(assignment.archiveIri())
                            && tag.id().equals(assignment.tagId())
                            && normalizedLayer.equals(assignment.layer())
                            && sameOwner(ownerUserId, assignment.ownerUserId())) {
                        removed = assignment;
                        break;
                    }
                }
                if (removed != null) {
                    assignments.remove(removed);
                    if (removed.auto()) {
                        suppressions.add(new Suppression(
                            archiveIri, tag.name(), removed.layer(), removed.ownerUserId()));
                    }
                }
            });
        }
        notifyChanged(archiveIri);
    }

    public List<String> assignedTagNames(String archiveIri, String layer, Long ownerUserId, CurrentUser user) {
        requireUser(user);
        String normalizedLayer = normalizeLayer(layer);
        synchronized (this) {
            LinkedHashSet<String> names = new LinkedHashSet<>();
            for (Assignment assignment : assignments) {
                if (!archiveIri.equals(assignment.archiveIri())) {
                    continue;
                }
                if (!normalizedLayer.equals(assignment.layer()) && !"public".equals(assignment.layer())) {
                    continue;
                }
                if ("private".equals(assignment.layer())
                        && (ownerUserId == null || !ownerUserId.equals(assignment.ownerUserId()))) {
                    continue;
                }
                Tag tag = tags.get(assignment.tagId());
                if (tag != null && canSeeUnlocked(tag.id(), user)) {
                    names.add(tag.name());
                }
            }
            return List.copyOf(names);
        }
    }

    public List<TagAuditRecord> auditRecords() {
        synchronized (this) {
            return List.copyOf(audits);
        }
    }

    public List<Grant> grants(String tagId, CurrentUser user) {
        requireUser(user);
        synchronized (this) {
            Tag tag = requireTag(tagId);
            requireManage(tag, user);
            return List.copyOf(grantsByTag.getOrDefault(tag.id(), List.of()));
        }
    }

    private List<Tag> listVisibleUnlocked(CurrentUser user) {
        List<Tag> visible = new ArrayList<>();
        for (Tag tag : tags.values()) {
            if (canSeeUnlocked(tag.id(), user)) {
                visible.add(tag);
            }
        }
        visible.sort((left, right) -> left.name().compareTo(right.name()));
        return List.copyOf(visible);
    }

    private boolean canSeeUnlocked(String tagId, CurrentUser user) {
        return canSeeByGrantOrOwner(tagId, user) || seesOnlyByAdminPolicy(tagId, user);
    }

    private boolean canSeeByGrantOrOwner(String tagId, CurrentUser user) {
        Tag tag = tags.get(tagId);
        if (tag == null || user == null) {
            return false;
        }
        if (tag.ownerUserId() == user.userId()) {
            return true;
        }
        for (Grant grant : grantsByTag.getOrDefault(tagId, List.of())) {
            if (matches(grant, user)) {
                return true;
            }
        }
        return false;
    }

    private boolean seesOnlyByAdminPolicy(String tagId, CurrentUser user) {
        return user != null && user.isAdmin() && tags.containsKey(tagId) && !canSeeByGrantOrOwner(tagId, user);
    }

    private boolean canTagPrivateLayer(String archiveIri, CurrentUser user) {
        if (archiveService.hasOwnedPrivateLayer(archiveIri, user.userId())) {
            return true;
        }
        if (user.isAdmin()) {
            return true;
        }
        Set<String> permissions = user.permissions();
        return permissions != null
            && (permissions.contains("*")
                || permissions.contains("archive:import")
                || permissions.contains("archive:write"));
    }

    private static boolean matches(Grant grant, CurrentUser user) {
        return switch (grant.subjectType()) {
            case "user" -> grant.subjectId().equals(Long.toString(user.userId()));
            case "department" -> grant.subjectId().equals(Long.toString(user.departmentId()));
            case "role" -> user.roles().contains(grant.subjectId());
            case "userGroup" -> user.userGroups().contains(grant.subjectId());
            default -> false;
        };
    }

    private static boolean layerVisible(Assignment assignment, CurrentUser user) {
        if ("public".equals(assignment.layer())) {
            return true;
        }
        if (!"private".equals(assignment.layer()) || assignment.ownerUserId() == null) {
            return false;
        }
        return user.isAdmin() || assignment.ownerUserId() == user.userId();
    }

    private Tag requireTag(String tagId) {
        Tag tag = tagId == null ? null : tags.get(tagId);
        if (tag == null) {
            throw new TagNotFoundException("tag not found");
        }
        return tag;
    }

    private Tag requireVisibleTag(String tagId, CurrentUser user) {
        Tag tag = requireTag(tagId);
        if (!canSeeUnlocked(tag.id(), user)) {
            throw new TagNotFoundException("tag not found");
        }
        return tag;
    }

    private void requireManage(Tag tag, CurrentUser user) {
        if (canManageAll(user) || tag.ownerUserId() == user.userId()) {
            return;
        }
        throw new TagForbiddenException("permission denied");
    }

    private static boolean canManageAll(CurrentUser user) {
        if (user == null) {
            return false;
        }
        if (user.isAdmin()) {
            return true;
        }
        Set<String> permissions = user.permissions();
        return permissions != null && (permissions.contains("*") || permissions.contains("tag:manage"));
    }

    private static void requireUser(CurrentUser user) {
        if (user == null) {
            throw new TagForbiddenException("permission denied");
        }
    }

    private static String normalizeSubjectType(String subjectType) {
        if (subjectType == null || subjectType.isBlank()) {
            throw new IllegalArgumentException("subjectType is required");
        }
        String normalized = subjectType.trim();
        if ("usergroup".equalsIgnoreCase(normalized) || "user_group".equalsIgnoreCase(normalized)) {
            return "userGroup";
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        if (Set.of("user", "department", "role").contains(lower)) {
            return lower;
        }
        if ("userGroup".equals(normalized)) {
            return "userGroup";
        }
        throw new IllegalArgumentException("subjectType must be user, department, role, or userGroup");
    }

    private static Long resolveAssignmentOwner(String layer, Long assignmentOwnerUserId, CurrentUser user) {
        if (!"private".equals(layer)) {
            return null;
        }
        Long ownerUserId = assignmentOwnerUserId;
        if (ownerUserId == null) {
            if (user.isAdmin()) {
                throw new IllegalArgumentException("assignmentOwnerUserId is required");
            }
            ownerUserId = user.userId();
        }
        if (!user.isAdmin() && ownerUserId != user.userId()) {
            throw new TagForbiddenException("permission denied");
        }
        return ownerUserId;
    }

    private static boolean sameOwner(Long expected, Long actual) {
        return (expected == null && actual == null) || (expected != null && expected.equals(actual));
    }

    private static String normalizeLayer(String layer) {
        if (layer == null || layer.isBlank() || "public".equalsIgnoreCase(layer)) {
            return "public";
        }
        if ("private".equalsIgnoreCase(layer)) {
            return "private";
        }
        throw new IllegalArgumentException("layer must be public or private");
    }

    private void mutateAndPersist(Runnable mutation) {
        MemoryState backup = capture();
        try {
            mutation.run();
            persist();
        } catch (RuntimeException ex) {
            restore(backup);
            throw ex;
        }
    }

    private boolean isSuppressedUnlocked(String archiveIri, String tagName, String layer, Long ownerUserId) {
        return suppressions.contains(new Suppression(archiveIri, tagName, layer, ownerUserId));
    }

    private void notifyChanged() {
        notifyChanged(null);
    }

    private void notifyChanged(String archiveIri) {
        changeListener.run();
        if (archiveIri != null) {
            subjectChangeListener.accept(archiveIri);
        }
    }

    private MemoryState capture() {
        Map<String, Tag> tagCopy = new LinkedHashMap<>(tags);
        Map<String, List<Grant>> grantCopy = new LinkedHashMap<>();
        for (Map.Entry<String, List<Grant>> entry : grantsByTag.entrySet()) {
            grantCopy.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return new MemoryState(
            tagCopy, grantCopy, new ArrayList<>(assignments), new ArrayList<>(audits), Set.copyOf(suppressions));
    }

    private void restore(MemoryState state) {
        tags.clear();
        tags.putAll(state.tags());
        grantsByTag.clear();
        grantsByTag.putAll(state.grants());
        assignments.clear();
        assignments.addAll(state.assignments());
        audits.clear();
        audits.addAll(state.audits());
        suppressions.clear();
        suppressions.addAll(state.suppressions());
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
            snapshot.tags = new ArrayList<>();
            for (Tag tag : tags.values()) {
                snapshot.tags.add(new TagSnapshot(tag.id(), tag.name(), tag.ownerUserId(), tag.auto()));
            }
            snapshot.grants = new ArrayList<>();
            for (List<Grant> grants : grantsByTag.values()) {
                for (Grant grant : grants) {
                    snapshot.grants.add(new GrantSnapshot(grant.tagId(), grant.subjectType(), grant.subjectId()));
                }
            }
            snapshot.assignments = new ArrayList<>();
            for (Assignment assignment : assignments) {
                snapshot.assignments.add(new AssignmentSnapshot(
                    assignment.archiveIri(), assignment.tagId(), assignment.layer(), assignment.ownerUserId(),
                    assignment.auto()));
            }
            snapshot.suppressions = new ArrayList<>();
            for (Suppression suppression : suppressions) {
                snapshot.suppressions.add(new SuppressionSnapshot(
                    suppression.archiveIri(), suppression.tagName(), suppression.layer(), suppression.ownerUserId()));
            }
            snapshot.audits = new ArrayList<>();
            for (TagAuditRecord audit : audits) {
                snapshot.audits.add(new AuditSnapshot(
                    audit.operatorUserId(),
                    audit.tagId(),
                    audit.archiveIri(),
                    audit.time() == null ? null : audit.time().toString()));
            }
            Path temp = storeFile.resolveSibling(storeFile.getFileName() + ".tmp");
            mapper.writeValue(temp.toFile(), snapshot);
            atomicReplace(temp, storeFile);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist tags: " + ex.getMessage(), ex);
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
        List<PostgresTagRepository.GrantRow> grants = new ArrayList<>();
        for (List<Grant> tagGrants : grantsByTag.values()) {
            for (Grant grant : tagGrants) {
                grants.add(new PostgresTagRepository.GrantRow(grant.tagId(), grant.subjectType(), grant.subjectId()));
            }
        }
        List<PostgresTagRepository.AssignmentRow> assignmentRows = new ArrayList<>();
        Map<String, List<Tdb2FactStore.TagAssertion>> tagsByArchive = new LinkedHashMap<>();
        for (Assignment assignment : assignments) {
            assignmentRows.add(new PostgresTagRepository.AssignmentRow(
                assignment.archiveIri(), assignment.tagId(), assignment.layer(), assignment.ownerUserId(), 0L));
            tagsByArchive.computeIfAbsent(assignment.archiveIri(), key -> new ArrayList<>())
                .add(new Tdb2FactStore.TagAssertion(assignment.tagId(), assignment.layer(), assignment.ownerUserId()));
        }
        List<PostgresTagRepository.SuppressionRow> suppressionRows = new ArrayList<>();
        for (Suppression suppression : suppressions) {
            String tagId = tags.values().stream()
                .filter(tag -> tag.name().equals(suppression.tagName()))
                .map(Tag::id)
                .findFirst()
                .orElse(suppression.tagName());
            suppressionRows.add(new PostgresTagRepository.SuppressionRow(
                suppression.archiveIri(), tagId, suppression.layer(), suppression.ownerUserId()));
        }
        tagRepository.replaceAll(new ArrayList<>(tags.values()), grants, assignmentRows, suppressionRows);
        factStore.replaceTagsBatch(tagsByArchive);
    }

    private void loadHybrid() {
        tags.clear();
        grantsByTag.clear();
        assignments.clear();
        suppressions.clear();
        for (Tag tag : tagRepository.loadTags()) {
            tags.put(tag.id(), tag);
            grantsByTag.putIfAbsent(tag.id(), new ArrayList<>());
        }
        for (PostgresTagRepository.GrantRow grant : tagRepository.loadGrants()) {
            grantsByTag.computeIfAbsent(grant.tagId(), key -> new ArrayList<>())
                .add(new Grant(grant.tagId(), grant.principalType(), grant.principalId()));
        }
        for (PostgresTagRepository.AssignmentRow assignment : tagRepository.loadAssignments()) {
            assignments.add(new Assignment(
                assignment.archiveIri(), assignment.tagId(), assignment.layer(), assignment.ownerUserId(), false));
        }
        for (PostgresTagRepository.SuppressionRow suppression : tagRepository.loadSuppressions()) {
            Tag tag = tags.get(suppression.tagId());
            String name = tag == null ? suppression.tagId() : tag.name();
            suppressions.add(new Suppression(
                suppression.archiveIri(), name, suppression.layer(), suppression.ownerUserId()));
        }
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
            tags.clear();
            grantsByTag.clear();
            assignments.clear();
            audits.clear();
            suppressions.clear();
            if (snapshot.tags != null) {
                for (TagSnapshot tag : snapshot.tags) {
                    tags.put(tag.id, new Tag(tag.id, tag.name, tag.ownerUserId, tag.auto));
                    grantsByTag.putIfAbsent(tag.id, new ArrayList<>());
                }
            }
            if (snapshot.grants != null) {
                for (GrantSnapshot grant : snapshot.grants) {
                    grantsByTag.computeIfAbsent(grant.tagId, key -> new ArrayList<>())
                        .add(new Grant(grant.tagId, grant.subjectType, grant.subjectId));
                }
            }
            if (snapshot.assignments != null) {
                for (AssignmentSnapshot assignment : snapshot.assignments) {
                    assignments.add(new Assignment(
                        assignment.archiveIri, assignment.tagId, assignment.layer, assignment.ownerUserId,
                        assignment.auto));
                }
            }
            if (snapshot.suppressions != null) {
                for (SuppressionSnapshot suppression : snapshot.suppressions) {
                    suppressions.add(new Suppression(
                        suppression.archiveIri, suppression.tagName, suppression.layer, suppression.ownerUserId));
                }
            }
            if (snapshot.audits != null) {
                for (AuditSnapshot audit : snapshot.audits) {
                    Instant time = audit.time == null || audit.time.isBlank() ? Instant.EPOCH : Instant.parse(audit.time);
                    audits.add(new TagAuditRecord(audit.operatorUserId, audit.tagId, audit.archiveIri, time));
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("failed to load tags: " + ex.getMessage(), ex);
        }
    }

    public record Grant(String tagId, String subjectType, String subjectId) {
    }

    public record IndexedAssignment(String archiveIri, String tagId, String layer, Long ownerUserId) {
    }

    private record Assignment(String archiveIri, String tagId, String layer, Long ownerUserId, boolean auto) {
    }

    private record Suppression(String archiveIri, String tagName, String layer, Long ownerUserId) {
    }

    private record MemoryState(
        Map<String, Tag> tags,
        Map<String, List<Grant>> grants,
        List<Assignment> assignments,
        List<TagAuditRecord> audits,
        Set<Suppression> suppressions
    ) {
    }

    private static final class StoreSnapshot {
        public List<TagSnapshot> tags;
        public List<GrantSnapshot> grants;
        public List<AssignmentSnapshot> assignments;
        public List<AuditSnapshot> audits;
        public List<SuppressionSnapshot> suppressions;
    }

    private static final class TagSnapshot {
        public String id;
        public String name;
        public long ownerUserId;
        public boolean auto;

        public TagSnapshot() {
        }

        public TagSnapshot(String id, String name, long ownerUserId, boolean auto) {
            this.id = id;
            this.name = name;
            this.ownerUserId = ownerUserId;
            this.auto = auto;
        }
    }

    private static final class GrantSnapshot {
        public String tagId;
        public String subjectType;
        public String subjectId;

        public GrantSnapshot() {
        }

        public GrantSnapshot(String tagId, String subjectType, String subjectId) {
            this.tagId = tagId;
            this.subjectType = subjectType;
            this.subjectId = subjectId;
        }
    }

    private static final class AssignmentSnapshot {
        public String archiveIri;
        public String tagId;
        public String layer;
        public Long ownerUserId;
        public boolean auto;

        public AssignmentSnapshot() {
        }

        public AssignmentSnapshot(String archiveIri, String tagId, String layer, Long ownerUserId, boolean auto) {
            this.archiveIri = archiveIri;
            this.tagId = tagId;
            this.layer = layer;
            this.ownerUserId = ownerUserId;
            this.auto = auto;
        }
    }

    private static final class SuppressionSnapshot {
        public String archiveIri;
        public String tagName;
        public String layer;
        public Long ownerUserId;

        public SuppressionSnapshot() {
        }

        public SuppressionSnapshot(String archiveIri, String tagName, String layer, Long ownerUserId) {
            this.archiveIri = archiveIri;
            this.tagName = tagName;
            this.layer = layer;
            this.ownerUserId = ownerUserId;
        }
    }

    private static final class AuditSnapshot {
        public long operatorUserId;
        public String tagId;
        public String archiveIri;
        public String time;

        public AuditSnapshot() {
        }

        public AuditSnapshot(long operatorUserId, String tagId, String archiveIri, String time) {
            this.operatorUserId = operatorUserId;
            this.tagId = tagId;
            this.archiveIri = archiveIri;
            this.time = time;
        }
    }
}

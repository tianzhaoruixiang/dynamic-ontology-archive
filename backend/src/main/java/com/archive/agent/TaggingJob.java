package com.archive.agent;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridStore;
import com.archive.store.PostgresTaskRepository;
import com.archive.tag.Tag;
import com.archive.tag.TagService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

public class TaggingJob {
    private final ArchiveService archiveService;
    private final TagService tagService;
    private final TagExpert expert;
    private final CurrentUser taskUser;
    private final double threshold;
    private final int concurrency;
    private final int ratePerMinute;
    private final long rateWindowMs;
    private final Path storeFile;
    private PostgresTaskRepository taskRepository;
    private final ObjectMapper mapper;
    private final Object persistLock = new Object();
    private final Set<String> changed = ConcurrentHashMap.newKeySet();
    private final Set<String> successfullyTagged = ConcurrentHashMap.newKeySet();
    private final Map<String, TagReview> reviews = new ConcurrentHashMap<>();
    private final Deque<Long> callTimes = new ArrayDeque<>();
    private volatile Instant lastSuccessAt;
    private volatile TaggingRun lastRun = new TaggingRun(0, 0, 0, "idle", null);

    public TaggingJob(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold,
            int concurrency,
            int ratePerMinute,
            long rateWindowMs,
            Path storeFile) {
        this.archiveService = archiveService;
        this.tagService = tagService;
        this.expert = expert;
        this.taskUser = taskUser;
        this.threshold = threshold;
        this.concurrency = Math.max(1, concurrency);
        this.ratePerMinute = Math.max(1, ratePerMinute);
        this.rateWindowMs = Math.max(1L, rateWindowMs);
        this.storeFile = storeFile;
        this.mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(SerializationFeature.INDENT_OUTPUT);
        if (storeFile != null) {
            load();
        }
        seedNeverTaggedSubjects();
    }

    public static TaggingJob inMemory(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold) {
        return new TaggingJob(
            archiveService, tagService, expert, taskUser, threshold, 2, 10_000, 60_000L, null);
    }

    public static TaggingJob inMemory(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold,
            int concurrency,
            int ratePerMinute,
            long rateWindowMs) {
        return new TaggingJob(
            archiveService, tagService, expert, taskUser, threshold,
            concurrency, ratePerMinute, rateWindowMs, null);
    }

    public static TaggingJob persistent(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold,
            int ratePerMinute,
            Path dataDir) {
        return persistent(archiveService, tagService, expert, taskUser, threshold, 2, ratePerMinute, dataDir);
    }

    public static TaggingJob persistent(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold,
            int concurrency,
            int ratePerMinute,
            Path dataDir) {
        return new TaggingJob(
            archiveService, tagService, expert, taskUser, threshold,
            concurrency, ratePerMinute, 60_000L, dataDir.resolve("tagging.json"));
    }

    public static TaggingJob open(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold,
            int concurrency,
            int ratePerMinute,
            HybridStore store) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        TaggingJob job = new TaggingJob(
            archiveService, tagService, expert, taskUser, threshold,
            concurrency, ratePerMinute, 60_000L, null);
        job.taskRepository = new PostgresTaskRepository(store.jdbc());
        job.load();
        job.seedNeverTaggedSubjects();
        return job;
    }

    public static TaggingJob open(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold,
            int concurrency,
            int ratePerMinute,
            long rateWindowMs,
            HybridStore store) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        TaggingJob job = new TaggingJob(
            archiveService, tagService, expert, taskUser, threshold,
            concurrency, ratePerMinute, rateWindowMs, null);
        job.taskRepository = new PostgresTaskRepository(store.jdbc());
        job.load();
        job.seedNeverTaggedSubjects();
        return job;
    }

    public void markChanged(String iri) {
        if (iri == null || iri.isBlank()) {
            return;
        }
        changed.add(iri);
        persist();
    }

    public void markAllChanged(java.util.Collection<String> iris) {
        for (String iri : iris) {
            if (iri != null && !iri.isBlank()) {
                changed.add(iri);
            }
        }
        persist();
    }

    public synchronized void seedNeverTaggedSubjects() {
        for (String iri : archiveService.subjectIris()) {
            if (!successfullyTagged.contains(iri)) {
                changed.add(iri);
            }
        }
        persist();
    }

    public synchronized TaggingRun runOnce() {
        return runOnce(taskUser);
    }

    public synchronized TaggingRun runOnce(CurrentUser triggerUser) {
        seedNeverTaggedSubjects();
        List<String> batch = new ArrayList<>(changed);
        batch.sort(String::compareTo);
        AtomicInteger processed = new AtomicInteger();
        AtomicInteger autoApplied = new AtomicInteger();
        AtomicInteger pendingReview = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();
        String[] firstError = new String[1];
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (String iri : batch) {
                futures.add(pool.submit(() -> {
                    try {
                        if (!archiveService.hasSubject(iri)) {
                            changed.remove(iri);
                            return;
                        }
                        ApplyStats publicStats = tagLayer(iri, "public", null, taskUser);
                        autoApplied.addAndGet(publicStats.autoApplied());
                        pendingReview.addAndGet(publicStats.pendingReview());
                        for (Long ownerId : archiveService.privateOwnerIds(iri)) {
                            CurrentUser owner = ownerUser(ownerId);
                            ApplyStats privateStats = tagLayer(iri, "private", ownerId, owner);
                            autoApplied.addAndGet(privateStats.autoApplied());
                            pendingReview.addAndGet(privateStats.pendingReview());
                        }
                        processed.incrementAndGet();
                        successfullyTagged.add(iri);
                        changed.remove(iri);
                    } catch (RuntimeException ex) {
                        failures.incrementAndGet();
                        synchronized (firstError) {
                            if (firstError[0] == null) {
                                firstError[0] = ex.getMessage();
                            }
                        }
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
            if (failures.get() > 0) {
                lastRun = new TaggingRun(
                    processed.get(), autoApplied.get(), pendingReview.get(), "failed", firstError[0]);
                persist();
                return lastRun;
            }
            lastSuccessAt = Instant.now();
            lastRun = new TaggingRun(
                processed.get(), autoApplied.get(), pendingReview.get(), "completed", null);
            persist();
            return lastRun;
        } catch (Exception ex) {
            lastRun = new TaggingRun(
                processed.get(), autoApplied.get(), pendingReview.get(), "failed", ex.getMessage());
            persist();
            return lastRun;
        } finally {
            pool.shutdownNow();
        }
    }

    public List<TagReview> listReviews() {
        return listReviews(null);
    }

    public List<TagReview> listReviews(CurrentUser user) {
        List<TagReview> pending = new ArrayList<>();
        for (TagReview review : reviews.values()) {
            if ("pending".equals(review.status()) && canSeeReview(review, user)) {
                pending.add(review);
            }
        }
        pending.sort((left, right) -> left.createdAt().compareTo(right.createdAt()));
        return List.copyOf(pending);
    }

    private boolean canSeeReview(TagReview review, CurrentUser user) {
        if (user == null || user.isAdmin()) {
            return true;
        }
        if (!"private".equalsIgnoreCase(review.layer())) {
            return true;
        }
        return review.ownerUserId() != null && review.ownerUserId() == user.userId();
    }

    private void requireVisibleReview(TagReview review, CurrentUser user) {
        if (!canSeeReview(review, user)) {
            throw new IllegalArgumentException("tag review not found");
        }
    }

    public TagReview review(String id) {
        TagReview review = id == null ? null : reviews.get(id);
        if (review == null) {
            throw new IllegalArgumentException("tag review not found");
        }
        return review;
    }

    public synchronized TagReview approve(String id, CurrentUser user) {
        TagReview review = requirePending(id);
        requireVisibleReview(review, user);
        CurrentUser owner = tagOwner(review.layer(), review.ownerUserId());
        Tag tag = tagService.findByNameOwnedBy(review.tagName(), owner.userId());
        if (tag == null) {
            tag = tagService.createAuto(review.tagName(), owner);
        }
        String tagId = tag.id();
        tagService.clearSuppression(review.archiveIri(), review.tagName(), review.layer(), review.ownerUserId());
        tagService.applyAutoTag(review.archiveIri(), tagId, review.layer(), review.ownerUserId(), owner);
        if (tagService.isSuppressed(review.archiveIri(), review.tagName(), review.layer(), review.ownerUserId())
                || tagService.visibleTags(review.archiveIri(), owner).stream()
                    .noneMatch(applied -> tagId.equals(applied.id()))) {
            throw new IllegalStateException("tag review approve did not write the tag");
        }
        TagReview decided = withStatus(review, "approved");
        reviews.put(id, decided);
        persist();
        return decided;
    }

    public synchronized TagReview reject(String id, CurrentUser user) {
        TagReview review = requirePending(id);
        requireVisibleReview(review, user);
        tagService.suppress(review.archiveIri(), review.tagName(), review.layer(), review.ownerUserId());
        TagReview decided = withStatus(review, "rejected");
        reviews.put(id, decided);
        persist();
        return decided;
    }

    public TaggingRun lastRun() {
        return lastRun;
    }

    public Instant lastSuccessAt() {
        return lastSuccessAt;
    }

    public Set<String> changedSubjects() {
        return Set.copyOf(changed);
    }

    public CurrentUser taskUser() {
        return taskUser;
    }

    private ApplyStats tagLayer(String iri, String layer, Long ownerUserId, CurrentUser reader) {
        acquireRate();
        Map<String, Object> properties = visibleProperties(iri, layer, ownerUserId);
        List<String> existing = tagService.assignedTagNames(iri, layer, ownerUserId, reader);
        TagCall call = new TagCall(
            reader.userId(),
            iri,
            archiveService.subjectType(iri),
            layer,
            properties,
            existing,
            sourceSummary(properties));
        String raw;
        try {
            raw = expert.tag(call);
        } catch (RuntimeException ex) {
            throw new AgentExpertException("tag expert failed: " + ex.getMessage(), ex);
        }
        JsonNode root = parseJson(raw);
        JsonNode tagsNode = root.path("tags");
        if (!tagsNode.isArray()) {
            throw new AgentExpertException("tag expert returned invalid JSON");
        }
        int autoApplied = 0;
        int pendingReview = 0;
        CurrentUser owner = tagOwner(layer, ownerUserId);
        for (JsonNode item : tagsNode) {
            String name = text(item, "name");
            double confidence = item.path("confidence").asDouble(0);
            String evidence = text(item, "evidence");
            boolean newTag = item.path("newTag").asBoolean(false);
            if (!legalName(name)) {
                pendingReview++;
                enqueueReview(iri, name == null ? "" : name, layer, ownerUserId, confidence, evidence, newTag);
                continue;
            }
            if (tagService.isSuppressed(iri, name, layer, ownerUserId)) {
                continue;
            }
            if (confidence >= threshold) {
                Tag tag = tagService.findByNameOwnedBy(name, owner.userId());
                if (tag == null) {
                    tag = tagService.createAuto(name, owner);
                }
                tagService.applyAutoTag(iri, tag.id(), layer, ownerUserId, reader);
                autoApplied++;
            } else {
                pendingReview++;
                enqueueReview(iri, name, layer, ownerUserId, confidence, evidence, newTag);
            }
        }
        return new ApplyStats(autoApplied, pendingReview);
    }

    private Map<String, Object> visibleProperties(String iri, String layer, Long ownerUserId) {
        Map<String, Object> properties = new LinkedHashMap<>(archiveService.publicValues(iri));
        if ("private".equals(layer) && ownerUserId != null) {
            properties.putAll(archiveService.privateValuesFor(iri, ownerUserId));
        }
        return properties;
    }

    private void enqueueReview(
            String iri, String name, String layer, Long ownerUserId,
            double confidence, String evidence, boolean newTag) {
        String id = UUID.randomUUID().toString();
        reviews.put(id, new TagReview(
            id, iri, name, layer, ownerUserId, confidence, evidence, newTag, "pending", Instant.now()));
    }

    private JsonNode parseJson(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new AgentExpertException("tag expert returned empty content");
        }
        try {
            return mapper.readTree(raw);
        } catch (Exception ex) {
            throw new AgentExpertException("tag expert returned non-JSON", ex);
        }
    }

    private void acquireRate() {
        synchronized (callTimes) {
            while (true) {
                long now = System.currentTimeMillis();
                while (!callTimes.isEmpty() && now - callTimes.peekFirst() >= rateWindowMs) {
                    callTimes.removeFirst();
                }
                if (callTimes.size() < ratePerMinute) {
                    callTimes.addLast(now);
                    callTimes.notifyAll();
                    return;
                }
                long waitMs = rateWindowMs - (now - callTimes.peekFirst());
                try {
                    callTimes.wait(Math.max(1L, waitMs));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AgentExpertException("tag expert rate limit interrupted", ex);
                }
            }
        }
    }

    private TagReview requirePending(String id) {
        TagReview review = review(id);
        if (!"pending".equals(review.status())) {
            throw new IllegalArgumentException("tag review is not pending");
        }
        return review;
    }

    private static TagReview withStatus(TagReview review, String status) {
        return new TagReview(
            review.id(), review.archiveIri(), review.tagName(), review.layer(), review.ownerUserId(),
            review.confidence(), review.evidence(), review.newTag(), status, review.createdAt());
    }

    private CurrentUser tagOwner(String layer, Long ownerUserId) {
        if ("private".equals(layer) && ownerUserId != null) {
            return ownerUser(ownerUserId);
        }
        return taskUser;
    }

    private CurrentUser ownerUser(long userId) {
        if (userId == taskUser.userId()) {
            return taskUser;
        }
        return new CurrentUser(userId, "user-" + userId, "user-" + userId, 0, List.of(), Set.of("archive:read"));
    }

    private static boolean legalName(String name) {
        return name != null && !name.isBlank() && name.trim().length() <= 64;
    }

    private static String sourceSummary(Map<String, Object> properties) {
        return properties == null ? "" : properties.toString();
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText();
    }

    private void persist() {
        if (taskRepository != null) {
            synchronized (persistLock) {
                try {
                    StoreSnapshot snapshot = snapshot();
                    taskRepository.saveTaggingRun("tagging-state", "active", mapper.writeValueAsString(snapshot));
                } catch (Exception ex) {
                    throw new IllegalStateException("failed to persist tagging state: " + ex.getMessage(), ex);
                }
            }
            return;
        }
        if (storeFile == null) {
            return;
        }
        synchronized (persistLock) {
        try {
            Files.createDirectories(storeFile.getParent());
            Path temp = storeFile.resolveSibling(storeFile.getFileName() + ".tmp");
            mapper.writeValue(temp.toFile(), snapshot());
            atomicReplace(temp, storeFile);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist tagging state: " + ex.getMessage(), ex);
        }
        }
    }

    private StoreSnapshot snapshot() {
        StoreSnapshot snapshot = new StoreSnapshot();
        snapshot.changed = new ArrayList<>(changed);
        snapshot.successfullyTagged = new ArrayList<>(successfullyTagged);
        snapshot.lastSuccessAt = lastSuccessAt == null ? null : lastSuccessAt.toString();
        snapshot.reviews = new ArrayList<>(reviews.values());
        return snapshot;
    }

    public void reloadFromStore() {
        changed.clear();
        reviews.clear();
        successfullyTagged.clear();
        lastSuccessAt = null;
        lastRun = new TaggingRun(0, 0, 0, "idle", null);
        load();
        seedNeverTaggedSubjects();
    }

    private void load() {
        try {
            StoreSnapshot snapshot = null;
            if (taskRepository != null) {
                String json = taskRepository.loadTaggingRun("tagging-state");
                if (json == null || json.isBlank()) {
                    return;
                }
                snapshot = mapper.readValue(json, StoreSnapshot.class);
            } else if (storeFile != null && Files.exists(storeFile)) {
                snapshot = mapper.readValue(storeFile.toFile(), StoreSnapshot.class);
            } else {
                return;
            }
            applySnapshot(snapshot);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to load tagging state: " + ex.getMessage(), ex);
        }
    }

    private void applySnapshot(StoreSnapshot snapshot) {
        changed.clear();
        reviews.clear();
        successfullyTagged.clear();
        if (snapshot.changed != null) {
            changed.addAll(snapshot.changed);
        }
        if (snapshot.successfullyTagged != null) {
            successfullyTagged.addAll(snapshot.successfullyTagged);
        }
        if (snapshot.lastSuccessAt != null && !snapshot.lastSuccessAt.isBlank()) {
            lastSuccessAt = Instant.parse(snapshot.lastSuccessAt);
        }
        if (snapshot.reviews != null) {
            for (TagReview review : snapshot.reviews) {
                reviews.put(review.id(), review);
            }
        }
    }

    private static void atomicReplace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private record ApplyStats(int autoApplied, int pendingReview) {
    }

    private static final class StoreSnapshot {
        public List<String> changed;
        public List<String> successfullyTagged;
        public String lastSuccessAt;
        public List<TagReview> reviews;
    }
}

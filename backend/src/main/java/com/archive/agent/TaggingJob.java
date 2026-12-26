package com.archive.agent;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class TaggingJob {
    private final ArchiveService archiveService;
    private final TagService tagService;
    private final TagExpert expert;
    private final CurrentUser taskUser;
    private final double threshold;
    private final int ratePerMinute;
    private final Path storeFile;
    private final ObjectMapper mapper;
    private final Set<String> changed = ConcurrentHashMap.newKeySet();
    private final Map<String, TagReview> reviews = new ConcurrentHashMap<>();
    private final List<Long> callTimes = new CopyOnWriteArrayList<>();
    private volatile Instant lastSuccessAt;
    private volatile TaggingRun lastRun = new TaggingRun(0, 0, 0, "idle", null);

    public TaggingJob(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold,
            int ratePerMinute,
            Path storeFile) {
        this.archiveService = archiveService;
        this.tagService = tagService;
        this.expert = expert;
        this.taskUser = taskUser;
        this.threshold = threshold;
        this.ratePerMinute = Math.max(1, ratePerMinute);
        this.storeFile = storeFile;
        this.mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(SerializationFeature.INDENT_OUTPUT);
        if (storeFile != null) {
            load();
        }
    }

    public static TaggingJob inMemory(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold) {
        return new TaggingJob(archiveService, tagService, expert, taskUser, threshold, 10_000, null);
    }

    public static TaggingJob persistent(
            ArchiveService archiveService,
            TagService tagService,
            TagExpert expert,
            CurrentUser taskUser,
            double threshold,
            int ratePerMinute,
            Path dataDir) {
        return new TaggingJob(
            archiveService, tagService, expert, taskUser, threshold, ratePerMinute,
            dataDir.resolve("tagging.json"));
    }

    public void markChanged(String iri) {
        if (iri == null || iri.isBlank()) {
            return;
        }
        changed.add(iri);
        persist();
    }

    public synchronized TaggingRun runOnce() {
        return runOnce(taskUser);
    }

    public synchronized TaggingRun runOnce(CurrentUser triggerUser) {
        CurrentUser actor = triggerUser == null ? taskUser : triggerUser;
        List<String> batch = new ArrayList<>(changed);
        batch.sort(String::compareTo);
        int processed = 0;
        int autoApplied = 0;
        int pendingReview = 0;
        try {
            for (String iri : batch) {
                if (!archiveService.hasSubject(iri)) {
                    changed.remove(iri);
                    continue;
                }
                ApplyStats publicStats = tagLayer(iri, "public", null, actor);
                autoApplied += publicStats.autoApplied();
                pendingReview += publicStats.pendingReview();
                for (Long ownerId : archiveService.privateOwnerIds(iri)) {
                    CurrentUser owner = ownerUser(ownerId);
                    ApplyStats privateStats = tagLayer(iri, "private", ownerId, owner);
                    autoApplied += privateStats.autoApplied();
                    pendingReview += privateStats.pendingReview();
                }
                processed++;
                changed.remove(iri);
            }
            lastSuccessAt = Instant.now();
            lastRun = new TaggingRun(processed, autoApplied, pendingReview, "completed", null);
            persist();
            return lastRun;
        } catch (RuntimeException ex) {
            lastRun = new TaggingRun(processed, autoApplied, pendingReview, "failed", ex.getMessage());
            persist();
            return lastRun;
        }
    }

    public List<TagReview> listReviews() {
        List<TagReview> pending = new ArrayList<>();
        for (TagReview review : reviews.values()) {
            if ("pending".equals(review.status())) {
                pending.add(review);
            }
        }
        pending.sort((left, right) -> left.createdAt().compareTo(right.createdAt()));
        return List.copyOf(pending);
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
        Tag tag = tagService.findByName(review.tagName());
        if (tag == null) {
            tag = tagService.createAuto(review.tagName(), taskUser);
        }
        tagService.applyAutoTag(review.archiveIri(), tag.id(), review.layer(), review.ownerUserId(), user);
        TagReview decided = withStatus(review, "approved");
        reviews.put(id, decided);
        persist();
        return decided;
    }

    public synchronized TagReview reject(String id, CurrentUser user) {
        TagReview review = requirePending(id);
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

    private ApplyStats tagLayer(String iri, String layer, Long ownerUserId, CurrentUser reader) {
        throttle();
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
                Tag tag = tagService.findByName(name);
                if (tag == null) {
                    tag = tagService.createAuto(name, taskUser);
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

    private void throttle() {
        long now = System.currentTimeMillis();
        callTimes.removeIf(time -> now - time > 60_000);
        if (callTimes.size() >= ratePerMinute) {
            long wait = 60_000 - (now - callTimes.get(0));
            if (wait > 0) {
                try {
                    Thread.sleep(Math.min(wait, 50));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        callTimes.add(System.currentTimeMillis());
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
        if (storeFile == null) {
            return;
        }
        try {
            Files.createDirectories(storeFile.getParent());
            StoreSnapshot snapshot = new StoreSnapshot();
            snapshot.changed = new ArrayList<>(changed);
            snapshot.lastSuccessAt = lastSuccessAt == null ? null : lastSuccessAt.toString();
            snapshot.reviews = new ArrayList<>(reviews.values());
            Path temp = storeFile.resolveSibling(storeFile.getFileName() + ".tmp");
            mapper.writeValue(temp.toFile(), snapshot);
            atomicReplace(temp, storeFile);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist tagging state: " + ex.getMessage(), ex);
        }
    }

    private void load() {
        if (storeFile == null || !Files.exists(storeFile)) {
            return;
        }
        try {
            StoreSnapshot snapshot = mapper.readValue(storeFile.toFile(), StoreSnapshot.class);
            changed.clear();
            reviews.clear();
            if (snapshot.changed != null) {
                changed.addAll(snapshot.changed);
            }
            if (snapshot.lastSuccessAt != null && !snapshot.lastSuccessAt.isBlank()) {
                lastSuccessAt = Instant.parse(snapshot.lastSuccessAt);
            }
            if (snapshot.reviews != null) {
                for (TagReview review : snapshot.reviews) {
                    reviews.put(review.id(), review);
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("failed to load tagging state: " + ex.getMessage(), ex);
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
        public String lastSuccessAt;
        public List<TagReview> reviews;
    }
}

package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.archive.ArchiveView;
import com.archive.avatar.AvatarService;
import com.archive.avatar.AvatarUpload;
import com.archive.communication.CommunicationEvent;
import com.archive.communication.CommunicationService;
import com.archive.ontology.AnalysisCatalog;
import com.archive.ontology.OntologyProposal;
import com.archive.ontology.OntologyService;
import com.archive.ontology.ProposedPropertyService;
import com.archive.relation.PersonRelation;
import com.archive.relation.RelationService;
import com.archive.store.HybridStore;
import com.archive.store.PostgresTaskRepository;
import com.archive.ontology.RecordField;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;
import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
import com.archive.qianxun.QianxunClient;
import com.archive.qianxun.QianxunExtractExpert;
import com.fasterxml.jackson.annotation.JsonIgnore;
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
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ExtractService {
    static final String SCHEMA_NS = "https://schema.org/";
    static final String ARCHIVE_NS = "https://archive.local/ontology/archive#";
    private static final String MANUAL_ENTRY = "manualEntry";
    static final String SQL_KIND = "sql";
    private static final List<String> PERSON_KEYS = List.of(
        SCHEMA_NS + "identifier", SCHEMA_NS + "email", SCHEMA_NS + "telephone");
    private static final List<String> ORG_KEYS = List.of(
        SCHEMA_NS + "leiCode", SCHEMA_NS + "taxID", SCHEMA_NS + "duns", SCHEMA_NS + "identifier");
    private static final Set<String> ARCHIVE_PROPERTY_LOCAL_NAMES = Set.of(
        "otherWorkLeverage", "remark", "wechatAccount", "highestEducation", "maritalStatus",
        "religion", "sourceDocument", "educationExperience", "workExperience", "activityTrack",
        "logisticsRecord", "eventRecord", "socialSpeech", "stainRecord", "researchReport",
        "economicRecord", "interestRecord", "highlightRecord", "healthRecord", "biometricRecord",
        "handwritingRecord", "otherRecord");

    private final OntologyService ontologyService;
    private final ArchiveService archiveService;
    private final ExtractExpert expert;
    private final QianxunExtractExpert qianxunExpert;
    private final PlatformClient platformClient;
    private final double threshold;
    private final Path storeFile;
    private final Path uploadDir;
    private HybridStore hybridStore;
    private PostgresTaskRepository taskRepository;
    private ProposedPropertyService proposedPropertyService;
    private RelationService relationService;
    private CommunicationService communicationService;
    private AvatarService avatarService;
    private com.archive.tag.TagService tagService;
    private final Map<String, byte[]> sqlUploads = new ConcurrentHashMap<>();
    private final java.util.concurrent.ExecutorService sqlExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "sql-import-worker");
            thread.setDaemon(true);
            return thread;
        });
    private final ObjectMapper mapper;
    private final Map<String, BatchRecord> batches = new ConcurrentHashMap<>();
    private final Map<String, TaskRecord> tasks = new ConcurrentHashMap<>();
    private final Map<String, ReviewRecord> reviews = new ConcurrentHashMap<>();
    private final Map<String, List<ItemRecord>> items = new ConcurrentHashMap<>();
    private final ExtractQueue queue;
    private final int maxRetries;
    private final int queueCapacity;
    private final java.util.concurrent.atomic.AtomicInteger outstanding = new java.util.concurrent.atomic.AtomicInteger();
    private final ThreadLocal<String> currentItemId = new ThreadLocal<>();
    private final ThreadLocal<ItemAvatarContext> currentAvatars = new ThreadLocal<>();

    public ExtractService(
            OntologyService ontologyService,
            ArchiveService archiveService,
            ExtractExpert expert,
            QianxunExtractExpert qianxunExpert,
            PlatformClient platformClient,
            double threshold,
            Path storeFile,
            Path uploadDir) {
        this(ontologyService, archiveService, expert, qianxunExpert, platformClient, threshold,
            storeFile, uploadDir, 4, 10_000, 1);
    }

    public ExtractService(
            OntologyService ontologyService,
            ArchiveService archiveService,
            ExtractExpert expert,
            QianxunExtractExpert qianxunExpert,
            PlatformClient platformClient,
            double threshold,
            Path storeFile,
            Path uploadDir,
            int concurrency,
            int ratePerMinute,
            int maxRetries) {
        this(ontologyService, archiveService, expert, qianxunExpert, platformClient, threshold,
            storeFile, uploadDir, concurrency, ratePerMinute, maxRetries, 100_000);
    }

    public ExtractService(
            OntologyService ontologyService,
            ArchiveService archiveService,
            ExtractExpert expert,
            QianxunExtractExpert qianxunExpert,
            PlatformClient platformClient,
            double threshold,
            Path storeFile,
            Path uploadDir,
            int concurrency,
            int ratePerMinute,
            int maxRetries,
            int queueCapacity) {
        this.ontologyService = ontologyService;
        this.archiveService = archiveService;
        this.expert = expert;
        this.qianxunExpert = qianxunExpert;
        this.platformClient = platformClient;
        this.threshold = threshold;
        this.storeFile = storeFile;
        this.uploadDir = uploadDir;
        this.queue = new ExtractQueue(concurrency, ratePerMinute);
        this.maxRetries = Math.max(0, maxRetries);
        this.queueCapacity = Math.max(1, queueCapacity);
        this.proposedPropertyService = new ProposedPropertyService(ontologyService, archiveService, null);
        this.mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(SerializationFeature.INDENT_OUTPUT);
    }

    public static ExtractService inMemory(ExtractExpert expert) {
        OntologyService ontology = OntologyService.loadDefault();
        return new ExtractService(ontology, new ArchiveService(ontology), expert, null, null, 0.90, null, null);
    }

    public static ExtractService inMemory(ExtractExpert expert, ArchiveService archives, OntologyService ontology) {
        return new ExtractService(ontology, archives, expert, null, null, 0.90, null, null);
    }

    public static ExtractService inMemory(ExtractExpert expert, int concurrency, int ratePerMinute, int maxRetries) {
        return inMemory(expert, concurrency, ratePerMinute, maxRetries, 100_000);
    }

    public static ExtractService inMemory(
            ExtractExpert expert, int concurrency, int ratePerMinute, int maxRetries, int queueCapacity) {
        OntologyService ontology = OntologyService.loadDefault();
        return new ExtractService(
            ontology, new ArchiveService(ontology), expert, null, null, 0.90, null, null,
            concurrency, ratePerMinute, maxRetries, queueCapacity);
    }

    public static ExtractService open(
            OntologyService ontology,
            ArchiveService archives,
            ExtractExpert expert,
            HybridStore store) {
        ExtractService service = new ExtractService(
            ontology, archives, expert, null, null, 0.90, null, null);
        service.hybridStore = store;
        service.taskRepository = new PostgresTaskRepository(store.jdbc());
        service.attachProposedProperties(ProposedPropertyService.open(ontology, archives, store));
        service.attachAnalysisServices(store, archives, ontology);
        service.load();
        return service;
    }

    public static ExtractService open(
            OntologyService ontology,
            ArchiveService archives,
            ExtractExpert expert,
            HybridStore store,
            int concurrency,
            int ratePerMinute,
            int maxRetries,
            int queueCapacity) {
        ExtractService service = new ExtractService(
            ontology, archives, expert, null, null, 0.90, null, null,
            concurrency, ratePerMinute, maxRetries, queueCapacity);
        service.hybridStore = store;
        service.taskRepository = new PostgresTaskRepository(store.jdbc());
        service.attachProposedProperties(ProposedPropertyService.open(ontology, archives, store));
        service.attachAnalysisServices(store, archives, ontology);
        service.load();
        return service;
    }

    public static ExtractService open(
            OntologyService ontology,
            ArchiveService archives,
            ExtractExpert expert,
            QianxunExtractExpert qianxunExpert,
            PlatformClient platformClient,
            HybridStore store,
            Path uploadDir,
            double threshold,
            int concurrency,
            int ratePerMinute,
            int maxRetries,
            int queueCapacity) {
        ExtractService service = new ExtractService(
            ontology, archives, expert, qianxunExpert, platformClient, threshold, null, uploadDir,
            concurrency, ratePerMinute, maxRetries, queueCapacity);
        service.hybridStore = store;
        service.taskRepository = new PostgresTaskRepository(store.jdbc());
        service.attachProposedProperties(ProposedPropertyService.open(ontology, archives, store));
        service.attachAnalysisServices(store, archives, ontology);
        service.load();
        return service;
    }

    public void attachAnalysisServices(HybridStore store, ArchiveService archives, OntologyService ontology) {
        if (store == null) {
            return;
        }
        this.relationService = RelationService.open(store, archives, ontology);
        this.communicationService = CommunicationService.open(store, archives, ontology);
    }

    public void attachTagService(com.archive.tag.TagService tagService) {
        this.tagService = tagService;
    }

    public void attachRelationService(RelationService relationService) {
        if (relationService != null) {
            this.relationService = relationService;
        }
    }

    public void attachAvatarService(AvatarService avatarService) {
        if (avatarService != null) {
            this.avatarService = avatarService;
        }
    }

    public void attachProposedProperties(ProposedPropertyService proposedPropertyService) {
        if (proposedPropertyService != null) {
            this.proposedPropertyService = proposedPropertyService;
        }
    }

    public ProposedPropertyService proposedProperties() {
        return proposedPropertyService;
    }

    public int promotePublishedFacts() {
        return proposedPropertyService.promotePublishedFacts();
    }

    public static ExtractService persistent(
            OntologyService ontology,
            ArchiveService archives,
            ExtractExpert expert,
            QianxunExtractExpert qianxunExpert,
            double threshold,
            Path dataDir) {
        if (dataDir == null) {
            throw new IllegalArgumentException("data directory is required");
        }
        ExtractService service = new ExtractService(
            ontology, archives, expert, qianxunExpert, null, threshold,
            dataDir.resolve("extract.json"), dataDir.resolve("uploads"));
        service.load();
        return service;
    }

    public ArchiveService archives() {
        return archiveService;
    }

    public void shutdown() {
        queue.shutdown();
        sqlExecutor.shutdownNow();
    }

    public String submitSql(byte[] content, String filename, String layer, CurrentUser user) {
        requireImportPermission(layer, user);
        String name = filename == null ? "" : filename.trim();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".sql")) {
            throw new IllegalArgumentException("请上传 .sql 文件");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("SQL 文件为空");
        }
        name = name.replace('\\', '_').replace('/', '_');
        String batchId = UUID.randomUUID().toString();
        String normalizedLayer = layer.trim().toLowerCase(Locale.ROOT);
        synchronized (this) {
            BatchRecord batch = new BatchRecord(batchId, normalizedLayer, user.userId(), 0, "queued");
            batch.kind = SQL_KIND;
            batch.filename = name;
            batch.createdAt = Instant.now();
            batch.ownerName = user.trueName() == null || user.trueName().isBlank() ? user.loginName() : user.trueName();
            batches.put(batchId, batch);
            items.put(batchId, new java.util.concurrent.CopyOnWriteArrayList<>());
            persistUpload(batchId, name, content);
            persistMeta();
        }
        if (uploadDir == null) {
            sqlUploads.put(batchId, content);
        }
        scheduleSql(batchId, user, null);
        return batchId;
    }

    private void scheduleSql(String batchId, CurrentUser user, Set<Integer> only) {
        try {
            sqlExecutor.execute(() -> runSql(batchId, user, only));
        } catch (java.util.concurrent.RejectedExecutionException ex) {
            failSqlBatch(batchId, "导入服务已停止");
        }
    }

    private byte[] sqlContent(BatchRecord batch) {
        byte[] content = sqlUploads.get(batch.id);
        if (content != null) {
            return content;
        }
        ItemRecord probe = new ItemRecord();
        probe.batchId = batch.id;
        probe.filename = batch.filename;
        return loadItemContent(probe);
    }

    private void runSql(String batchId, CurrentUser user, Set<Integer> only) {
        BatchRecord batch = batches.get(batchId);
        if (batch == null) {
            return;
        }
        try {
            byte[] content = sqlContent(batch);
            batch.status = "running";
            int rows = SqlDumpParser.parse(sqlReader(content), row -> {
            });
            if (batch.total != rows) {
                synchronized (this) {
                    batch.total = rows;
                    persistMeta();
                }
            }
            SqlImporter importer = new SqlImporter(ontologyService, archiveService, relationService, tagService,
                new SqlImporter.Context(batchId, batch.filename, batch.layer, user,
                    batch.createdAt == null ? Instant.now() : batch.createdAt));
            int cursor = only == null ? batch.sqlCursor : 0;
            importer.run(sqlReader(content), cursor, only, (outcomes, next) -> {
                synchronized (this) {
                    List<ItemRecord> batchItems = items.computeIfAbsent(batchId,
                        key -> new java.util.concurrent.CopyOnWriteArrayList<>());
                    for (SqlImporter.Outcome outcome : outcomes) {
                        switch (outcome.status()) {
                            case "success" -> batch.success++;
                            case "pending_review" -> {
                                batch.pendingReview++;
                                ReviewRecord review = new ReviewRecord();
                                review.id = UUID.randomUUID().toString();
                                review.batchId = batchId;
                                review.taskId = batchId;
                                review.type = "Person";
                                review.layer = batch.layer;
                                review.ownerUserId = user.userId();
                                review.status = "pending";
                                review.reason = outcome.reason();
                                review.candidate = outcome.review();
                                review.createdAt = Instant.now();
                                reviews.put(review.id, review);
                            }
                            default -> {
                                batch.failed++;
                                batchItems.add(sqlFailure(batch, outcome.index(), outcome.error()));
                            }
                        }
                    }
                    batch.sqlCursor = Math.max(batch.sqlCursor, next);
                    persistMeta();
                }
            });
            finishBatch(batchId, batch.success, batch.failed, batch.pendingReview);
        } catch (RuntimeException ex) {
            failSqlBatch(batchId, ex.getMessage() == null ? "SQL 导入失败" : ex.getMessage());
        }
        synchronized (this) {
            if (batch.failed == 0) {
                sqlUploads.remove(batchId);
            }
        }
    }

    private static java.io.Reader sqlReader(byte[] content) {
        return new java.io.InputStreamReader(new java.io.ByteArrayInputStream(content),
            java.nio.charset.StandardCharsets.UTF_8);
    }

    private static ItemRecord sqlFailure(BatchRecord batch, int index, String error) {
        ItemRecord item = new ItemRecord();
        item.id = UUID.randomUUID().toString();
        item.batchId = batch.id;
        item.index = index;
        item.kind = SQL_KIND;
        item.layer = batch.layer;
        item.ownerUserId = batch.ownerUserId;
        item.status = "failed";
        item.error = error;
        item.filename = batch.filename;
        return item;
    }

    private void failSqlBatch(String batchId, String error) {
        synchronized (this) {
            BatchRecord batch = batches.get(batchId);
            if (batch == null) {
                return;
            }
            List<ItemRecord> batchItems = items.computeIfAbsent(batchId,
                key -> new java.util.concurrent.CopyOnWriteArrayList<>());
            batchItems.add(sqlFailure(batch, 0, error));
            batch.total = Math.max(batch.total, batch.success + batch.pendingReview + batch.failed + 1);
            finishBatch(batchId, batch.success, batch.failed + 1, batch.pendingReview);
        }
    }

    private String retrySql(BatchRecord batch, CurrentUser user) {
        Set<Integer> only = new LinkedHashSet<>();
        synchronized (this) {
            if (!isTerminal(batch.status)) {
                return batch.id;
            }
            List<ItemRecord> batchItems = items.computeIfAbsent(batch.id,
                key -> new java.util.concurrent.CopyOnWriteArrayList<>());
            if (batchItems.isEmpty()) {
                return batch.id;
            }
            boolean whole = false;
            for (ItemRecord item : batchItems) {
                if (item.index == 0) {
                    whole = true;
                } else {
                    only.add(item.index);
                }
            }
            batchItems.clear();
            batch.failed = 0;
            batch.status = "running";
            persistMeta();
            if (whole) {
                if (batch.sqlCursor == 0) {
                    batch.total = 0;
                }
                for (int index = batch.sqlCursor + 1; index <= batch.total; index++) {
                    only.add(index);
                }
            }
        }
        CurrentUser owner = user.isAdmin() && user.userId() != batch.ownerUserId
            ? new CurrentUser(batch.ownerUserId, "retry", batch.ownerName == null ? "retry" : batch.ownerName, 0,
                List.of(), Set.of("archive:import", "archive:write"))
            : user;
        scheduleSql(batch.id, owner, only.isEmpty() ? null : only);
        return batch.id;
    }

    public ExtractResult importStructured(List<Map<String, Object>> records, String layer, CurrentUser user) {
        String batchId = submitStructured(records, layer, user);
        await(batchId);
        return resultOf(batchId);
    }

    public ExtractResult importUnstructured(byte[] content, String filename, String layer, CurrentUser user) {
        String batchId = submitUnstructured(content, filename, layer, user);
        await(batchId);
        return resultOf(batchId);
    }

    public String submitStructured(List<Map<String, Object>> records, String layer, CurrentUser user) {
        return submitStructured(records, layer, user, null);
    }

    public String submitStructured(
            List<Map<String, Object>> records, String layer, CurrentUser user, String filename) {
        return submitBatch(records, layer, user, filename);
    }

    public String submitBatch(List<Map<String, Object>> records, String layer, CurrentUser user) {
        return submitBatch(records, layer, user, null);
    }

    public String submitBatch(
            List<Map<String, Object>> records, String layer, CurrentUser user, String filename) {
        requireImportPermission(layer, user);
        String batchId = UUID.randomUUID().toString();
        List<Map<String, Object>> source = records == null ? List.of() : records;
        requireQueueCapacity(source.size());
        List<ItemRecord> batchItems = new ArrayList<>();
        for (int i = 0; i < source.size(); i++) {
            Map<String, Object> record = source.get(i) == null ? Map.of() : new LinkedHashMap<>(source.get(i));
            batchItems.add(ItemRecord.structured(batchId, i, record, layer, user.userId()));
        }
        synchronized (this) {
            BatchRecord batch = new BatchRecord(batchId, layer, user.userId(), batchItems.size(), "queued");
            batch.remaining = batchItems.size();
            batch.kind = "structured";
            batch.filename = blankToNull(filename);
            batch.createdAt = Instant.now();
            batches.put(batchId, batch);
            items.put(batchId, batchItems);
            persist();
        }
        if (batchItems.isEmpty()) {
            finishBatch(batchId, 0, 0, 0);
            return batchId;
        }
        for (ItemRecord item : batchItems) {
            enqueue(item, user);
        }
        return batchId;
    }

    public String submitUnstructured(byte[] content, String filename, String layer, CurrentUser user) {
        requireImportPermission(layer, user);
        requireQueueCapacity(1);
        String batchId = UUID.randomUUID().toString();
        byte[] bytes = content == null ? new byte[0] : content;
        String name = filename == null || filename.isBlank() ? "upload.bin" : filename;
        persistUpload(batchId, name, bytes);
        ItemRecord item = ItemRecord.unstructured(batchId, name, bytes, layer, user.userId());
        synchronized (this) {
            BatchRecord batch = new BatchRecord(batchId, layer, user.userId(), 1, "queued");
            batch.remaining = 1;
            batch.kind = "unstructured";
            batch.filename = name;
            batch.createdAt = Instant.now();
            batches.put(batchId, batch);
            items.put(batchId, new ArrayList<>(List.of(item)));
            persist();
        }
        enqueue(item, user);
        return batchId;
    }

    private void enqueue(ItemRecord item, CurrentUser user) {
        persistItem(item);
        outstanding.incrementAndGet();
        queue.submit(() -> processItem(item, user), () -> failInterrupted(item, user));
    }

    private void requireQueueCapacity(int incoming) {
        if (incoming <= 0) {
            return;
        }
        if (outstanding.get() + incoming > queueCapacity) {
            throw new IllegalArgumentException("抽取队列已满，请稍后重试或等待当前批次完成");
        }
    }

    private void failInterrupted(ItemRecord item, CurrentUser user) {
        synchronized (this) {
            if (itemTerminal(item.status)) {
                return;
            }
            recordFailedTask(item.batchId, item.kind, item.layer, user, "extract worker interrupted");
            completeItem(item, new Counts(), "extract worker interrupted");
        }
    }

    public void await(String batchId) {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            BatchRecord batch = batches.get(batchId);
            if (batch != null && isTerminal(batch.status)) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public BatchProgress progress(String batchId) {
        return progress(batchId, null);
    }

    public BatchProgress progress(String batchId, CurrentUser user) {
        BatchRecord batch = batches.get(batchId);
        if (batch == null) {
            throw new ExtractNotFoundException("batch not found");
        }
        if (user != null && !user.isAdmin() && batch.ownerUserId != user.userId()) {
            throw new ExtractForbiddenException("permission denied");
        }
        return new BatchProgress(
            batch.id, batch.status, batch.total, batch.success, batch.failed, batch.pendingReview,
            failedItemError(batch.id));
    }

    public List<BatchTask> listBatches(CurrentUser user) {
        List<BatchTask> result = new ArrayList<>();
        for (BatchRecord batch : batches.values()) {
            if (user != null && !user.isAdmin() && batch.ownerUserId != user.userId()) {
                continue;
            }
            result.add(toTask(batch));
        }
        result.sort((left, right) -> {
            Instant leftAt = left.createdAt();
            Instant rightAt = right.createdAt();
            if (leftAt == null && rightAt == null) {
                return right.batchId().compareTo(left.batchId());
            }
            if (leftAt == null) {
                return 1;
            }
            if (rightAt == null) {
                return -1;
            }
            int compared = rightAt.compareTo(leftAt);
            return compared != 0 ? compared : right.batchId().compareTo(left.batchId());
        });
        return result;
    }

    private BatchTask toTask(BatchRecord batch) {
        String kind = batch.kind;
        String filename = batch.filename;
        if (kind == null || filename == null) {
            List<ItemRecord> batchItems = items.getOrDefault(batch.id, List.of());
            if (!batchItems.isEmpty()) {
                ItemRecord first = batchItems.get(0);
                if (kind == null) {
                    kind = first.kind;
                }
                if (filename == null) {
                    filename = first.filename;
                }
            }
        }
        return new BatchTask(
            batch.id,
            batch.status,
            batch.total,
            batch.success,
            batch.failed,
            batch.pendingReview,
            batch.layer,
            kind == null ? "structured" : kind,
            filename,
            batch.createdAt,
            failedItemError(batch.id)
        );
    }

    private String failedItemError(String batchId) {
        for (ItemRecord item : items.getOrDefault(batchId, List.of())) {
            if ("failed".equals(item.status) && item.error != null && !item.error.isBlank()) {
                return item.error;
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public String retryFailed(String batchId, CurrentUser user) {
        BatchRecord batch = batches.get(batchId);
        if (batch == null) {
            throw new ExtractNotFoundException("batch not found");
        }
        if (user == null || (!user.isAdmin() && batch.ownerUserId != user.userId())) {
            throw new ExtractForbiddenException("permission denied");
        }
        if (SQL_KIND.equals(batch.kind)) {
            return retrySql(batch, user);
        }
        List<ItemRecord> batchItems = items.getOrDefault(batchId, List.of());
        List<ItemRecord> failedItems = new ArrayList<>();
        synchronized (this) {
            for (ItemRecord item : batchItems) {
                if ("failed".equals(item.status)) {
                    failedItems.add(item);
                }
            }
            if (failedItems.isEmpty()) {
                return batchId;
            }
            requireQueueCapacity(failedItems.size());
            for (ItemRecord item : failedItems) {
                item.status = "queued";
                item.error = null;
            }
            batch.failed = Math.max(0, batch.failed - failedItems.size());
            batch.remaining = openCount(batchId);
            batch.status = "running";
            persistMeta();
        }
        CurrentUser owner = user.isAdmin()
            ? new CurrentUser(batch.ownerUserId, "retry", "retry", 0, List.of(),
                Set.of("archive:import", "archive:write"))
            : user;
        for (ItemRecord item : failedItems) {
            persistItem(item);
            enqueue(item, owner);
        }
        return batchId;
    }

    public ExtractResult resultOf(String batchId) {
        BatchRecord batch = batches.get(batchId);
        if (batch == null) {
            throw new ExtractNotFoundException("batch not found");
        }
        return new ExtractResult(
            batch.id, batch.status, batch.success, batch.pendingReview, batch.failed, batch.total);
    }

    public List<ExtractReview> listReviews(CurrentUser user) {
        requireReviewPermission(user);
        List<ExtractReview> items = new ArrayList<>();
        for (ReviewRecord review : reviews.values()) {
            if ("pending".equals(review.status) && canSeeReview(review, user)) {
                items.add(review.toView());
            }
        }
        items.sort((left, right) -> left.createdAt().compareTo(right.createdAt()));
        return items;
    }

    public ExtractReview approve(String reviewId, CurrentUser user) {
        return approve(reviewId, user, null);
    }

    public ExtractReview approve(String reviewId, CurrentUser user, Map<String, Object> confirmedIris) {
        requireReviewPermission(user);
        synchronized (this) {
            ReviewRecord review = requireReview(reviewId);
            requireVisibleReview(review, user);
            if (!"pending".equals(review.status)) {
                throw new IllegalArgumentException("review is not pending");
            }
            if (Boolean.TRUE.equals(review.candidate.get(MANUAL_ENTRY))) {
                throw new IllegalArgumentException("该内容与结构化记录同名，不能直接通过。请在人物详情手工录入后驳回此项");
            }
            CurrentUser owner = ownerUser(review);
            applyConfirmedPersonIris(review, confirmedIris);
            String approvedIri = ingestCandidate(review.type, review.layer, review.candidate, owner, true, review.batchId);
            if (approvedIri != null && !approvedIri.isBlank()) {
                review.candidate.put("approvedIri", approvedIri);
                if (review.candidate.get("existingIri") == null) {
                    review.candidate.put("existingIri", approvedIri);
                }
                if (review.candidate.get("sqlImport") instanceof Map<?, ?> sql) {
                    BatchRecord batch = batches.get(review.batchId);
                    new SqlImporter(ontologyService, archiveService, relationService, tagService,
                        new SqlImporter.Context(review.batchId, batch == null ? "" : batch.filename, review.layer,
                            owner, batch == null || batch.createdAt == null ? Instant.now() : batch.createdAt))
                        .applyReviewed(approvedIri, stringifyKeys(sql));
                } else {
                    backfillPendingRelations(review, approvedIri);
                    storeApprovedProposedFacts(review, approvedIri, owner);
                    enqueueApprovedRecordValues(review, approvedIri, owner);
                }
            }
            review.status = "approved";
            review.decidedAt = Instant.now();
            persist();
            return review.toView();
        }
    }

    public ExtractReview reject(String reviewId, String reason, CurrentUser user) {
        requireReviewPermission(user);
        synchronized (this) {
            ReviewRecord review = requireReview(reviewId);
            requireVisibleReview(review, user);
            if (!"pending".equals(review.status)) {
                throw new IllegalArgumentException("review is not pending");
            }
            review.status = "rejected";
            review.rejectReason = reason == null ? "" : reason.trim();
            review.decidedAt = Instant.now();
            persist();
            return review.toView();
        }
    }

    public ExtractReview getReview(String reviewId) {
        return requireReview(reviewId).toView();
    }

    private void processItem(ItemRecord item, CurrentUser user) {
        markRunning(item.batchId);
        item.status = "running";
        persistItem(item);
        currentItemId.set(item.id);
        try {
            Exception lastError = null;
            int attempts = 0;
            while (attempts <= maxRetries) {
                attempts++;
                item.attempts = attempts;
                try {
                    ParsedExtraction parsed;
                    if ("unstructured".equals(item.kind)) {
                        byte[] content = loadItemContent(item);
                        persistUpload(item.batchId, item.filename, content);
                        String fileId = uploadToExpert(user.userId(), item.filename, content);
                        parsed = callExpert(user, "unstructured", null, item.filename, fileId);
                        currentAvatars.set(new ItemAvatarContext(
                            MaterialAvatarExtractor.extract(content, item.filename),
                            parsed.persons.size()));
                    } else {
                        String payload = mapper.writeValueAsString(List.of(item.record));
                        parsed = callExpert(user, "structured", payload, null, null);
                        currentAvatars.set(new ItemAvatarContext(
                            MaterialAvatarExtractor.fromRecord(item.record),
                            parsed.persons.size()));
                    }
                    synchronized (this) {
                        ItemWriteLog writes = new ItemWriteLog();
                        Set<String> reviewsBefore = snapshotReviewIds();
                        try {
                            Counts counts = ingestParsed(item.batchId, parsed, item.layer, user, writes);
                            if (counts.failed > 0 && counts.success == 0 && counts.pending == 0) {
                                throw new ExtractExpertException("item produced no usable extraction");
                            }
                            completeItem(item, counts, null);
                            return;
                        } catch (Exception ingestError) {
                            archiveService.rollbackExtractItem(writes.createdIris, writes.previousStates);
                            rollbackPersonRelations(writes.createdRelationIris);
                            rollbackCommunications(writes.createdCommunicationIds);
                            discardReviewsSince(reviewsBefore);
                            throw ingestError;
                        }
                    }
                } catch (Exception ex) {
                    lastError = ex;
                }
            }
            recordFailedTask(item.batchId, item.kind, item.layer, user, lastError == null ? "extract failed" : lastError.getMessage());
            completeItem(item, new Counts(), lastError == null ? "extract failed" : lastError.getMessage());
        } finally {
            currentItemId.remove();
            currentAvatars.remove();
        }
    }

    private Set<String> snapshotReviewIds() {
        return Set.copyOf(reviews.keySet());
    }

    private void discardReviewsSince(Set<String> before) {
        reviews.entrySet().removeIf(entry -> !before.contains(entry.getKey()));
        persist();
    }

    private void completeItem(ItemRecord item, Counts counts, String error) {
        synchronized (this) {
            BatchRecord batch = batches.get(item.batchId);
            if (batch == null) {
                return;
            }
            if (error != null) {
                item.status = "failed";
                item.error = error;
                batch.failed += 1;
            } else if (counts.pending > 0 && counts.success == 0) {
                item.status = "pending_review";
                batch.pendingReview += Math.max(counts.pending, 1);
            } else {
                item.status = "success";
                batch.success += Math.max(counts.success, 1);
                batch.pendingReview += counts.pending;
                batch.failed += counts.failed;
            }
            batch.remaining = openCount(item.batchId);
            outstanding.updateAndGet(value -> Math.max(0, value - 1));
            persistItem(item);
            persistMeta();
            if (batch.remaining == 0) {
                finishBatch(batch.id, batch.success, batch.failed, batch.pendingReview);
            }
        }
    }

    private ParsedExtraction callExpert(
            CurrentUser user, String sourceKind, String payload, String fileName, String fileId) {
        ExtractCall call = new ExtractCall(
            user.userId(), sourceKind, payload, fileName, fileId, publishedPropertyList(),
            publishedRelationTypes(), publishedCommunicationChannels());
        String raw;
        try {
            queue.acquireRate();
            raw = expert.extract(call);
        } catch (ExtractExpertException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ExtractExpertException("extract interrupted before expert call", ex);
        } catch (RuntimeException ex) {
            throw new ExtractExpertException("extract expert failed: " + ex.getMessage(), ex);
        }
        return parseExpertJson(raw);
    }

    private String uploadToExpert(long userId, String filename, byte[] content) {
        if (expert instanceof FallbackExtractExpert fallback) {
            return fallback.upload(userId, filename, content);
        }
        if (qianxunExpert != null) {
            return qianxunExpert.upload(userId, filename, content);
        }
        return "local-" + UUID.randomUUID();
    }

    private Counts ingestParsed(
            String batchId, ParsedExtraction parsed, String layer, CurrentUser user, ItemWriteLog writes) {
        Counts counts = new Counts();
        Map<Integer, String> personIris = new LinkedHashMap<>();
        Map<Integer, String> orgIris = new LinkedHashMap<>();
        for (int i = 0; i < parsed.persons.size(); i++) {
            counts.add(ingestEntity(
                batchId, "Person", parsed.persons.get(i), layer, user, personIris, i, writes, parsed.proposedProperties));
        }
        for (int i = 0; i < parsed.organizations.size(); i++) {
            counts.add(ingestEntity(
                batchId, "Organization", parsed.organizations.get(i), layer, user, orgIris, i, writes, parsed.proposedProperties));
        }
        counts.pending += ingestRelations(batchId, parsed.relations, personIris, orgIris, layer, user, writes);
        counts.pending += ingestPersonRelations(
            batchId, parsed.personRelations, personIris, parsed.persons.isEmpty(), layer, user, writes);
        counts.pending += ingestCommunications(
            batchId, parsed.communications, personIris, parsed.persons.isEmpty(), layer, user, writes);
        counts.pending += ingestProposedFacts(batchId, parsed, personIris, orgIris, layer, user);
        for (Map<String, Object> fragment : parsed.unaligned) {
            enqueueReview(batchId, "Unaligned", layer, user, fragment, "unaligned fragment");
            counts.pending++;
        }
        if (parsed.persons.isEmpty() && parsed.organizations.isEmpty() && parsed.unaligned.isEmpty()) {
            counts.failed++;
            recordFailedTask(batchId, "empty", layer, user, "expert returned no entities");
        }
        return counts;
    }

    private int ingestRelations(
            String batchId,
            List<Relation> relations,
            Map<Integer, String> personIris,
            Map<Integer, String> orgIris,
            String layer,
            CurrentUser user,
            ItemWriteLog writes) {
        int pending = 0;
        for (Relation relation : relations) {
            String personIri = personIris.get(relation.personIndex);
            String orgIri = orgIris.get(relation.organizationIndex);
            String property = normalizeIri(relation.property);
            Map<String, Object> candidate = new LinkedHashMap<>();
            candidate.put("personIndex", relation.personIndex);
            candidate.put("organizationIndex", relation.organizationIndex);
            candidate.put("personIri", personIri);
            candidate.put("organizationIri", orgIri);
            candidate.put("property", property);
            candidate.put("confidence", relation.confidence);
            candidate.put("batchId", batchId);
            boolean knownProperty = (SCHEMA_NS + "worksFor").equals(property)
                || (SCHEMA_NS + "alumniOf").equals(property)
                || (SCHEMA_NS + "affiliation").equals(property);
            if (personIri == null || orgIri == null || relation.confidence < threshold || !knownProperty) {
                enqueueReview(batchId, "Relation", layer, user, candidate, "relation requires review");
                pending++;
                continue;
            }
            try {
                writes.rememberExisting(personIri, archiveService.captureSubjectState(personIri));
                archiveService.ingestExisting(personIri, Map.of(property, orgIri), layer, user);
                if ((SCHEMA_NS + "worksFor").equals(property)) {
                    ensureWorkExperience(personIri, orgIri, layer, user);
                }
            } catch (RuntimeException ex) {
                enqueueReview(batchId, "Relation", layer, user, candidate, "relation write failed: " + ex.getMessage());
                pending++;
            }
        }
        return pending;
    }

    private int ingestPersonRelations(
            String batchId,
            List<PersonRelationCandidate> relations,
            Map<Integer, String> personIris,
            boolean personsMissing,
            String layer,
            CurrentUser user,
            ItemWriteLog writes) {
        int pending = 0;
        if (relations == null || relations.isEmpty()) {
            return pending;
        }
        for (PersonRelationCandidate relation : relations) {
            String fromIri = personsMissing
                ? null
                : alignPersonEndpoint(relation.fromPersonIndex, relation.fromIdentity, personIris, user);
            String toIri = personsMissing
                ? null
                : alignPersonEndpoint(relation.toPersonIndex, relation.toIdentity, personIris, user);
            Map<String, Object> candidate = personRelationCandidate(batchId, relation, fromIri, toIri);
            boolean knownType = relation.type != null
                && ontologyService.analysisCatalog().hasRelationType(relation.type);
            if (personsMissing || fromIri == null || toIri == null || relation.confidence < threshold || !knownType
                    || relationService == null) {
                enqueueReview(batchId, "PersonRelation", layer, user, candidate, "person relation requires review");
                pending++;
                continue;
            }
            try {
                Long ownerUserId = "private".equals(layer) ? user.userId() : null;
                if (existingPersonRelation(fromIri, toIri, relation.type, layer, ownerUserId) != null) {
                    continue;
                }
                String iri = relationService.write(new PersonRelation(
                    null,
                    fromIri,
                    toIri,
                    relation.type,
                    layer,
                    ownerUserId,
                    relation.confidence,
                    batchId,
                    false));
                writes.createdRelationIris.add(iri);
            } catch (RuntimeException ex) {
                enqueueReview(
                    batchId, "PersonRelation", layer, user, candidate,
                    "person relation write failed: " + ex.getMessage());
                pending++;
            }
        }
        return pending;
    }

    private void rollbackPersonRelations(Set<String> relationIris) {
        if (relationService == null || relationIris == null || relationIris.isEmpty()) {
            return;
        }
        for (String iri : relationIris) {
            relationService.delete(iri);
        }
    }

    private int ingestCommunications(
            String batchId,
            List<CommunicationCandidate> communications,
            Map<Integer, String> personIris,
            boolean personsMissing,
            String layer,
            CurrentUser user,
            ItemWriteLog writes) {
        int pending = 0;
        if (communications == null || communications.isEmpty()) {
            return pending;
        }
        for (CommunicationCandidate event : communications) {
            String subjectIri = personsMissing
                ? null
                : alignPersonEndpoint(event.subjectPersonIndex, event.subjectIdentity, personIris, user);
            String peerIri = personsMissing
                ? null
                : alignPersonEndpoint(event.peerPersonIndex, event.peerIdentity, personIris, user);
            Instant occurredAt = parseOccurredAt(event.occurredAt);
            String direction = event.direction == null || event.direction.isBlank() ? "unknown" : event.direction;
            Map<String, Object> candidate = communicationCandidate(
                batchId, event, subjectIri, peerIri, occurredAt, direction);
            boolean knownChannel = event.channel != null
                && !event.channel.isBlank()
                && ontologyService.analysisCatalog().hasChannel(event.channel);
            if (personsMissing || subjectIri == null || peerIri == null || event.confidence < threshold
                    || !knownChannel || occurredAt == null || communicationService == null) {
                enqueueReview(batchId, "Communication", layer, user, candidate, "communication requires review");
                pending++;
                continue;
            }
            try {
                Long ownerUserId = "private".equals(layer) ? user.userId() : null;
                if (existingCommunication(subjectIri, peerIri, event.channel, occurredAt, direction, layer, ownerUserId) != null) {
                    continue;
                }
                String id = event.id == null || event.id.isBlank()
                    ? UUID.randomUUID().toString()
                    : event.id;
                communicationService.write(new CommunicationEvent(
                    id,
                    subjectIri,
                    peerIri,
                    event.channel,
                    occurredAt,
                    direction,
                    event.durationSeconds,
                    event.size,
                    layer,
                    ownerUserId,
                    event.confidence,
                    batchId));
                writes.createdCommunicationIds.add(id);
            } catch (RuntimeException ex) {
                enqueueReview(
                    batchId, "Communication", layer, user, candidate,
                    "communication write failed: " + ex.getMessage());
                pending++;
            }
        }
        return pending;
    }

    private void rollbackCommunications(Set<String> eventIds) {
        if (communicationService == null || eventIds == null || eventIds.isEmpty()) {
            return;
        }
        for (String id : eventIds) {
            communicationService.delete(id);
        }
    }

    private Map<String, Object> communicationCandidate(
            String batchId,
            CommunicationCandidate event,
            String subjectIri,
            String peerIri,
            Instant occurredAt,
            String direction) {
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("id", event.id);
        candidate.put("subjectPersonIndex", event.subjectPersonIndex);
        candidate.put("peerPersonIndex", event.peerPersonIndex);
        candidate.put("subjectIdentity", event.subjectIdentity);
        candidate.put("peerIdentity", event.peerIdentity);
        candidate.put("subjectIri", subjectIri);
        candidate.put("peerIri", peerIri);
        candidate.put("channel", event.channel);
        candidate.put("occurredAt", occurredAt == null ? event.occurredAt : occurredAt.toString());
        candidate.put("direction", direction);
        candidate.put("durationSeconds", event.durationSeconds);
        candidate.put("size", event.size);
        candidate.put("confidence", event.confidence);
        candidate.put("evidence", event.evidence);
        candidate.put("batchId", batchId);
        return candidate;
    }

    private static Instant parseOccurredAt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (RuntimeException ignored) {
            // try OffsetDateTime next
        }
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (RuntimeException ignored) {
            // try LocalDateTime next
        }
        try {
            return LocalDateTime.parse(raw).atZone(ZoneId.systemDefault()).toInstant();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private Map<String, Object> personRelationCandidate(
            String batchId, PersonRelationCandidate relation, String fromIri, String toIri) {
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("fromPersonIndex", relation.fromPersonIndex);
        candidate.put("toPersonIndex", relation.toPersonIndex);
        candidate.put("fromIdentity", relation.fromIdentity);
        candidate.put("toIdentity", relation.toIdentity);
        candidate.put("fromIri", fromIri);
        candidate.put("toIri", toIri);
        candidate.put("type", relation.type);
        candidate.put("confidence", relation.confidence);
        candidate.put("evidence", relation.evidence);
        candidate.put("batchId", batchId);
        return candidate;
    }

    private String alignPersonEndpoint(
            int personIndex,
            Map<String, Object> identity,
            Map<Integer, String> personIris,
            CurrentUser user) {
        if (personIndex >= 0) {
            String batchIri = personIris.get(personIndex);
            if (batchIri != null && !batchIri.isBlank()) {
                return batchIri;
            }
        }
        return alignPersonIdentity(identity, user);
    }

    private String alignPersonIdentity(Map<String, Object> identity, CurrentUser user) {
        if (identity == null || identity.isEmpty() || user == null) {
            return null;
        }
        Set<String> matched = new LinkedHashSet<>();
        for (String key : List.of("identifier", "email", "telephone")) {
            Object raw = identity.get(key);
            if (raw == null || String.valueOf(raw).isBlank()) {
                continue;
            }
            List<String> matches = archiveService.findIrisByProperty(
                "Person", SCHEMA_NS + key, raw, user);
            if (matches.size() > 1) {
                return null;
            }
            if (matches.size() == 1) {
                matched.add(matches.get(0));
            }
        }
        if (matched.size() == 1) {
            return matched.iterator().next();
        }
        return null;
    }

    private int ingestProposedFacts(
            String batchId,
            ParsedExtraction parsed,
            Map<Integer, String> personIris,
            Map<Integer, String> orgIris,
            String layer,
            CurrentUser user) {
        int pending = 0;
        for (ProposedProperty proposal : parsed.proposedProperties) {
            if (proposal.type == null || proposal.valueType == null
                    || proposal.type.isBlank() || proposal.valueType.isBlank()) {
                Map<String, Object> candidate = new LinkedHashMap<>();
                candidate.put("name", proposal.name);
                candidate.put("label", proposal.label);
                candidate.put("type", proposal.type);
                candidate.put("valueType", proposal.valueType);
                enqueueReview(batchId, "OntologyProposal", layer, user, candidate, "proposal requires review");
                pending++;
                continue;
            }
            try {
                proposedPropertyService.acceptProposal(
                    proposal.name, proposal.label, proposal.type, proposal.valueType,
                    proposal.multiValued, proposal.evidence);
            } catch (RuntimeException ex) {
                Map<String, Object> candidate = new LinkedHashMap<>();
                candidate.put("name", proposal.name);
                candidate.put("reason", ex.getMessage());
                enqueueReview(batchId, "OntologyProposal", layer, user, candidate, "proposal requires review");
                pending++;
            }
        }
        pending += storeProposedValues(batchId, "Person", parsed.persons, parsed.proposedProperties, personIris, layer, user);
        pending += storeProposedValues(
            batchId, "Organization", parsed.organizations, parsed.proposedProperties, orgIris, layer, user);
        return pending;
    }

    private int storeProposedValues(
            String batchId,
            String type,
            List<EntityCandidate> entities,
            List<ProposedProperty> proposals,
            Map<Integer, String> iris,
            String layer,
            CurrentUser user) {
        int pending = 0;
        for (int i = 0; i < entities.size(); i++) {
            String subjectIri = iris.get(i);
            if (subjectIri == null) {
                continue;
            }
            for (PropertyValue property : entities.get(i).properties) {
                ProposedProperty proposal = findProposal(type, property.iri, proposals);
                if (proposal == null) {
                    String synonym = ontologyService.resolvePublishedSynonym(property.iri, null);
                    if (synonym != null) {
                        continue;
                    }
                    continue;
                }
                String recordIri = publishedRecordIri(type, property.iri, proposals);
                if (recordIri != null) {
                    if (!blankRecordValue(property.value)
                            && (property.confidence < threshold
                                || !writePublishedRecord(subjectIri, recordIri, property.value, property.confidence, layer, user))) {
                        Map<String, Object> reviewCandidate = property.asMap(recordIri);
                        reviewCandidate.put("subjectIri", subjectIri);
                        enqueueReview(batchId, type, layer, user, reviewCandidate, "property requires review");
                        pending++;
                    }
                    continue;
                }
                OntologyProposal accepted;
                try {
                    accepted = proposedPropertyService.acceptProposal(
                        proposal.name, proposal.label, proposal.type, proposal.valueType,
                        proposal.multiValued, proposal.evidence);
                } catch (RuntimeException ex) {
                    enqueueReview(batchId, type, layer, user, property.asMap(property.iri), "proposal requires review");
                    pending++;
                    continue;
                }
                if ("mapped".equals(accepted.status())) {
                    continue;
                }
                boolean typeOk = proposedPropertyService.valueTypeValid(proposal.valueType, property.value);
                if (!typeOk || property.confidence < threshold) {
                    Map<String, Object> reviewCandidate = property.asMap(accepted.iri());
                    reviewCandidate.put("subjectIri", subjectIri);
                    reviewCandidate.put("valueType", proposal.valueType);
                    enqueueReview(batchId, type, layer, user, reviewCandidate, "proposed property requires review");
                    pending++;
                    continue;
                }
                proposedPropertyService.storePendingFact(
                    subjectIri,
                    accepted.iri(),
                    property.value,
                    property.confidence,
                    property.evidence,
                    layer,
                    "private".equals(layer) ? user.userId() : null,
                    batchId);
            }
        }
        return pending;
    }

    private void storeApprovedProposedFacts(ReviewRecord review, String subjectIri, CurrentUser user) {
        if (!"Person".equals(review.type) && !"Organization".equals(review.type)) {
            return;
        }
        Object rawProperties = review.candidate.get("properties");
        if (!(rawProperties instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> property)) {
                continue;
            }
            String rawIri = property.get("iri") == null ? null : String.valueOf(property.get("iri"));
            OntologyProposal proposal = findStoredProposal(review.type, rawIri);
            if (proposal == null || "mapped".equals(proposal.status()) || "rejected".equals(proposal.status())) {
                continue;
            }
            if (ontologyService.isPublishedProperty(review.type, proposal.iri())) {
                Object value = property.get("value");
                UiProperty definition = indexProperties(ontologyService.uiSchema(review.type)).get(proposal.iri());
                if (definition != null && "record".equals(definition.valueType())) {
                    value = coerceRecordValue(definition, value);
                }
                archiveService.ingestExisting(
                    subjectIri, Map.of(proposal.iri(), value), review.layer, user);
                continue;
            }
            boolean alreadyPending = proposedPropertyService.listPendingFacts().stream()
                .anyMatch(fact -> subjectIri.equals(fact.subjectIri()) && proposal.iri().equals(fact.propertyIri()));
            if (alreadyPending) {
                continue;
            }
            proposedPropertyService.storePendingFact(
                subjectIri,
                proposal.iri(),
                property.get("value"),
                property.get("confidence") instanceof Number number ? number.doubleValue() : 1.0,
                property.get("evidence") == null ? null : String.valueOf(property.get("evidence")),
                review.layer,
                "private".equals(review.layer) ? user.userId() : null,
                review.batchId);
        }
    }

    private void enqueueApprovedRecordValues(ReviewRecord review, String personIri, CurrentUser user) {
        if (!"Person".equals(review.type) || !(review.candidate.get("properties") instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> property)) {
                continue;
            }
            String recordIri = proposedPropertyService.publishedRecordIri(
                review.type, stringOrNull(property.get("iri")));
            if (recordIri != null && !blankRecordValue(property.get("value"))) {
                double confidence = property.get("confidence") instanceof Number number
                    ? number.doubleValue() : threshold;
                if (!writePublishedRecord(
                        personIri, recordIri, property.get("value"), confidence, review.layer, user)) {
                    Map<String, Object> value = stringifyKeys(property);
                    value.put("iri", recordIri);
                    value.put("subjectIri", personIri);
                    enqueueReview(review.batchId, review.type, review.layer, user, value, "property requires review");
                }
            }
        }
    }

    private void enqueueManualEntryReview(
            String batchId, String layer, CurrentUser user, String personIri, Map<String, Object> property) {
        ArchiveView view = archiveService.getVisible(personIri, user);
        Object name = firstValue(view.publicValues().get(SCHEMA_NS + "name"));
        // 公开层的复核项对所有复核人可见，不能带上导入人的私有姓名
        if (name == null && "private".equals(layer)) {
            name = firstValue(view.privateValues().get(SCHEMA_NS + "name"));
        }
        // 人物不能放进 subjectIri：ingestCandidate 会把 subjectIri 加 iri 的候选当作可写入的单个事实。
        Map<String, Object> candidate = new LinkedHashMap<>();
        if (name != null) {
            candidate.put("personName", name);
        }
        candidate.put("personIri", personIri);
        candidate.putAll(property);
        candidate.put(MANUAL_ENTRY, true);
        enqueueReview(batchId, "Person", layer, user, candidate, "与结构化记录同名，需在人物详情手工录入");
    }

    private String publishedRecordIri(String type, String rawIri, List<ProposedProperty> proposals) {
        ProposedProperty proposal = findProposal(type, rawIri, proposals);
        if (proposal == null) {
            return proposedPropertyService.publishedRecordIri(type, normalizeIri(rawIri));
        }
        if (ontologyService.resolvePublishedSynonym(proposal.name, proposal.label) != null) {
            return null;
        }
        return proposedPropertyService.publishedRecordIri(type, proposal.name);
    }

    private OntologyProposal findStoredProposal(String type, String rawIri) {
        if (rawIri == null) {
            return null;
        }
        String local = rawIri;
        int hash = local.lastIndexOf('#');
        int slash = local.lastIndexOf('/');
        int idx = Math.max(hash, slash);
        if (idx >= 0) {
            local = local.substring(idx + 1);
        }
        for (OntologyProposal proposal : proposedPropertyService.listProposals()) {
            if (proposal.subjectType() != null && !type.equals(proposal.subjectType())) {
                continue;
            }
            if (rawIri.equals(proposal.iri())
                    || rawIri.equals(proposal.proposedName())
                    || rawIri.equals(proposal.label())
                    || local.equalsIgnoreCase(proposal.proposedName())) {
                return proposal;
            }
        }
        return null;
    }

    private static String stringOrNull(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        return text.isBlank() || "null".equals(text) ? null : text;
    }

    private boolean isProposedProperty(String type, String rawIri, List<ProposedProperty> proposals) {
        return findProposal(type, rawIri, proposals) != null;
    }

    private ProposedProperty findProposal(String type, String rawIri, List<ProposedProperty> proposals) {
        if (rawIri == null || proposals == null) {
            return null;
        }
        String needle = rawIri.trim();
        String local = needle;
        int hash = local.lastIndexOf('#');
        int slash = local.lastIndexOf('/');
        int idx = Math.max(hash, slash);
        if (idx >= 0) {
            local = local.substring(idx + 1);
        }
        for (ProposedProperty proposal : proposals) {
            if (proposal.type != null && !type.equals(proposal.type)) {
                continue;
            }
            if (proposal.name == null && proposal.label == null) {
                continue;
            }
            String proposalLocal = proposal.name == null ? "" : proposal.name;
            int pHash = proposalLocal.lastIndexOf('#');
            int pSlash = proposalLocal.lastIndexOf('/');
            int pIdx = Math.max(pHash, pSlash);
            if (pIdx >= 0) {
                proposalLocal = proposalLocal.substring(pIdx + 1);
            }
            if (needle.equals(proposal.name)
                    || needle.equals(proposal.label)
                    || local.equalsIgnoreCase(proposalLocal)
                    || (proposal.label != null && needle.equalsIgnoreCase(proposal.label))) {
                return proposal;
            }
        }
        return null;
    }

    private Counts ingestEntity(
            String batchId,
            String type,
            EntityCandidate entity,
            String layer,
            CurrentUser user,
            Map<Integer, String> iris,
            int index,
            ItemWriteLog writes,
            List<ProposedProperty> proposals) {
        Counts counts = new Counts();
        UiSchema schema = ontologyService.uiSchema(type);
        Map<String, UiProperty> published = indexProperties(schema);
        Map<String, Object> accepted = new LinkedHashMap<>();
        List<Map<String, Object>> held = new ArrayList<>();
        boolean propertyIssue = false;
        for (PropertyValue property : entity.properties) {
            String iri = normalizeIri(property.iri);
            UiProperty definition = published.get(iri);
            Map<String, Object> snapshot = property.asMap(iri);
            ProposedProperty proposal = findProposal(type, property.iri, proposals);
            if (proposal != null) {
                String mapped = ontologyService.resolvePublishedSynonym(proposal.name, proposal.label);
                if (mapped == null) {
                    continue;
                }
                definition = published.get(mapped);
                iri = mapped;
            } else {
                String synonym = ontologyService.resolvePublishedSynonym(property.iri, property.iri);
                if (definition == null && synonym != null) {
                    definition = published.get(synonym);
                    iri = synonym;
                }
            }
            if (definition == null || definition.deprecated()) {
                held.add(snapshot);
                propertyIssue = true;
                continue;
            }
            if (MaterialAvatarExtractor.isAvatarProperty(iri)
                    && (MaterialAvatarExtractor.looksLikeEmbeddedImage(property.value)
                        || materialImageHint(property.value))) {
                continue;
            }
            Object value = property.value;
            if ("record".equals(definition.valueType())) {
                if (blankRecordValue(value)) {
                    continue;
                }
                value = coerceRecordValue(definition, value);
            }
            if (!typeValid(definition, value)) {
                if ("object".equals(definition.valueType())) {
                    continue;
                }
                held.add(snapshot);
                propertyIssue = true;
                continue;
            }
            if (property.confidence < threshold) {
                held.add(snapshot);
                propertyIssue = true;
                continue;
            }
            putValue(accepted, iri, value, true);
        }
        Alignment alignment = align(type, accepted, user);
        Map<String, Object> candidate = candidateMap(type, entity, accepted, held, alignment, proposals);
        candidate.put("index", index);
        MaterialAvatarExtractor.MaterialImage importedAvatar = "Person".equals(type)
            ? chooseImportedAvatar(entity)
            : null;
        attachAvatarCandidate(candidate, importedAvatar);
        if (!alignment.auto || propertyIssue || accepted.isEmpty() || !hasName(accepted)) {
            String reason = !alignment.auto
                ? alignment.reason
                : (propertyIssue ? "property requires review" : "missing required name");
            enqueueReview(batchId, type, layer, user, candidate, reason);
            counts.pending++;
            return counts;
        }
        try {
            String iri;
            if (alignment.existingIri != null) {
                writes.rememberExisting(alignment.existingIri, archiveService.captureSubjectState(alignment.existingIri));
                archiveService.ingestExisting(alignment.existingIri, accepted, layer, user);
                iri = alignment.existingIri;
            } else {
                iri = archiveService.ingestNew(type, accepted, layer, user);
                writes.createdIris.add(iri);
            }
            if ("Person".equals(type)) {
                storeImportedAvatar(iri, layer, user, importedAvatar);
            }
            iris.put(index, iri);
            counts.success++;
        } catch (RuntimeException ex) {
            throw new ExtractExpertException("ingest constraint check failed: " + ex.getMessage(), ex);
        }
        return counts;
    }

    private String ingestCandidate(
            String type, String layer, Map<String, Object> candidate, CurrentUser user, boolean approved, String batchId) {
        if (batchId != null && candidate.get("batchId") == null) {
            candidate.put("batchId", batchId);
        }
        if ("Unaligned".equals(type)) {
            return null;
        }
        if ("OntologyProposal".equals(type)) {
            Object proposalType = candidate.get("type");
            Object valueType = candidate.get("valueType");
            if (proposalType != null && valueType != null
                    && !String.valueOf(proposalType).isBlank()
                    && !String.valueOf(valueType).isBlank()
                    && !"null".equals(String.valueOf(proposalType))
                    && !"null".equals(String.valueOf(valueType))) {
                proposedPropertyService.acceptProposal(
                    stringOrNull(candidate.get("name")),
                    stringOrNull(candidate.get("label")),
                    String.valueOf(proposalType),
                    String.valueOf(valueType),
                    true,
                    stringOrNull(candidate.get("evidence")));
            }
            return null;
        }
        if (candidate.get("subjectIri") != null && candidate.get("iri") != null && candidate.get("values") == null) {
            String subjectIri = String.valueOf(candidate.get("subjectIri"));
            String propertyIri = String.valueOf(candidate.get("iri"));
            if (!archiveService.hasSubject(subjectIri)) {
                throw new IllegalArgumentException("review candidate subject is missing");
            }
            String subjectType = archiveService.subjectType(subjectIri);
            if (!ontologyService.isPublishedProperty(subjectType, propertyIri)) {
                proposedPropertyService.storePendingFact(
                    subjectIri,
                    propertyIri,
                    candidate.get("value"),
                    candidate.get("confidence") instanceof Number number ? number.doubleValue() : 1.0,
                    stringOrNull(candidate.get("evidence")),
                    layer,
                    "private".equals(layer) ? user.userId() : null,
                    batchId);
                return subjectIri;
            }
            Object value = candidate.get("value");
            UiProperty definition = indexProperties(ontologyService.uiSchema(subjectType)).get(propertyIri);
            if (definition != null && "record".equals(definition.valueType())) {
                value = coerceRecordValue(definition, value);
            }
            archiveService.ingestExisting(subjectIri, Map.of(propertyIri, value), layer, user);
            return subjectIri;
        }
        if ("Relation".equals(type)) {
            Object personIri = firstNonBlank(
                candidate.get("personIri"), resolveReviewedIri(candidate, "personIndex", "Person", batchId, user));
            Object orgIri = firstNonBlank(
                candidate.get("organizationIri"),
                resolveReviewedIri(candidate, "organizationIndex", "Organization", batchId, user));
            Object property = candidate.get("property");
            if (personIri == null || orgIri == null || property == null) {
                throw new IllegalArgumentException("review candidate has no values");
            }
            candidate.put("personIri", String.valueOf(personIri));
            candidate.put("organizationIri", String.valueOf(orgIri));
            archiveService.ingestExisting(
                String.valueOf(personIri), Map.of(String.valueOf(property), String.valueOf(orgIri)), layer, user);
            if ((SCHEMA_NS + "worksFor").equals(String.valueOf(property))) {
                ensureWorkExperience(String.valueOf(personIri), String.valueOf(orgIri), layer, user);
            }
            return String.valueOf(personIri);
        }
        if ("PersonRelation".equals(type)) {
            Object fromIri = firstNonBlank(candidate.get("fromIri"), alignReviewedPerson(
                candidate, "fromPersonIndex", "fromIdentity", batchId, user));
            Object toIri = firstNonBlank(candidate.get("toIri"), alignReviewedPerson(
                candidate, "toPersonIndex", "toIdentity", batchId, user));
            Object relationType = candidate.get("type");
            if (!isExistingPerson(fromIri) || !isExistingPerson(toIri)) {
                throw new IllegalArgumentException("person relation endpoints must be existing persons");
            }
            if (relationType == null || relationService == null) {
                throw new IllegalArgumentException("review candidate has no values");
            }
            double confidence = candidate.get("confidence") instanceof Number number
                ? number.doubleValue() : threshold;
            Long ownerUserId = "private".equals(layer) ? user.userId() : null;
            if (existingPersonRelation(
                    String.valueOf(fromIri), String.valueOf(toIri), String.valueOf(relationType), layer, ownerUserId)
                    == null) {
                relationService.write(new PersonRelation(
                    null,
                    String.valueOf(fromIri),
                    String.valueOf(toIri),
                    String.valueOf(relationType),
                    layer,
                    ownerUserId,
                    confidence,
                    batchId,
                    false));
            }
            candidate.put("fromIri", String.valueOf(fromIri));
            candidate.put("toIri", String.valueOf(toIri));
            return String.valueOf(fromIri);
        }
        if ("Communication".equals(type)) {
            Object subjectIri = firstNonBlank(candidate.get("subjectIri"), alignReviewedPerson(
                candidate, "subjectPersonIndex", "subjectIdentity", batchId, user));
            Object peerIri = firstNonBlank(candidate.get("peerIri"), alignReviewedPerson(
                candidate, "peerPersonIndex", "peerIdentity", batchId, user));
            if (!isExistingPerson(subjectIri) || !isExistingPerson(peerIri)) {
                throw new IllegalArgumentException("communication endpoints must be existing persons");
            }
            if (communicationService == null) {
                throw new IllegalArgumentException("review candidate has no values");
            }
            Instant occurredAt = parseOccurredAt(stringOrNull(candidate.get("occurredAt")));
            String direction = stringOrNull(candidate.get("direction"));
            if (direction == null || direction.isBlank()) {
                direction = "unknown";
            }
            String eventId = stringOrNull(candidate.get("id"));
            if (eventId == null || eventId.isBlank()) {
                eventId = UUID.randomUUID().toString();
            }
            double confidence = candidate.get("confidence") instanceof Number number
                ? number.doubleValue() : threshold;
            Long ownerUserId = "private".equals(layer) ? user.userId() : null;
            String existingId = existingCommunication(
                String.valueOf(subjectIri),
                String.valueOf(peerIri),
                stringOrNull(candidate.get("channel")),
                occurredAt,
                direction,
                layer,
                ownerUserId);
            if (existingId != null) {
                eventId = existingId;
            } else {
                communicationService.write(new CommunicationEvent(
                    eventId,
                    String.valueOf(subjectIri),
                    String.valueOf(peerIri),
                    stringOrNull(candidate.get("channel")),
                    occurredAt,
                    direction,
                    integerOrNull(candidate.get("durationSeconds")),
                    integerOrNull(candidate.get("size")),
                    layer,
                    ownerUserId,
                    confidence,
                    batchId));
            }
            candidate.put("id", eventId);
            candidate.put("subjectIri", String.valueOf(subjectIri));
            candidate.put("peerIri", String.valueOf(peerIri));
            return String.valueOf(subjectIri);
        }
        Map<String, Object> values = reviewValues(type, candidate);
        if (values.isEmpty()) {
            throw new IllegalArgumentException("review candidate has no values");
        }
        String existing = candidate.get("existingIri") == null ? null : String.valueOf(candidate.get("existingIri"));
        String iri;
        if (existing != null && !existing.isBlank() && archiveService.hasSubject(existing)) {
            archiveService.ingestExisting(existing, values, layer, user);
            iri = existing;
        } else {
            iri = archiveService.ingestNew(type, values, layer, user);
        }
        if ("Person".equals(type)) {
            storeImportedAvatar(iri, layer, user, avatarFromCandidate(candidate));
        }
        return iri;
    }

    private void backfillPendingRelations(ReviewRecord approved, String iri) {
        if (!"Person".equals(approved.type) && !"Organization".equals(approved.type)) {
            return;
        }
        Object index = approved.candidate.get("index");
        if (index == null) {
            return;
        }
        String indexKey = "Person".equals(approved.type) ? "personIndex" : "organizationIndex";
        String iriKey = "Person".equals(approved.type) ? "personIri" : "organizationIri";
        for (ReviewRecord review : reviews.values()) {
            if (!"Relation".equals(review.type) || !"pending".equals(review.status)) {
                continue;
            }
            if (!approved.batchId.equals(review.batchId)) {
                continue;
            }
            if (!sameItemId(approved.candidate, review.candidate)) {
                continue;
            }
            if (!String.valueOf(index).equals(String.valueOf(review.candidate.get(indexKey)))) {
                continue;
            }
            if (review.candidate.get(iriKey) == null || String.valueOf(review.candidate.get(iriKey)).isBlank()
                || "null".equals(String.valueOf(review.candidate.get(iriKey)))) {
                review.candidate.put(iriKey, iri);
            }
        }
    }

    private String resolveReviewedIri(
            Map<String, Object> relation, String indexKey, String type, String batchId, CurrentUser user) {
        Object index = relation.get(indexKey);
        if (index == null) {
            return null;
        }
        Object relationBatchId = firstNonBlank(relation.get("batchId"), batchId);
        List<ReviewRecord> approved = new ArrayList<>();
        for (ReviewRecord review : reviews.values()) {
            if (!type.equals(review.type) || !"approved".equals(review.status)) {
                continue;
            }
            if (relationBatchId != null && !String.valueOf(relationBatchId).equals(review.batchId)) {
                continue;
            }
            if (!sameItemId(relation, review.candidate)) {
                continue;
            }
            approved.add(review);
        }
        List<String> resolved = new ArrayList<>();
        for (ReviewRecord review : approved) {
            Object reviewIndex = review.candidate.get("index");
            boolean indexMatches = reviewIndex != null
                ? String.valueOf(index).equals(String.valueOf(reviewIndex))
                : approved.size() == 1 && "0".equals(String.valueOf(index));
            if (!indexMatches) {
                continue;
            }
            Object iri = firstNonBlank(review.candidate.get("approvedIri"), review.candidate.get("existingIri"));
            if (iri != null) {
                resolved.add(String.valueOf(iri));
                continue;
            }
            Object name = reviewValues(type, review.candidate).get(SCHEMA_NS + "name");
            if (name == null || String.valueOf(name).isBlank() || user == null) {
                continue;
            }
            List<String> matches = archiveService.findIrisByProperty(type, SCHEMA_NS + "name", name, user);
            if (matches.size() == 1) {
                resolved.add(matches.get(0));
            }
        }
        return uniqueResolvedIri(resolved);
    }

    private static Object firstNonBlank(Object first, Object second) {
        if (first != null && !String.valueOf(first).isBlank() && !"null".equals(String.valueOf(first))) {
            return first;
        }
        if (second != null && !String.valueOf(second).isBlank() && !"null".equals(String.valueOf(second))) {
            return second;
        }
        return null;
    }

    private Alignment align(String type, Map<String, Object> values, CurrentUser user) {
        List<String> keys = "Person".equals(type) ? PERSON_KEYS : ORG_KEYS;
        boolean hasIdentity = false;
        Set<String> matched = new LinkedHashSet<>();
        for (String key : keys) {
            Object value = firstValue(values.get(key));
            if (value == null || String.valueOf(value).isBlank()) {
                continue;
            }
            hasIdentity = true;
            List<String> matches = archiveService.findByAlignment(type, key, String.valueOf(value));
            if (matches.isEmpty()) {
                matches = archiveService.findIrisByProperty(type, key, value, user);
            } else {
                matches = matches.stream()
                    .filter(iri -> {
                        try {
                            archiveService.getVisible(iri, user);
                            return true;
                        } catch (RuntimeException ex) {
                            return false;
                        }
                    })
                    .toList();
            }
            if (matches.size() > 1) {
                return Alignment.review("multiple alignment candidates");
            }
            if (matches.size() == 1) {
                matched.add(matches.get(0));
            }
        }
        if (matched.size() > 1) {
            return Alignment.review("conflicting identity keys");
        }
        if (matched.size() == 1) {
            return Alignment.existing(matched.iterator().next());
        }
        if ("Organization".equals(type)) {
            Object name = firstValue(values.get(SCHEMA_NS + "name"));
            if (name != null && !String.valueOf(name).isBlank()) {
                List<String> nameMatches = visiblePropertyMatches(type, SCHEMA_NS + "name", name, user);
                if (nameMatches.size() > 1) {
                    return Alignment.review("multiple alignment candidates");
                }
                if (nameMatches.size() == 1) {
                    return Alignment.existing(nameMatches.get(0));
                }
                return Alignment.createNew();
            }
        }
        if (!hasIdentity) {
            return Alignment.review("missing identity keys");
        }
        return Alignment.createNew();
    }

    private List<String> visiblePropertyMatches(String type, String key, Object value, CurrentUser user) {
        List<String> matches = archiveService.findByAlignment(type, key, String.valueOf(value));
        if (matches.isEmpty()) {
            return archiveService.findIrisByProperty(type, key, value, user);
        }
        return matches.stream()
            .filter(iri -> {
                try {
                    archiveService.getVisible(iri, user);
                    return true;
                } catch (RuntimeException ex) {
                    return false;
                }
            })
            .toList();
    }

    private String existingPersonRelation(
            String fromIri, String toIri, String type, String layer, Long ownerUserId) {
        if (relationService == null || fromIri == null || toIri == null || type == null) {
            return null;
        }
        boolean directed = ontologyService.analysisCatalog().relationTypes().stream()
            .filter(term -> type.equals(term.code()))
            .findFirst()
            .map(term -> term.directed())
            .orElse(true);
        for (PersonRelation existing : relationService.listByPerson(fromIri)) {
            if (!type.equals(existing.type()) || !layer.equals(existing.layer())) {
                continue;
            }
            if (ownerUserId == null ? existing.ownerUserId() != null : !ownerUserId.equals(existing.ownerUserId())) {
                continue;
            }
            String existingFrom = existing.reverse() ? existing.toIri() : existing.fromIri();
            String existingTo = existing.reverse() ? existing.fromIri() : existing.toIri();
            boolean sameDirection = fromIri.equals(existingFrom) && toIri.equals(existingTo);
            boolean oppositeDirection = fromIri.equals(existingTo) && toIri.equals(existingFrom);
            if (sameDirection || (!directed && oppositeDirection)) {
                return existing.iri();
            }
        }
        return null;
    }

    private String existingCommunication(
            String subjectIri,
            String peerIri,
            String channel,
            Instant occurredAt,
            String direction,
            String layer,
            Long ownerUserId) {
        if (communicationService == null || subjectIri == null || peerIri == null || occurredAt == null) {
            return null;
        }
        for (CommunicationEvent existing : communicationService.listByPerson(subjectIri)) {
            boolean sameEndpoints = subjectIri.equals(existing.subjectIri()) && peerIri.equals(existing.peerIri());
            boolean swappedEndpoints = subjectIri.equals(existing.peerIri()) && peerIri.equals(existing.subjectIri());
            if (!sameEndpoints && !swappedEndpoints) {
                continue;
            }
            if (channel == null ? existing.channel() != null : !channel.equals(existing.channel())) {
                continue;
            }
            if (!occurredAt.equals(existing.occurredAt()) || !layer.equals(existing.layer())) {
                continue;
            }
            if (ownerUserId == null ? existing.ownerUserId() != null : !ownerUserId.equals(existing.ownerUserId())) {
                continue;
            }
            if (sameEndpoints && (direction == null ? existing.direction() != null : !direction.equals(existing.direction()))) {
                continue;
            }
            return existing.id();
        }
        return null;
    }

    private ParsedExtraction parseExpertJson(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ExtractExpertException("extract expert returned empty content");
        }
        String json = unwrapJson(raw);
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (Exception ex) {
            throw new ExtractExpertException("extract expert returned non-JSON", ex);
        }
        if (root == null || !root.isObject()) {
            throw new ExtractExpertException("extract expert JSON is missing required structure");
        }
        if (!root.has("persons") || !root.get("persons").isArray()
                || !root.has("organizations") || !root.get("organizations").isArray()
                || !root.has("relations") || !root.get("relations").isArray()
                || !root.has("unaligned") || !root.get("unaligned").isArray()) {
            throw new ExtractExpertException("extract expert JSON is missing required structure");
        }
        ParsedExtraction parsed = new ParsedExtraction();
        parsed.persons = readEntities(root.get("persons"));
        parsed.organizations = readEntities(root.get("organizations"));
        parsed.relations = readRelations(root.get("relations"));
        parsed.personRelations = readPersonRelations(root.get("personRelations"));
        parsed.communications = readCommunicationCandidates(root.get("communications"));
        parsed.unaligned = readUnaligned(root.get("unaligned"));
        parsed.proposedProperties = readProposedProperties(root.get("proposedProperties"));
        return parsed;
    }

    private List<ProposedProperty> readProposedProperties(JsonNode node) {
        List<ProposedProperty> items = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return items;
        }
        for (JsonNode item : node) {
            ProposedProperty property = new ProposedProperty();
            property.name = firstText(item, "name", "iri", "property");
            property.label = firstText(item, "label", "displayName");
            property.type = firstText(item, "type", "appliesTo");
            property.valueType = firstText(item, "valueType", "value_type");
            property.multiValued = item.path("multiValued").asBoolean(true);
            property.evidence = firstText(item, "evidence", "reason");
            items.add(property);
        }
        return items;
    }

    private List<EntityCandidate> readEntities(JsonNode array) {
        List<EntityCandidate> entities = new ArrayList<>();
        for (JsonNode node : array) {
            EntityCandidate entity = new EntityCandidate();
            JsonNode properties = node.has("properties") ? node.get("properties") : node;
            if (properties.isArray()) {
                for (JsonNode property : properties) {
                    entity.properties.add(readProperty(property));
                }
            } else if (properties.isObject()) {
                properties.fields().forEachRemaining(entry -> {
                    if ("properties".equals(entry.getKey())) {
                        return;
                    }
                    entity.properties.add(readPropertyObject(entry.getKey(), entry.getValue()));
                });
            }
            entities.add(entity);
        }
        return entities;
    }

    private PropertyValue readProperty(JsonNode node) {
        String iri = firstText(node, "iri", "property", "name", "propertyIri");
        Object value = node.has("value") ? jsonValue(node.get("value")) : null;
        double confidence = node.has("confidence") ? node.get("confidence").asDouble(0) : 0;
        String evidence = firstText(node, "evidence", "source");
        return new PropertyValue(iri, value, confidence, evidence);
    }

    private PropertyValue readPropertyObject(String iri, JsonNode node) {
        if (node != null && node.isObject() && node.has("value")) {
            return new PropertyValue(
                iri,
                jsonValue(node.get("value")),
                node.has("confidence") ? node.get("confidence").asDouble(0) : 0,
                firstText(node, "evidence", "source"));
        }
        return new PropertyValue(iri, jsonValue(node), 0, null);
    }

    private List<Relation> readRelations(JsonNode node) {
        List<Relation> relations = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return relations;
        }
        for (JsonNode item : node) {
            Relation relation = new Relation();
            relation.personIndex = item.path("personIndex").asInt(item.path("person").asInt(-1));
            relation.organizationIndex = item.path("organizationIndex").asInt(item.path("organization").asInt(-1));
            relation.property = firstText(item, "property", "iri", "name");
            relation.confidence = item.has("confidence") ? item.get("confidence").asDouble(0) : 0;
            relations.add(relation);
        }
        return relations;
    }

    private List<PersonRelationCandidate> readPersonRelations(JsonNode node) {
        List<PersonRelationCandidate> relations = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return relations;
        }
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                continue;
            }
            PersonRelationCandidate relation = new PersonRelationCandidate();
            relation.fromPersonIndex = indexOrMissing(item, "fromPersonIndex");
            relation.toPersonIndex = indexOrMissing(item, "toPersonIndex");
            relation.fromIdentity = readIdentity(item.get("fromIdentity"));
            relation.toIdentity = readIdentity(item.get("toIdentity"));
            relation.type = firstText(item, "type", "relationType");
            relation.confidence = item.has("confidence") ? item.get("confidence").asDouble(0) : 0;
            relation.evidence = firstText(item, "evidence", "source");
            relations.add(relation);
        }
        return relations;
    }

    private List<CommunicationCandidate> readCommunicationCandidates(JsonNode node) {
        List<CommunicationCandidate> items = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return items;
        }
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                continue;
            }
            CommunicationCandidate event = new CommunicationCandidate();
            event.id = firstText(item, "id", "eventId");
            event.subjectPersonIndex = indexOrMissing(item, "subjectPersonIndex");
            event.peerPersonIndex = indexOrMissing(item, "peerPersonIndex");
            event.subjectIdentity = readIdentity(item.get("subjectIdentity"));
            event.peerIdentity = readIdentity(item.get("peerIdentity"));
            event.channel = firstText(item, "channel");
            event.occurredAt = firstText(item, "occurredAt");
            event.direction = firstText(item, "direction");
            event.durationSeconds = integerOrNull(item, "durationSeconds");
            event.size = integerOrNull(item, "size");
            event.confidence = item.has("confidence") ? item.get("confidence").asDouble(0) : 0;
            event.evidence = firstText(item, "evidence", "source");
            items.add(event);
        }
        return items;
    }

    private static Integer integerOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value.isNumber()) {
            return value.intValue();
        }
        if (value.isTextual()) {
            try {
                return Integer.parseInt(value.asText().trim());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    private Map<String, Object> readIdentity(JsonNode node) {
        Map<String, Object> identity = new LinkedHashMap<>();
        if (node == null || !node.isObject()) {
            return identity;
        }
        for (String key : List.of("identifier", "email", "telephone")) {
            if (node.has(key) && !node.get(key).isNull()) {
                String value = node.get(key).asText();
                if (value != null && !value.isBlank()) {
                    identity.put(key, value);
                }
            }
        }
        return identity;
    }

    private static int indexOrMissing(JsonNode node, String field) {
        if (node != null && node.has(field) && node.get(field).canConvertToInt()) {
            return node.get(field).asInt(-1);
        }
        return -1;
    }

    private String alignReviewedPerson(
            Map<String, Object> candidate,
            String indexKey,
            String identityKey,
            String batchId,
            CurrentUser user) {
        Object index = candidate.get(indexKey);
        int personIndex = -1;
        if (index instanceof Number number) {
            personIndex = number.intValue();
        } else if (index != null) {
            try {
                personIndex = Integer.parseInt(String.valueOf(index));
            } catch (NumberFormatException ignored) {
                personIndex = -1;
            }
        }
        if (personIndex >= 0) {
            String reviewed = resolveReviewedIri(candidate, indexKey, "Person", batchId, user);
            if (reviewed != null) {
                return reviewed;
            }
            String existing = resolveExistingBatchPersonIri(candidate, indexKey, batchId);
            if (existing != null) {
                return existing;
            }
        }
        Object identity = candidate.get(identityKey);
        if (identity instanceof Map<?, ?> map) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                values.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return alignPersonIdentity(values, user);
        }
        return null;
    }

    private String resolveExistingBatchPersonIri(Map<String, Object> candidate, String indexKey, String batchId) {
        Object index = candidate.get(indexKey);
        if (index == null) {
            return null;
        }
        Object relationBatchId = firstNonBlank(candidate.get("batchId"), batchId);
        List<String> resolved = new ArrayList<>();
        for (ReviewRecord review : reviews.values()) {
            if (!"Person".equals(review.type)) {
                continue;
            }
            if (relationBatchId != null && !String.valueOf(relationBatchId).equals(review.batchId)) {
                continue;
            }
            if (!sameItemId(candidate, review.candidate)) {
                continue;
            }
            Object reviewIndex = review.candidate.get("index");
            if (reviewIndex == null || !String.valueOf(index).equals(String.valueOf(reviewIndex))) {
                continue;
            }
            Object iri = firstNonBlank(review.candidate.get("approvedIri"), review.candidate.get("existingIri"));
            if (iri != null && isExistingPerson(iri)) {
                resolved.add(String.valueOf(iri));
            }
        }
        return uniqueResolvedIri(resolved);
    }

    private static boolean sameItemId(Map<String, Object> left, Map<String, Object> right) {
        Object leftId = left == null ? null : left.get("itemId");
        Object rightId = right == null ? null : right.get("itemId");
        boolean leftBlank = leftId == null || String.valueOf(leftId).isBlank() || "null".equals(String.valueOf(leftId));
        boolean rightBlank = rightId == null || String.valueOf(rightId).isBlank() || "null".equals(String.valueOf(rightId));
        if (leftBlank && rightBlank) {
            return true;
        }
        if (leftBlank || rightBlank) {
            return false;
        }
        return String.valueOf(leftId).equals(String.valueOf(rightId));
    }

    private static String uniqueResolvedIri(List<String> resolved) {
        if (resolved == null || resolved.isEmpty()) {
            return null;
        }
        if (resolved.size() > 1) {
            throw new IllegalArgumentException("multiple reviewed persons match the same item index");
        }
        return resolved.get(0);
    }

    private void applyConfirmedPersonIris(ReviewRecord review, Map<String, Object> confirmedIris) {
        if (confirmedIris == null || confirmedIris.isEmpty()) {
            return;
        }
        if ("PersonRelation".equals(review.type)) {
            overrideConfirmedIri(review.candidate, "fromIri", confirmedIris.get("fromIri"));
            overrideConfirmedIri(review.candidate, "toIri", confirmedIris.get("toIri"));
            return;
        }
        if ("Communication".equals(review.type)) {
            overrideConfirmedIri(review.candidate, "subjectIri", confirmedIris.get("subjectIri"));
            overrideConfirmedIri(review.candidate, "peerIri", confirmedIris.get("peerIri"));
        }
    }

    private void overrideConfirmedIri(Map<String, Object> candidate, String key, Object raw) {
        if (raw == null) {
            return;
        }
        String value = String.valueOf(raw).trim();
        if (value.isBlank() || "null".equals(value)) {
            return;
        }
        if (!isExistingPerson(value)) {
            throw new IllegalArgumentException("confirmed IRI must be an existing person");
        }
        candidate.put(key, value);
    }

    private boolean isExistingPerson(Object iri) {
        if (iri == null) {
            return false;
        }
        String value = String.valueOf(iri);
        if (value.isBlank() || "null".equals(value)) {
            return false;
        }
        return archiveService.hasSubject(value) && "Person".equals(archiveService.subjectType(value));
    }

    private static Integer integerOrNull(Object raw) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty() || "null".equals(text)) {
            return null;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private List<Map<String, Object>> readUnaligned(JsonNode node) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return items;
        }
        for (JsonNode item : node) {
            Map<String, Object> fragment = new LinkedHashMap<>();
            fragment.put("text", item.isTextual() ? item.asText() : item.toString());
            items.add(fragment);
        }
        return items;
    }

    private List<Map<String, Object>> publishedPropertyList() {
        List<Map<String, Object>> properties = new ArrayList<>();
        for (String type : List.of("Person", "Organization")) {
            for (UiProperty property : ontologyService.uiSchema(type).properties()) {
                if (property.deprecated()) {
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("type", type);
                item.put("iri", property.iri());
                item.put("name", property.name());
                item.put("valueType", property.valueType());
                item.put("multiValued", property.multiValued());
                if ("record".equals(property.valueType()) && property.recordFields() != null) {
                    List<Map<String, Object>> fields = new ArrayList<>();
                    for (var field : property.recordFields()) {
                        Map<String, Object> fieldItem = new LinkedHashMap<>();
                        fieldItem.put("name", field.name());
                        fieldItem.put("label", field.label());
                        fieldItem.put("valueType", field.valueType());
                        fieldItem.put("required", field.required());
                        fields.add(fieldItem);
                    }
                    item.put("recordFields", fields);
                }
                properties.add(item);
            }
        }
        return properties;
    }

    private List<Map<String, Object>> publishedRelationTypes() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (AnalysisCatalog.Term term : ontologyService.analysisCatalog().relationTypes()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", term.code());
            item.put("label", term.label());
            item.put("directed", term.directed());
            items.add(item);
        }
        return items;
    }

    private List<Map<String, Object>> publishedCommunicationChannels() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (AnalysisCatalog.Term term : ontologyService.analysisCatalog().communicationChannels()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", term.code());
            item.put("label", term.label());
            items.add(item);
        }
        return items;
    }

    private void enqueueReview(
            String batchId, String type, String layer, CurrentUser user, Map<String, Object> candidate, String reason) {
        ReviewRecord review = new ReviewRecord();
        review.id = UUID.randomUUID().toString();
        review.batchId = batchId;
        review.taskId = batchId;
        review.type = type;
        review.layer = layer;
        review.ownerUserId = user.userId();
        review.status = "pending";
        review.reason = reason;
        if (candidate != null && currentItemId.get() != null && candidate.get("itemId") == null) {
            candidate.put("itemId", currentItemId.get());
        }
        review.candidate = candidate;
        review.createdAt = Instant.now();
        reviews.put(review.id, review);
        persist();
    }

    private void recordFailedTask(String batchId, String kind, String layer, CurrentUser user, String error) {
        TaskRecord task = new TaskRecord();
        task.id = UUID.randomUUID().toString();
        task.batchId = batchId;
        task.kind = kind;
        task.layer = layer;
        task.ownerUserId = user.userId();
        task.status = "failed";
        task.error = error;
        tasks.put(task.id, task);
        persist();
    }

    private void markRunning(String batchId) {
        BatchRecord batch = batches.get(batchId);
        if (batch != null) {
            batch.status = "running";
            persist();
        }
    }

    private void finishBatch(String batchId, int success, int failed, int pending) {
        synchronized (this) {
            BatchRecord batch = batches.get(batchId);
            if (batch == null) {
                return;
            }
            batch.success = success;
            batch.failed = failed;
            batch.pendingReview = pending;
            if (failed > 0 && success == 0 && pending == 0) {
                batch.status = "failed";
            } else if (pending > 0 && success == 0 && failed == 0) {
                batch.status = "pending_review";
            } else if (failed > 0) {
                batch.status = "completed_with_errors";
            } else {
                batch.status = "completed";
            }
            persist();
        }
    }

    private void persistUpload(String batchId, String filename, byte[] content) {
        if (uploadDir == null) {
            return;
        }
        try {
            Files.createDirectories(uploadDir);
            Path target = uploadDir.resolve(batchId + "-" + filename.replace('/', '_'));
            byte[] bytes = content == null ? new byte[0] : content;
            Files.write(target, bytes);
            if (taskRepository != null) {
                BatchRecord batch = batches.get(batchId);
                long owner = batch == null ? 0L : batch.ownerUserId;
                String sha256 = sha256(bytes);
                taskRepository.saveSourceDocument(
                    batchId + "-" + filename.replace('/', '_'),
                    batchId,
                    owner,
                    target.toString(),
                    sha256,
                    null);
            }
        } catch (IOException ex) {
            throw new ExtractExpertException("failed to persist upload: " + ex.getMessage(), ex);
        }
    }

    private static String sha256(byte[] content) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(content);
            StringBuilder hex = new StringBuilder();
            for (byte item : hashed) {
                hex.append(String.format("%02x", item));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private void requireImportPermission(String layer, CurrentUser user) {
        if (user == null) {
            throw new ExtractForbiddenException("permission denied");
        }
        String normalized = layer == null ? "" : layer.trim().toLowerCase(Locale.ROOT);
        if (!"public".equals(normalized) && !"private".equals(normalized)) {
            throw new IllegalArgumentException("layer must be public or private");
        }
        if ("public".equals(normalized)) {
            if (!hasPermission(user, "archive:write")) {
                throw new ExtractForbiddenException("public import requires archive:write");
            }
            return;
        }
        if (!hasPermission(user, "archive:import") && !hasPermission(user, "archive:write")) {
            throw new ExtractForbiddenException("permission denied");
        }
    }

    private void requireReviewPermission(CurrentUser user) {
        if (!hasPermission(user, "extract:review")) {
            throw new ExtractForbiddenException("permission denied");
        }
    }

    private boolean canSeeReview(ReviewRecord review, CurrentUser user) {
        if (user == null) {
            return false;
        }
        if (user.isAdmin()) {
            return true;
        }
        if (!"private".equalsIgnoreCase(review.layer)) {
            return true;
        }
        return review.ownerUserId == user.userId();
    }

    private void requireVisibleReview(ReviewRecord review, CurrentUser user) {
        if (!canSeeReview(review, user)) {
            throw new ExtractForbiddenException("permission denied");
        }
    }

    private boolean hasPermission(CurrentUser user, String permission) {
        if (user.isAdmin()) {
            return true;
        }
        if (user.permissions().contains("*") || user.permissions().contains(permission)) {
            return true;
        }
        return platformClient != null && platformClient.hasPermission(user, permission);
    }

    private ReviewRecord requireReview(String reviewId) {
        ReviewRecord review = reviews.get(reviewId);
        if (review == null) {
            throw new ExtractNotFoundException("review not found");
        }
        return review;
    }

    private CurrentUser ownerUser(ReviewRecord review) {
        return new CurrentUser(
            review.ownerUserId, "review", "review", 0, List.of(), Set.of("archive:import", "archive:write"));
    }

    private static boolean isTerminal(String status) {
        return "completed".equals(status)
            || "failed".equals(status)
            || "pending_review".equals(status)
            || "completed_with_errors".equals(status);
    }

    private static Map<String, UiProperty> indexProperties(UiSchema schema) {
        Map<String, UiProperty> byIri = new LinkedHashMap<>();
        for (UiProperty property : schema.properties()) {
            byIri.put(property.iri(), property);
        }
        return byIri;
    }

    private static boolean typeValid(UiProperty property, Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (!typeValid(property, item)) {
                    return false;
                }
            }
            return !list.isEmpty();
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return false;
        }
        return switch (property.valueType()) {
            case "number" -> isNumber(text);
            case "boolean" -> "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
            case "date" -> text.matches("\\d{4}-\\d{2}-\\d{2}.*");
            case "url" -> text.startsWith("http://") || text.startsWith("https://");
            case "object" -> text.startsWith("https://archive.local/id/");
            case "record" -> recordValid(property, value);
            default -> true;
        };
    }

    private static boolean recordValid(UiProperty property, Object value) {
        if (!(value instanceof Map<?, ?> raw)) {
            return false;
        }
        Map<String, Object> record = stringifyKeys(raw);
        List<RecordField> fields = property.recordFields() == null ? List.of() : property.recordFields();
        Map<String, RecordField> byName = new LinkedHashMap<>();
        for (RecordField field : fields) {
            byName.put(field.name(), field);
        }
        for (Map.Entry<String, Object> entry : record.entrySet()) {
            RecordField field = byName.get(entry.getKey());
            if (field == null) {
                return false;
            }
            if (!blankField(entry.getValue()) && !recordFieldTypeValid(field.valueType(), entry.getValue())) {
                return false;
            }
        }
        for (RecordField field : fields) {
            if (field.required() && blankField(record.get(field.name()))) {
                return false;
            }
        }
        return true;
    }

    private static boolean recordFieldTypeValid(String type, Object value) {
        if (!(value instanceof String) && !(value instanceof Number) && !(value instanceof Boolean)) {
            return false;
        }
        String text = String.valueOf(value).trim();
        return switch (type == null ? "string" : type) {
            case "number" -> isNumber(text);
            case "boolean" -> "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
            case "date" -> text.matches("\\d{4}-\\d{2}-\\d{2}");
            case "datetime" -> text.matches("\\d{4}-\\d{2}-\\d{2}.*");
            default -> true;
        };
    }

    private static boolean blankField(Object value) {
        return value == null || String.valueOf(value).isBlank();
    }

    private static Object coerceRecordValue(UiProperty property, Object value) {
        if (value instanceof List<?> list) {
            List<Object> coerced = new ArrayList<>();
            for (Object item : list) {
                Object next = coerceRecordValue(property, item);
                if (next != null) {
                    coerced.add(next);
                }
            }
            return coerced;
        }
        if (value instanceof Map<?, ?> map) {
            return stringifyKeys(map);
        }
        if (value instanceof String text && !text.isBlank()) {
            String field = primaryRecordField(property);
            if (field == null) {
                return text.trim();
            }
            Map<String, Object> record = new LinkedHashMap<>();
            record.put(field, text.trim());
            return record;
        }
        return value;
    }

    private static String primaryRecordField(UiProperty property) {
        if (property.recordFields() == null || property.recordFields().isEmpty()) {
            return null;
        }
        for (RecordField field : property.recordFields()) {
            if (field.required()) {
                return field.name();
            }
        }
        return property.recordFields().get(0).name();
    }

    private boolean writePublishedRecord(
            String subjectIri,
            String recordIri,
            Object raw,
            double confidence,
            String layer,
            CurrentUser user) {
        String type = archiveService.subjectType(subjectIri);
        UiProperty definition = indexProperties(ontologyService.uiSchema(type)).get(recordIri);
        if (definition == null || !"record".equals(definition.valueType())) {
            return false;
        }
        Object coerced = coerceRecordValue(definition, raw);
        if (!typeValid(definition, coerced)) {
            return false;
        }
        archiveService.ingestExisting(subjectIri, Map.of(recordIri, coerced), layer, user);
        return true;
    }

    private void ensureWorkExperience(String personIri, String orgIri, String layer, CurrentUser user) {
        ArchiveView person = archiveService.getVisible(personIri, user);
        ArchiveView org = archiveService.getVisible(orgIri, user);
        Map<String, Object> personValues = "public".equals(layer) ? person.publicValues() : person.privateValues();
        Map<String, Object> orgValues = "public".equals(layer) ? org.publicValues() : org.privateValues();
        Object orgName = firstValue(orgValues.get(SCHEMA_NS + "name"));
        if (orgName == null || String.valueOf(orgName).isBlank()) {
            orgName = firstValue(org.publicValues().get(SCHEMA_NS + "name"));
        }
        if (orgName == null || String.valueOf(orgName).isBlank()) {
            orgName = firstValue(org.privateValues().get(SCHEMA_NS + "name"));
        }
        if (orgName == null || String.valueOf(orgName).isBlank()) {
            return;
        }
        String workIri = ARCHIVE_NS + "workExperience";
        if (hasWorkOrganization(personValues.get(workIri), String.valueOf(orgName))
                || hasWorkOrganization(person.publicValues().get(workIri), String.valueOf(orgName))
                || hasWorkOrganization(person.privateValues().get(workIri), String.valueOf(orgName))) {
            return;
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("organization", String.valueOf(orgName));
        Object title = firstValue(personValues.get(SCHEMA_NS + "jobTitle"));
        if (title == null) {
            title = firstValue(person.privateValues().get(SCHEMA_NS + "jobTitle"));
        }
        if (title != null && !String.valueOf(title).isBlank()) {
            record.put("title", String.valueOf(title));
        }
        archiveService.ingestExisting(personIri, Map.of(workIri, record), layer, user);
    }

    private static boolean hasWorkOrganization(Object value, String organization) {
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (hasWorkOrganization(item, organization)) {
                    return true;
                }
            }
            return false;
        }
        if (value instanceof Map<?, ?> record) {
            Object existing = record.get("organization");
            return existing != null && organization.equals(String.valueOf(existing));
        }
        return false;
    }

    private static boolean isNumber(String text) {
        try {
            Double.parseDouble(text);
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static void putValue(Map<String, Object> target, String iri, Object value, boolean multiValued) {
        Object existing = target.get(iri);
        List<Object> values = new ArrayList<>();
        if (existing instanceof List<?> list) {
            values.addAll(list);
        } else if (existing != null) {
            values.add(existing);
        }
        if (value instanceof List<?> list) {
            values.addAll(list);
        } else {
            values.add(value);
        }
        target.put(iri, values);
    }

    private static boolean hasName(Map<String, Object> values) {
        Object name = firstValue(values.get(SCHEMA_NS + "name"));
        return name != null && !String.valueOf(name).isBlank();
    }

    private static Object firstValue(Object value) {
        if (value instanceof List<?> list) {
            return list.isEmpty() ? null : list.get(0);
        }
        return value;
    }

    static String normalizeIri(String raw) {
        if (raw == null) {
            return "";
        }
        String iri = raw.trim();
        if (iri.startsWith("schema:")) {
            iri = SCHEMA_NS + iri.substring("schema:".length());
        }
        if (iri.startsWith("archive:")) {
            return ARCHIVE_NS + iri.substring("archive:".length());
        }
        if (iri.startsWith("http://schema.org/")) {
            iri = SCHEMA_NS + iri.substring("http://schema.org/".length());
        }
        if (!iri.contains("://") && !iri.contains("/") && !iri.contains("#") && !iri.contains(":")) {
            if (ARCHIVE_PROPERTY_LOCAL_NAMES.contains(iri)) {
                return ARCHIVE_NS + iri;
            }
            return SCHEMA_NS + iri;
        }
        if (iri.startsWith(SCHEMA_NS)) {
            String local = iri.substring(SCHEMA_NS.length());
            if (ARCHIVE_PROPERTY_LOCAL_NAMES.contains(local)) {
                return ARCHIVE_NS + local;
            }
        }
        return iri;
    }

    private static String unwrapJson(String raw) {
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstNl = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                text = text.substring(firstNl + 1, lastFence).trim();
            }
        }
        if (!text.startsWith("{") || !text.endsWith("}")) {
            throw new ExtractExpertException("extract expert returned non-JSON");
        }
        return text;
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            if (node != null && node.has(field) && !node.get(field).isNull()) {
                String value = node.get(field).asText();
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
        }
        return "";
    }

    private Object jsonValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.numberValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isArray()) {
            List<Object> values = new ArrayList<>();
            for (JsonNode item : node) {
                values.add(jsonValue(item));
            }
            return values;
        }
        if (node.isObject()) {
            Map<String, Object> values = new LinkedHashMap<>();
            node.fields().forEachRemaining(entry -> values.put(entry.getKey(), jsonValue(entry.getValue())));
            return values;
        }
        return node.asText();
    }

    private static boolean blankRecordValue(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String text) {
            return text.isBlank();
        }
        if (value instanceof List<?> list) {
            return list.isEmpty() || list.stream().allMatch(ExtractService::blankRecordValue);
        }
        if (value instanceof Map<?, ?> map) {
            return map.isEmpty() || map.values().stream().allMatch(ExtractService::blankRecordValue);
        }
        return false;
    }

    private boolean materialImageHint(Object value) {
        ItemAvatarContext context = currentAvatars.get();
        return context != null && MaterialAvatarExtractor.findByHint(context.images, value) != null;
    }

    private MaterialAvatarExtractor.MaterialImage chooseImportedAvatar(EntityCandidate entity) {
        for (PropertyValue property : entity.properties) {
            String iri = normalizeIri(property.iri);
            String synonym = ontologyService.resolvePublishedSynonym(property.iri, property.iri);
            if (!MaterialAvatarExtractor.isAvatarProperty(iri)
                    && (synonym == null || !MaterialAvatarExtractor.isAvatarProperty(synonym))) {
                continue;
            }
            MaterialAvatarExtractor.MaterialImage embedded = MaterialAvatarExtractor.fromValue(iri, property.value);
            if (embedded != null) {
                return embedded;
            }
            ItemAvatarContext context = currentAvatars.get();
            if (context != null) {
                MaterialAvatarExtractor.MaterialImage matched =
                    MaterialAvatarExtractor.findByHint(context.images, property.value);
                if (matched != null) {
                    return matched;
                }
            }
        }
        ItemAvatarContext context = currentAvatars.get();
        if (context == null || context.personCount != 1) {
            return null;
        }
        return MaterialAvatarExtractor.largest(context.images);
    }

    private static void attachAvatarCandidate(
            Map<String, Object> candidate, MaterialAvatarExtractor.MaterialImage image) {
        if (candidate == null || image == null) {
            return;
        }
        candidate.put("avatarBase64", Base64.getEncoder().encodeToString(image.bytes()));
        candidate.put("avatarContentType", image.contentType());
        candidate.put("avatarFilename", image.filename());
    }

    private static MaterialAvatarExtractor.MaterialImage avatarFromCandidate(Map<String, Object> candidate) {
        if (candidate == null || candidate.get("avatarBase64") == null) {
            return null;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(String.valueOf(candidate.get("avatarBase64")));
            String contentType = candidate.get("avatarContentType") == null
                ? null : String.valueOf(candidate.get("avatarContentType"));
            String filename = candidate.get("avatarFilename") == null
                ? "avatar" : String.valueOf(candidate.get("avatarFilename"));
            return MaterialAvatarExtractor.fromValue(filename, "data:" + (contentType == null ? "image/png" : contentType)
                + ";base64," + Base64.getEncoder().encodeToString(bytes));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private void storeImportedAvatar(
            String iri,
            String layer,
            CurrentUser user,
            MaterialAvatarExtractor.MaterialImage image) {
        if (avatarService == null || iri == null || image == null) {
            return;
        }
        AvatarUpload uploaded = avatarService.upload(
            iri, layer, image.bytes(), image.contentType(), image.filename(), user);
        if (uploaded == null || uploaded.url() == null || uploaded.url().isBlank()) {
            throw new ExtractExpertException("failed to store imported avatar");
        }
    }

    private Map<String, Object> candidateMap(
            String type,
            EntityCandidate entity,
            Map<String, Object> accepted,
            List<Map<String, Object>> held,
            Alignment alignment,
            List<ProposedProperty> proposals) {
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("type", type);
        candidate.put("values", accepted);
        candidate.put("held", held);
        candidate.put("existingIri", alignment.existingIri);
        List<Map<String, Object>> properties = new ArrayList<>();
        for (PropertyValue property : entity.properties) {
            // 批准时已拿不到专家的建议清单，按建议标签匹配到的 record 属性须在此换成正式 IRI。
            String recordIri = publishedRecordIri(type, property.iri, proposals);
            properties.add(property.asMap(recordIri == null ? normalizeIri(property.iri) : recordIri));
        }
        candidate.put("properties", properties);
        return candidate;
    }

    private Map<String, Object> reviewValues(String type, Map<String, Object> candidate) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (candidate.get("values") instanceof Map<?, ?> accepted) {
            values.putAll(stringifyKeys(accepted));
        }
        UiSchema schema = ontologyService.uiSchema(type);
        Map<String, UiProperty> published = indexProperties(schema);
        Object rawProperties = candidate.get("properties");
        if (rawProperties instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> property)) {
                    continue;
                }
                String iri = normalizeIri(String.valueOf(property.get("iri")));
                UiProperty definition = published.get(iri);
                if (definition == null || definition.deprecated()) {
                    continue;
                }
                Object value = property.get("value");
                if ("record".equals(definition.valueType())) {
                    if (blankRecordValue(value)) {
                        continue;
                    }
                    value = coerceRecordValue(definition, value);
                }
                if (!typeValid(definition, value)) {
                    continue;
                }
                if (values.containsKey(iri)) {
                    continue;
                }
                putValue(values, iri, value, true);
            }
        }
        return values;
    }

    private static Map<String, Object> stringifyKeys(Map<?, ?> map) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            values.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return values;
    }

    private synchronized void persist() {
        persistMeta();
    }

    private synchronized void persistMeta() {
        StoreSnapshot snapshot = new StoreSnapshot();
        snapshot.batches = new ArrayList<>(batches.values());
        snapshot.tasks = new ArrayList<>(tasks.values());
        snapshot.reviews = new ArrayList<>(reviews.values());
        snapshot.items = new ArrayList<>();
        for (List<ItemRecord> batchItems : items.values()) {
            snapshot.items.addAll(batchItems);
        }
        if (taskRepository != null) {
            try {
                taskRepository.saveSnapshot("extract-snapshot", "active", mapper.writeValueAsString(snapshot));
            } catch (Exception ex) {
                throw new IllegalStateException("failed to persist extract store: " + ex.getMessage(), ex);
            }
            return;
        }
        if (storeFile == null) {
            return;
        }
        try {
            Files.createDirectories(storeFile.getParent());
            Path temp = storeFile.resolveSibling(storeFile.getFileName() + ".tmp");
            mapper.writeValue(temp.toFile(), snapshot);
            atomicReplace(temp, storeFile);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist extract store: " + ex.getMessage(), ex);
        }
    }

    private synchronized void persistItem(ItemRecord item) {
        if (taskRepository != null) {
            persistMeta();
            return;
        }
        if (storeFile == null || item == null) {
            return;
        }
        try {
            Path dir = itemDir();
            Files.createDirectories(dir);
            Path target = dir.resolve(item.id + ".json");
            Path temp = dir.resolve(item.id + ".json.tmp");
            mapper.writeValue(temp.toFile(), item);
            atomicReplace(temp, target);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist extract item: " + ex.getMessage(), ex);
        }
    }

    private Path itemDir() {
        return storeFile.getParent().resolve("extract-items");
    }

    private byte[] loadItemContent(ItemRecord item) {
        if (item.content != null) {
            return item.content;
        }
        if (uploadDir == null || item.filename == null) {
            return new byte[0];
        }
        Path target = uploadDir.resolve(item.batchId + "-" + item.filename.replace('/', '_'));
        try {
            return Files.exists(target) ? Files.readAllBytes(target) : new byte[0];
        } catch (IOException ex) {
            throw new ExtractExpertException("failed to read upload: " + ex.getMessage(), ex);
        }
    }

    private int openCount(String batchId) {
        int open = 0;
        for (ItemRecord item : items.getOrDefault(batchId, List.of())) {
            if (!itemTerminal(item.status)) {
                open++;
            }
        }
        return open;
    }

    private static boolean itemTerminal(String status) {
        return "success".equals(status) || "failed".equals(status) || "pending_review".equals(status);
    }

    private void requeueOpenItems() {
        for (List<ItemRecord> batchItems : items.values()) {
            for (ItemRecord item : batchItems) {
                if (itemTerminal(item.status)) {
                    continue;
                }
                item.status = "queued";
                CurrentUser owner = new CurrentUser(
                    item.ownerUserId, "resume", "resume", 0, List.of(),
                    Set.of("archive:import", "archive:write", "archive:read"));
                enqueue(item, owner);
            }
        }
        for (BatchRecord batch : batches.values()) {
            if (SQL_KIND.equals(batch.kind)) {
                items.put(batch.id, new java.util.concurrent.CopyOnWriteArrayList<>(
                    items.getOrDefault(batch.id, List.of())));
                if (!isTerminal(batch.status)) {
                    failSqlBatch(batch.id, "服务重启导致 SQL 导入中断，可重试继续");
                }
                continue;
            }
            if (!isTerminal(batch.status)) {
                batch.remaining = openCount(batch.id);
                if (batch.remaining == 0) {
                    finishBatch(batch.id, batch.success, batch.failed, batch.pendingReview);
                } else {
                    batch.status = "queued";
                    persistMeta();
                }
            }
        }
    }

    public synchronized void reloadFromStore() {
        batches.clear();
        tasks.clear();
        reviews.clear();
        items.clear();
        load();
    }

    private void load() {
        if (taskRepository != null) {
            String json = taskRepository.loadSnapshot("extract-snapshot");
            if (json == null || json.isBlank()) {
                return;
            }
            try {
                applySnapshot(mapper.readValue(json, StoreSnapshot.class));
            } catch (IOException ex) {
                throw new IllegalStateException("failed to load extract store: " + ex.getMessage(), ex);
            }
            return;
        }
        if (storeFile == null || !Files.exists(storeFile)) {
            return;
        }
        try {
            StoreSnapshot snapshot = mapper.readValue(storeFile.toFile(), StoreSnapshot.class);
            applySnapshot(snapshot);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to load extract store: " + ex.getMessage(), ex);
        }
    }

    private void applySnapshot(StoreSnapshot snapshot) throws IOException {
        try {
            batches.clear();
            tasks.clear();
            reviews.clear();
            items.clear();
            if (snapshot.batches != null) {
                for (BatchRecord batch : snapshot.batches) {
                    batches.put(batch.id, batch);
                }
            }
            if (snapshot.tasks != null) {
                for (TaskRecord task : snapshot.tasks) {
                    tasks.put(task.id, task);
                }
            }
            if (snapshot.reviews != null) {
                for (ReviewRecord review : snapshot.reviews) {
                    reviews.put(review.id, review);
                }
            }
            if (snapshot.items != null) {
                for (ItemRecord item : snapshot.items) {
                    items.computeIfAbsent(item.batchId, key -> new ArrayList<>()).add(item);
                }
            }
            loadItemFiles();
            requeueOpenItems();
        } catch (IOException ex) {
            throw new IllegalStateException("failed to load extract store: " + ex.getMessage(), ex);
        }
    }

    private void loadItemFiles() throws IOException {
        if (storeFile == null) {
            return;
        }
        Path dir = itemDir();
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var stream = Files.list(dir)) {
            for (Path file : stream.filter(path -> path.getFileName().toString().endsWith(".json")).toList()) {
                ItemRecord item = mapper.readValue(file.toFile(), ItemRecord.class);
                List<ItemRecord> batchItems = items.computeIfAbsent(item.batchId, key -> new ArrayList<>());
                boolean exists = batchItems.stream().anyMatch(existing -> item.id.equals(existing.id));
                if (!exists) {
                    batchItems.add(item);
                }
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

    public static ExtractService fromQianxun(
            OntologyService ontology,
            ArchiveService archives,
            QianxunClient client,
            PlatformClient platformClient,
            Path dataDir,
            boolean persistent) {
        return fromQianxun(ontology, archives, client, platformClient, dataDir, persistent, 4, 120, 1);
    }

    public static ExtractService fromQianxun(
            OntologyService ontology,
            ArchiveService archives,
            QianxunClient client,
            PlatformClient platformClient,
            Path dataDir,
            boolean persistent,
            int concurrency,
            int ratePerMinute,
            int maxRetries) {
        return fromQianxun(ontology, archives, client, platformClient, dataDir, persistent,
            concurrency, ratePerMinute, maxRetries, 100_000);
    }

    public static ExtractService fromQianxun(
            OntologyService ontology,
            ArchiveService archives,
            QianxunClient client,
            PlatformClient platformClient,
            Path dataDir,
            boolean persistent,
            int concurrency,
            int ratePerMinute,
            int maxRetries,
            int queueCapacity) {
        return fromQianxun(
            ontology, archives, client, platformClient, dataDir, persistent,
            concurrency, ratePerMinute, maxRetries, queueCapacity, new com.archive.qianxun.LlmProperties());
    }

    public static ExtractService fromQianxun(
            OntologyService ontology,
            ArchiveService archives,
            QianxunClient client,
            PlatformClient platformClient,
            Path dataDir,
            boolean persistent,
            int concurrency,
            int ratePerMinute,
            int maxRetries,
            int queueCapacity,
            com.archive.qianxun.LlmProperties llmProperties) {
        QianxunExtractExpert qianxunExpert = new QianxunExtractExpert(client);
        FallbackExtractExpert extractExpert = new FallbackExtractExpert(client, llmProperties);
        double threshold = client.properties().getAutoIngestThreshold();
        if (persistent) {
            ExtractService service = new ExtractService(
                ontology, archives, extractExpert, qianxunExpert, platformClient, threshold,
                dataDir.resolve("extract.json"), dataDir.resolve("uploads"),
                concurrency, ratePerMinute, maxRetries, queueCapacity);
            service.load();
            return service;
        }
        return new ExtractService(
            ontology, archives, extractExpert, qianxunExpert, platformClient, threshold, null, null,
            concurrency, ratePerMinute, maxRetries, queueCapacity);
    }

    private record ItemAvatarContext(List<MaterialAvatarExtractor.MaterialImage> images, int personCount) {
    }

    private static final class ParsedExtraction {
        private List<EntityCandidate> persons = new ArrayList<>();
        private List<EntityCandidate> organizations = new ArrayList<>();
        private List<Relation> relations = new ArrayList<>();
        private List<PersonRelationCandidate> personRelations = new ArrayList<>();
        private List<CommunicationCandidate> communications = new ArrayList<>();
        private List<Map<String, Object>> unaligned = new ArrayList<>();
        private List<ProposedProperty> proposedProperties = new ArrayList<>();
    }

    private static final class ProposedProperty {
        private String name;
        private String label;
        private String type;
        private String valueType;
        private boolean multiValued = true;
        private String evidence;
    }

    private static final class EntityCandidate {
        private final List<PropertyValue> properties = new ArrayList<>();
    }

    private static final class PropertyValue {
        private final String iri;
        private final Object value;
        private final double confidence;
        private final String evidence;

        private PropertyValue(String iri, Object value, double confidence, String evidence) {
            this.iri = iri;
            this.value = value;
            this.confidence = confidence;
            this.evidence = evidence;
        }

        private Map<String, Object> asMap(String normalizedIri) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("iri", normalizedIri);
            map.put("value", value);
            map.put("confidence", confidence);
            map.put("evidence", evidence);
            return map;
        }
    }

    private static final class Relation {
        private int personIndex;
        private int organizationIndex;
        private String property;
        private double confidence;
    }

    private static final class PersonRelationCandidate {
        private int fromPersonIndex = -1;
        private int toPersonIndex = -1;
        private Map<String, Object> fromIdentity = new LinkedHashMap<>();
        private Map<String, Object> toIdentity = new LinkedHashMap<>();
        private String type;
        private double confidence;
        private String evidence;
    }

    private static final class CommunicationCandidate {
        private String id;
        private int subjectPersonIndex = -1;
        private int peerPersonIndex = -1;
        private Map<String, Object> subjectIdentity = new LinkedHashMap<>();
        private Map<String, Object> peerIdentity = new LinkedHashMap<>();
        private String channel;
        private String occurredAt;
        private String direction;
        private Integer durationSeconds;
        private Integer size;
        private double confidence;
        private String evidence;
    }

    private static final class Alignment {
        private final boolean auto;
        private final String existingIri;
        private final String reason;

        private Alignment(boolean auto, String existingIri, String reason) {
            this.auto = auto;
            this.existingIri = existingIri;
            this.reason = reason;
        }

        private static Alignment existing(String iri) {
            return new Alignment(true, iri, null);
        }

        private static Alignment createNew() {
            return new Alignment(true, null, null);
        }

        private static Alignment review(String reason) {
            return new Alignment(false, null, reason);
        }
    }

    private static final class ItemWriteLog {
        private final Set<String> createdIris = new LinkedHashSet<>();
        private final Set<String> createdRelationIris = new LinkedHashSet<>();
        private final Set<String> createdCommunicationIds = new LinkedHashSet<>();
        private final Map<String, Object> previousStates = new LinkedHashMap<>();

        private void rememberExisting(String iri, Object snapshot) {
            if (iri == null || snapshot == null || createdIris.contains(iri) || previousStates.containsKey(iri)) {
                return;
            }
            previousStates.put(iri, snapshot);
        }
    }

    private static final class Counts {
        private int success;
        private int failed;
        private int pending;

        private void add(Counts other) {
            success += other.success;
            failed += other.failed;
            pending += other.pending;
        }
    }

    public static final class BatchRecord {
        public String id;
        public String layer;
        public long ownerUserId;
        public int total;
        public int success;
        public int failed;
        public int pendingReview;
        public int remaining;
        public String status;
        public String kind;
        public String filename;
        public Instant createdAt;
        public int sqlCursor;
        public String ownerName;

        public BatchRecord() {
        }

        public BatchRecord(String id, String layer, long ownerUserId, int total, String status) {
            this.id = id;
            this.layer = layer;
            this.ownerUserId = ownerUserId;
            this.total = total;
            this.status = status;
        }
    }

    public static final class ItemRecord {
        public String id;
        public String batchId;
        public int index;
        public String kind;
        public String layer;
        public long ownerUserId;
        public String status;
        public String error;
        public int attempts;
        public Map<String, Object> record;
        public String filename;
        @JsonIgnore
        public byte[] content;

        public ItemRecord() {
        }

        static ItemRecord structured(
                String batchId, int index, Map<String, Object> record, String layer, long ownerUserId) {
            ItemRecord item = new ItemRecord();
            item.id = UUID.randomUUID().toString();
            item.batchId = batchId;
            item.index = index;
            item.kind = "structured";
            item.layer = layer;
            item.ownerUserId = ownerUserId;
            item.status = "queued";
            item.record = record;
            return item;
        }

        static ItemRecord unstructured(
                String batchId, String filename, byte[] content, String layer, long ownerUserId) {
            ItemRecord item = new ItemRecord();
            item.id = UUID.randomUUID().toString();
            item.batchId = batchId;
            item.index = 0;
            item.kind = "unstructured";
            item.layer = layer;
            item.ownerUserId = ownerUserId;
            item.status = "queued";
            item.filename = filename;
            item.content = content;
            return item;
        }
    }

    public static final class TaskRecord {
        public String id;
        public String batchId;
        public String kind;
        public String layer;
        public long ownerUserId;
        public String status;
        public String error;
    }

    public static final class ReviewRecord {
        public String id;
        public String batchId;
        public String taskId;
        public String type;
        public String layer;
        public long ownerUserId;
        public String status;
        public String reason;
        public String rejectReason;
        public Map<String, Object> candidate;
        public Instant createdAt;
        public Instant decidedAt;

        public ExtractReview toView() {
            return new ExtractReview(
                id, batchId, taskId, type, layer, ownerUserId, status, reason, rejectReason, candidate, createdAt, decidedAt);
        }
    }

    private static final class StoreSnapshot {
        public List<BatchRecord> batches;
        public List<TaskRecord> tasks;
        public List<ReviewRecord> reviews;
        public List<ItemRecord> items;
    }
}

package com.archive.export;

import com.archive.archive.ArchiveListItem;
import com.archive.archive.ArchiveService;
import com.archive.archive.ArchiveView;
import com.archive.ontology.OntologyService;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;
import com.archive.platform.CurrentUser;
import com.archive.search.FacetFilters;
import com.archive.search.SearchPage;
import com.archive.search.SearchService;
import com.archive.store.HybridStore;
import com.archive.store.PostgresTaskRepository;
import com.archive.tag.TagService;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class ExportService {
    private final SearchService searchService;
    private final ArchiveService archiveService;
    private final TagService tagService;
    private final OntologyService ontologyService;
    private final Path storeDir;
    private PostgresTaskRepository taskRepository;
    private final ObjectMapper mapper;
    private final Map<String, JobRecord> jobs = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "archive-export");
        thread.setDaemon(true);
        return thread;
    });

    public ExportService(
            SearchService searchService,
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            Path storeDir) {
        this.searchService = searchService;
        this.archiveService = archiveService;
        this.tagService = tagService;
        this.ontologyService = ontologyService;
        this.storeDir = storeDir;
        this.mapper = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .enable(SerializationFeature.INDENT_OUTPUT);
        load();
    }

    public static ExportService inMemory(
            SearchService searchService,
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService) {
        return new ExportService(searchService, archiveService, tagService, ontologyService, null);
    }

    public static ExportService persistent(
            SearchService searchService,
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            Path dataDir) {
        if (dataDir == null) {
            throw new IllegalArgumentException("data directory is required");
        }
        return new ExportService(
            searchService, archiveService, tagService, ontologyService, dataDir.resolve("exports"));
    }

    public static ExportService open(
            SearchService searchService,
            ArchiveService archiveService,
            TagService tagService,
            OntologyService ontologyService,
            HybridStore store,
            Path dataDir) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        Path exportDir = dataDir == null ? null : dataDir.resolve("exports");
        ExportService service = new ExportService(
            searchService, archiveService, tagService, ontologyService, exportDir);
        service.taskRepository = new PostgresTaskRepository(store.jdbc());
        service.load();
        return service;
    }

    public ExportJobView submit(Map<String, Object> request, CurrentUser user) {
        if (user == null) {
            throw new IllegalArgumentException("user is required");
        }
        String type = request == null ? null : stringValue(request.get("type"));
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("type is required");
        }
        JobRecord job = new JobRecord();
        job.id = UUID.randomUUID().toString();
        job.ownerUserId = user.userId();
        job.user = user;
        job.type = type;
        job.q = request == null ? null : stringValue(request.get("q"));
        job.tag = request == null ? null : stringValue(request.get("tag"));
        job.related = relatedOf(type, request);
        job.filters = filtersOf(request);
        job.facetFilters = facetFiltersOf(type, request);
        job.status = "queued";
        jobs.put(job.id, job);
        persistMeta();
        executor.submit(() -> run(job.id));
        return job.view();
    }

    public ExportJobView get(String jobId, CurrentUser user) {
        return requireJob(jobId, user).view();
    }

    public byte[] file(String jobId, CurrentUser user) {
        JobRecord job = requireJob(jobId, user);
        if (!"completed".equals(job.status) || job.csv == null) {
            throw new IllegalArgumentException("export is not ready");
        }
        return job.csv;
    }

    public void shutdown() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void run(String jobId) {
        JobRecord job = jobs.get(jobId);
        if (job == null) {
            return;
        }
        job.status = "running";
        persistMeta();
        try {
            List<ArchiveListItem> items = collect(job);
            job.csv = render(job, items).getBytes(StandardCharsets.UTF_8);
            job.total = items.size();
            job.status = "completed";
            persistCsv(job);
        } catch (RuntimeException ex) {
            job.status = "failed";
            job.error = ex.getMessage();
        }
        persistMeta();
    }

    private List<ArchiveListItem> collect(JobRecord job) {
        List<ArchiveListItem> items = new ArrayList<>();
        int page = 1;
        while (true) {
            SearchPage result = searchService.search(
                job.type, job.q, job.tag, job.related, job.filters, job.facetFilters,
                page, SearchService.MAX_SIZE, job.user);
            items.addAll(result.items());
            if (items.size() >= result.total() || result.items().isEmpty()) {
                break;
            }
            page++;
        }
        return items;
    }

    private String render(JobRecord job, List<ArchiveListItem> items) {
        UiSchema schema = ontologyService.uiSchema(job.type);
        List<UiProperty> properties = schema.properties();
        Set<String> adminOwners = new LinkedHashSet<>();
        List<ArchiveView> views = new ArrayList<>();
        for (ArchiveListItem item : items) {
            ArchiveView view = archiveService.getVisible(item.iri(), job.user);
            views.add(view);
            if (job.user.isAdmin() && view.adminPrivateByUser() != null) {
                adminOwners.addAll(view.adminPrivateByUser().keySet());
            }
        }
        List<String> headers = new ArrayList<>();
        headers.add("IRI");
        headers.add("显示名");
        for (UiProperty property : properties) {
            headers.add("公开:" + property.label());
            headers.add("私有:" + property.label());
        }
        for (String owner : adminOwners) {
            if (owner.equals(Long.toString(job.user.userId()))) {
                continue;
            }
            for (UiProperty property : properties) {
                headers.add("用户" + owner + "私有:" + property.label());
            }
        }
        headers.add("可见标签");
        StringBuilder csv = new StringBuilder();
        csv.append(line(headers));
        for (int i = 0; i < items.size(); i++) {
            ArchiveListItem item = items.get(i);
            ArchiveView view = views.get(i);
            List<String> row = new ArrayList<>();
            row.add(item.iri());
            row.add(item.displayName() == null ? "" : item.displayName());
            for (UiProperty property : properties) {
                row.add(format(view.publicValues() == null ? null : view.publicValues().get(property.iri())));
                row.add(format(view.privateValues() == null ? null : view.privateValues().get(property.iri())));
            }
            for (String owner : adminOwners) {
                if (owner.equals(Long.toString(job.user.userId()))) {
                    continue;
                }
                Map<String, Object> values = view.adminPrivateByUser() == null
                    ? Map.of()
                    : view.adminPrivateByUser().getOrDefault(owner, Map.of());
                for (UiProperty property : properties) {
                    row.add(format(values.get(property.iri())));
                }
            }
            List<String> tagNames = tagService.visibleTags(item.iri(), job.user).stream()
                .map(tag -> tag.name())
                .toList();
            row.add(String.join("、", tagNames));
            csv.append(line(row));
        }
        return csv.toString();
    }

    private JobRecord requireJob(String jobId, CurrentUser user) {
        if (user == null) {
            throw new IllegalArgumentException("user is required");
        }
        JobRecord job = jobs.get(jobId);
        if (job == null) {
            throw new ExportNotFoundException("export job not found");
        }
        if (job.ownerUserId != user.userId() && !user.isAdmin()) {
            throw new ExportForbiddenException("permission denied");
        }
        return job;
    }

    public void reloadFromStore() {
        load();
    }

    private void load() {
        if (taskRepository != null) {
            jobs.clear();
            try {
                for (String json : taskRepository.loadExportJobs()) {
                    if (json == null || json.isBlank()) {
                        continue;
                    }
                    JobRecord job = mapper.readValue(json, JobRecord.class);
                    restoreCsv(job);
                    jobs.put(job.id, job);
                }
            } catch (IOException ex) {
                throw new IllegalStateException("failed to load export store: " + ex.getMessage(), ex);
            }
            return;
        }
        if (storeDir == null || !Files.exists(storeDir.resolve("jobs.json"))) {
            return;
        }
        try {
            StoreSnapshot snapshot = mapper.readValue(storeDir.resolve("jobs.json").toFile(), StoreSnapshot.class);
            if (snapshot.jobs == null) {
                return;
            }
            for (JobRecord job : snapshot.jobs) {
                restoreCsv(job);
                jobs.put(job.id, job);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("failed to load export store: " + ex.getMessage(), ex);
        }
    }

    private void restoreCsv(JobRecord job) throws IOException {
        if (storeDir != null) {
            Path csvFile = storeDir.resolve(job.id + ".csv");
            if (Files.exists(csvFile)) {
                job.csv = Files.readAllBytes(csvFile);
            }
        }
        if (!"completed".equals(job.status) && !"failed".equals(job.status)) {
            job.status = "failed";
            job.error = "export interrupted";
        }
    }

    private void persistMeta() {
        if (taskRepository != null) {
            try {
                for (JobRecord job : jobs.values()) {
                    taskRepository.saveExportJob(job.id, job.ownerUserId, job.status, mapper.writeValueAsString(job));
                }
            } catch (IOException ex) {
                throw new IllegalStateException("failed to persist export jobs: " + ex.getMessage(), ex);
            }
            return;
        }
        if (storeDir == null) {
            return;
        }
        try {
            Files.createDirectories(storeDir);
            StoreSnapshot snapshot = new StoreSnapshot();
            snapshot.jobs = new ArrayList<>(jobs.values());
            Path temp = storeDir.resolve("jobs.json.tmp");
            mapper.writeValue(temp.toFile(), snapshot);
            atomicReplace(temp, storeDir.resolve("jobs.json"));
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist export jobs: " + ex.getMessage(), ex);
        }
    }

    private void persistCsv(JobRecord job) {
        if (storeDir == null || job.csv == null) {
            return;
        }
        try {
            Files.createDirectories(storeDir);
            Path temp = storeDir.resolve(job.id + ".csv.tmp");
            Files.write(temp, job.csv);
            atomicReplace(temp, storeDir.resolve(job.id + ".csv"));
        } catch (IOException ex) {
            throw new IllegalStateException("failed to persist export file: " + ex.getMessage(), ex);
        }
    }

    private static void atomicReplace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String relatedOf(String type, Map<String, Object> request) {
        if (request == null) {
            return null;
        }
        if ("Organization".equals(type)) {
            return stringValue(request.get("person"));
        }
        return stringValue(request.get("org"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> filtersOf(Map<String, Object> request) {
        if (request == null || !(request.get("filters") instanceof Map<?, ?> raw)) {
            return Map.of();
        }
        Map<String, String> filters = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                filters.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
            }
        }
        return filters;
    }

    private static Map<String, List<String>> facetFiltersOf(String type, Map<String, Object> request) {
        if (request == null || request.get("facetFilters") == null) {
            return Map.of();
        }
        if (!(request.get("facetFilters") instanceof Map<?, ?> raw)) {
            throw new IllegalArgumentException("facetFilters must be a JSON object");
        }
        Map<String, Object> typed = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            typed.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        Map<String, List<String>> parsed = FacetFilters.normalize(typed);
        if (!"Person".equals(type) && !parsed.isEmpty()) {
            throw new IllegalArgumentException("facetFilters is only supported for Person");
        }
        return parsed;
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String format(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object item : list) {
                parts.add(format(item));
            }
            return String.join("、", parts);
        }
        if (value instanceof Map<?, ?> record) {
            List<String> parts = new ArrayList<>();
            for (Object item : record.values()) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    parts.add(String.valueOf(item));
                }
            }
            return String.join(" / ", parts);
        }
        return String.valueOf(value);
    }

    private static String line(List<String> cells) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                line.append(',');
            }
            line.append(escape(cells.get(i)));
        }
        line.append('\n');
        return line.toString();
    }

    private static String escape(String value) {
        String text = value == null ? "" : value;
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }

    public static final class JobRecord {
        public String id;
        public long ownerUserId;
        public CurrentUser user;
        public String type;
        public String q;
        public String tag;
        public String related;
        public Map<String, String> filters;
        public Map<String, List<String>> facetFilters;
        public String status;
        public int total;
        public String error;
        @JsonIgnore
        public byte[] csv;

        ExportJobView view() {
            return new ExportJobView(id, status, total, error);
        }
    }

    private static final class StoreSnapshot {
        public List<JobRecord> jobs;
    }
}

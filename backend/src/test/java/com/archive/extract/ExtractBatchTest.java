package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtractBatchTest {

    private com.archive.store.HybridServices hybrid;

    @org.junit.jupiter.api.BeforeEach
    void openHybridStore() {
        hybrid = com.archive.store.HybridServices.open();
    }

    @org.junit.jupiter.api.AfterEach
    void closeHybridStore() {
        if (hybrid != null) {
            hybrid.close();
        }
    }


    private final CurrentUser zhangsan = new CurrentUser(
        2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import", "archive:read"));
    private final CurrentUser lisi = new CurrentUser(
        3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:import", "archive:read"));
    private final CurrentUser admin = new CurrentUser(
        1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void batchReturnsIdImmediatelyAndIsolatesFailures() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, mixedExpert(), hybrid.store);
        String batchId = extract.submitBatch(List.of(item("ok"), item("bad")), "private", zhangsan);
        assertNotNull(batchId);
        extract.await(batchId);
        BatchProgress progress = extract.progress(batchId);
        assertEquals(2, progress.total());
        assertEquals(1, progress.failed());
        assertTrue(progress.success() + progress.pendingReview() >= 1);
        assertTrue(progress.error() != null && progress.error().contains("bad item"), String.valueOf(progress.error()));
        assertTrue(extract.listBatches(zhangsan).get(0).error().contains("bad item"));
    }

    @Test
    void failedBatchProgressIncludesMissingModelError() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            throw new ExtractExpertException("未配置大模型");
        }, hybrid.store);
        String batchId = extract.submitBatch(List.of(item("resume")), "private", zhangsan);
        extract.await(batchId);
        BatchProgress progress = extract.progress(batchId);
        assertEquals(1, progress.failed());
        assertTrue(progress.error() != null && progress.error().contains("未配置大模型"), String.valueOf(progress.error()));
        assertTrue(extract.listBatches(zhangsan).stream()
            .anyMatch(task -> batchId.equals(task.batchId())
                && task.error() != null
                && task.error().contains("未配置大模型")));
    }

    @Test
    void submitBatchReturnsWithoutWaitingForExpert() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            try {
                Thread.sleep(4_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return personJson();
        }, hybrid.store);
        long started = System.currentTimeMillis();
        String batchId = extract.submitBatch(List.of(item("ok")), "private", zhangsan);
        long elapsed = System.currentTimeMillis() - started;
        assertNotNull(batchId);
        assertTrue(elapsed < 3_000, "submitBatch waited for expert: " + elapsed + "ms");
        extract.await(batchId);
    }

    @Test
    void requestThreadDoesNotCallExpert() {
        AtomicReference<Thread> expertThread = new AtomicReference<>();
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            expertThread.set(Thread.currentThread());
            return personJson();
        }, hybrid.store);
        String batchId = extract.submitBatch(List.of(item("ok")), "private", zhangsan);
        extract.await(batchId);
        assertNotNull(expertThread.get());
        assertTrue(expertThread.get() != Thread.currentThread());
    }

    @Test
    void onlyImporterOrAdminCanReadProgress() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> personJson(), hybrid.store);
        String batchId = extract.submitBatch(List.of(item("ok")), "private", zhangsan);
        extract.await(batchId);
        assertEquals(batchId, extract.progress(batchId, zhangsan).batchId());
        assertEquals(batchId, extract.progress(batchId, admin).batchId());
        assertThrows(ExtractForbiddenException.class, () -> extract.progress(batchId, lisi));
    }

    @Test
    void retryFailedItemsAfterExpertRecovers() {
        AtomicInteger calls = new AtomicInteger();
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            if (calls.incrementAndGet() == 1) {
                throw new ExtractExpertException("temporary expert failure");
            }
            return personJson();
        }, hybrid.store, 2, 10_000, 0, 100_000);
        String batchId = extract.submitBatch(List.of(item("ok")), "private", zhangsan);
        extract.await(batchId);
        assertEquals(1, extract.progress(batchId).failed());
        extract.retryFailed(batchId, zhangsan);
        extract.await(batchId);
        BatchProgress progress = extract.progress(batchId);
        assertEquals(0, progress.failed());
        assertTrue(progress.success() + progress.pendingReview() >= 1);
    }

    @Test
    void ratePerMinuteLimitsExpertCalls() throws Exception {
        ExtractQueue queue = new ExtractQueue(2, 1);
        queue.acquireRate();
        AtomicInteger secondStarted = new AtomicInteger();
        Thread waiter = new Thread(() -> {
            try {
                queue.acquireRate();
                secondStarted.incrementAndGet();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        waiter.start();
        Thread.sleep(200);
        assertEquals(0, secondStarted.get());
        waiter.interrupt();
        waiter.join(1_000);
    }

    @Test
    void retryWhileRunningDoesNotMarkBatchTerminalEarly() throws Exception {
        CountDownLatch slowStarted = new CountDownLatch(2);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            String payload = request.payload() == null ? "" : request.payload();
            if (payload.contains("bad")) {
                throw new ExtractExpertException("bad item");
            }
            slowStarted.countDown();
            try {
                if (!releaseSlow.await(10, TimeUnit.SECONDS)) {
                    throw new ExtractExpertException("slow item timed out");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new ExtractExpertException("slow item interrupted");
            }
            return personJson();
        }, hybrid.store, 3, 10_000, 0, 100_000);
        String batchId = extract.submitBatch(
            List.of(item("bad"), item("slow-a"), item("slow-b")), "private", zhangsan);
        assertTrue(slowStarted.await(5, TimeUnit.SECONDS));
        waitUntilFailed(extract, batchId, 1);
        extract.retryFailed(batchId, zhangsan);
        Thread.sleep(200);
        BatchProgress mid = extract.progress(batchId);
        assertFalse(isTerminal(mid.status()), "retry marked batch terminal while items still running: " + mid.status());
        releaseSlow.countDown();
        extract.await(batchId);
        BatchProgress done = extract.progress(batchId);
        assertTrue(isTerminal(done.status()));
        assertEquals(3, done.total());
        assertTrue(done.success() + done.pendingReview() >= 2);
    }

    @Test
    void itemRollbackDoesNotWipeSiblingArchiveWrites() {
        OntologyService ontology = hybrid.ontology;
        ontology.addLocalProperty(
            "Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        ontology.publish();
        ontology.updateProperty("https://archive.local/ontology/archive#riskLevel", Map.of("required", true));
        ontology.publish();
        ArchiveService archives = hybrid.archives;
        CurrentUser writer = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        archives.create("Person", Map.of(
            "https://schema.org/name", "已有人物",
            "https://archive.local/ontology/archive#riskLevel", "low"), writer);
        ExtractService extract = new ExtractService(
            ontology, archives, request -> {
                String payload = request.payload() == null ? "" : request.payload();
                if (payload.contains("bad")) {
                    return """
                        {"persons":[
                          {"properties":[
                            {"iri":"https://schema.org/name","value":"钱七","confidence":0.95,"evidence":"钱七"},
                            {"iri":"https://schema.org/email","value":"qian@example.com","confidence":0.95,"evidence":"mail"},
                            {"iri":"https://archive.local/ontology/archive#riskLevel","value":"low","confidence":0.95,"evidence":"risk"}
                          ]},
                          {"properties":[
                            {"iri":"https://schema.org/name","value":"孙八","confidence":0.95,"evidence":"孙八"},
                            {"iri":"https://schema.org/email","value":"sun@example.com","confidence":0.95,"evidence":"mail"}
                          ]}
                        ],"organizations":[],"relations":[],"unaligned":[]}
                        """;
                }
                return """
                    {"persons":[{"properties":[
                      {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
                      {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
                      {"iri":"https://archive.local/ontology/archive#riskLevel","value":"low","confidence":0.95,"evidence":"risk"}
                    ]}],"organizations":[],"relations":[],"unaligned":[]}
                    """;
            }, null, null, 0.90, null, null, 2, 10_000, 0);
        String batchId = extract.submitBatch(List.of(item("ok"), item("bad")), "private", writer);
        extract.await(batchId);
        BatchProgress progress = extract.progress(batchId);
        assertEquals(1, progress.failed());
        assertTrue(progress.success() + progress.pendingReview() >= 1);
        assertEquals(2, archives.subjectCount());
        assertTrue(archives.listVisible("Person", writer).stream()
            .anyMatch(person -> "赵六".equals(String.valueOf(person.publicValues().get("https://schema.org/name")))
                || archives.getVisible(person.iri(), writer).privateValues().containsValue("zhao@example.com")
                || "赵六".equals(archives.getVisible(person.iri(), writer).publicValues().get("https://schema.org/name"))));
    }

    @Test
    void unfinishedBatchResumesAfterReload() throws Exception {
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch hold = new CountDownLatch(1);
        ExtractService first = ExtractService.open(ontology, archives, request -> {
            started.countDown();
            try {
                hold.await(15, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return personJson();
        }, hybrid.store);
        String batchId = first.submitBatch(List.of(item("ok")), "private", zhangsan);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        ExtractService second = ExtractService.open(
            ontology, archives, request -> personJson(), hybrid.store);
        second.await(batchId);
        BatchProgress progress = second.progress(batchId);
        assertTrue(isTerminal(progress.status()), "reloaded batch stayed " + progress.status());
        assertTrue(progress.success() + progress.pendingReview() >= 1);
        hold.countDown();
    }

    @Test
    void persistDoesNotRewriteUploadBytesIntoExtractJson() throws Exception {
        Path dir = Files.createTempDirectory("extract-bytes");
        OntologyService ontology = hybrid.ontology;
        ArchiveService archives = hybrid.archives;
        byte[] original = "ORIGINAL-RESUME-BYTES-XYZ".getBytes(StandardCharsets.UTF_8);
        ExtractService extract = ExtractService.open(
            ontology, archives, request -> personJson(), null, null, hybrid.store, dir.resolve("uploads"),
            0.90, 2, 10_000, 1, 100_000);
        ExtractResult result = extract.importUnstructured(original, "resume.txt", "private", zhangsan);
        String json = hybrid.store.jdbc().query(
            "SELECT payload::text FROM archive_extract_batch WHERE id = ?",
            rs -> rs.next() ? rs.getString(1) : "",
            "extract-snapshot");
        assertFalse(json.contains("ORIGINAL-RESUME-BYTES-XYZ"));
        assertFalse(json.contains("\"content\""));
        assertTrue(Files.walk(dir).anyMatch(path -> path.getFileName().toString().contains("resume")));
        assertEquals(1, result.ingested());
    }

    @Test
    void rateLimitInterruptDoesNotGrantCallSlot() throws Exception {
        ExtractQueue queue = new ExtractQueue(1, 1);
        queue.acquireRate();
        AtomicInteger granted = new AtomicInteger();
        Thread waiter = new Thread(() -> {
            try {
                queue.acquireRate();
                granted.incrementAndGet();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        waiter.start();
        Thread.sleep(150);
        waiter.interrupt();
        waiter.join(1_000);
        assertEquals(0, granted.get());
    }

    @Test
    void concurrencyOneDoesNotCreateUnboundedWorkerThreads() throws Exception {
        int before = countExtractWorkers();
        ExtractQueue queue = new ExtractQueue(1, 10_000);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch hold = new CountDownLatch(1);
        queue.submit(() -> {
            started.countDown();
            try {
                hold.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        for (int i = 0; i < 40; i++) {
            queue.submit(() -> {
            });
        }
        Thread.sleep(200);
        int created = countExtractWorkers() - before;
        assertTrue(created <= 2, "concurrency=1 created unbounded extract-worker threads: " + created);
        hold.countDown();
        queue.shutdown();
    }

    @Test
    void workerInterruptFailsQueuedItem() throws Exception {
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExtractService extract = new ExtractService(
            hybrid.ontology,
            hybrid.archives,
            request -> {
                firstStarted.countDown();
                long deadline = System.currentTimeMillis() + 10_000;
                while (releaseFirst.getCount() > 0 && System.currentTimeMillis() < deadline) {
                    try {
                        releaseFirst.await(50, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                        // keep holding the only worker until the test releases it
                    }
                }
                return personJson();
            },
            null, null, 0.90, null, null, 1, 10_000, 0);
        String first = extract.submitBatch(List.of(item("slow")), "private", zhangsan);
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS));
        String second = extract.submitBatch(List.of(item("queued")), "private", zhangsan);
        Thread.sleep(100);
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if ("extract-worker".equals(thread.getName())) {
                thread.interrupt();
            }
        }
        extract.shutdown();
        extract.await(second);
        BatchProgress progress = extract.progress(second);
        assertTrue(isTerminal(progress.status()), "interrupted queued item left batch " + progress.status());
        assertEquals(1, progress.failed());
        releaseFirst.countDown();
        extract.await(first);
    }

    private static int countExtractWorkers() {
        int count = 0;
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if ("extract-worker".equals(thread.getName()) && thread.isAlive()) {
                count++;
            }
        }
        return count;
    }

    private void waitUntilFailed(ExtractService extract, String batchId, int failed) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            if (extract.progress(batchId).failed() >= failed) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("batch did not reach failed=" + failed);
    }

    private static boolean isTerminal(String status) {
        return "completed".equals(status)
            || "failed".equals(status)
            || "pending_review".equals(status)
            || "completed_with_errors".equals(status);
    }

    private static Map<String, Object> item(String text) {
        return Map.of("text", text);
    }

    @Test
    void batchIsRejectedWhenQueueCapacityIsExceeded() {
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> personJson(), hybrid.store, 1, 600, 0, 1);
        String first = extract.submitBatch(List.of(item("ok")), "private", zhangsan);
        assertNotNull(first);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            extract.submitBatch(List.of(item("ok"), item("ok")), "private", zhangsan));
        assertTrue(ex.getMessage().contains("队列"));
        extract.await(first);
    }

    private static String personJson() {
        return """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
              {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """;
    }

    private static ExtractExpert mixedExpert() {
        return request -> {
            String payload = request.payload() == null ? "" : request.payload();
            if (payload.contains("bad")) {
                throw new ExtractExpertException("bad item");
            }
            return """
                {"persons":[{"properties":[
                  {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
                  {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"}
                ]}],"organizations":[],"relations":[],"unaligned":[]}
                """;
        };
    }
}

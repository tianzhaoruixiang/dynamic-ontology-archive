package com.archive.extract;

import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtractBatchTest {

    private final CurrentUser zhangsan = new CurrentUser(
        2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import", "archive:read"));
    private final CurrentUser lisi = new CurrentUser(
        3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:import", "archive:read"));
    private final CurrentUser admin = new CurrentUser(
        1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void batchReturnsIdImmediatelyAndIsolatesFailures() {
        ExtractService extract = ExtractService.inMemory(mixedExpert());
        String batchId = extract.submitBatch(List.of(item("ok"), item("bad")), "private", zhangsan);
        assertNotNull(batchId);
        extract.await(batchId);
        BatchProgress progress = extract.progress(batchId);
        assertEquals(2, progress.total());
        assertEquals(1, progress.failed());
        assertTrue(progress.success() + progress.pendingReview() >= 1);
    }

    @Test
    void submitBatchReturnsWithoutWaitingForExpert() {
        ExtractService extract = ExtractService.inMemory(request -> {
            try {
                Thread.sleep(4_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return personJson();
        });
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
        ExtractService extract = ExtractService.inMemory(request -> {
            expertThread.set(Thread.currentThread());
            return personJson();
        });
        String batchId = extract.submitBatch(List.of(item("ok")), "private", zhangsan);
        extract.await(batchId);
        assertNotNull(expertThread.get());
        assertTrue(expertThread.get() != Thread.currentThread());
    }

    @Test
    void onlyImporterOrAdminCanReadProgress() {
        ExtractService extract = ExtractService.inMemory(request -> personJson());
        String batchId = extract.submitBatch(List.of(item("ok")), "private", zhangsan);
        extract.await(batchId);
        assertEquals(batchId, extract.progress(batchId, zhangsan).batchId());
        assertEquals(batchId, extract.progress(batchId, admin).batchId());
        assertThrows(ExtractForbiddenException.class, () -> extract.progress(batchId, lisi));
    }

    @Test
    void retryFailedItemsAfterExpertRecovers() {
        AtomicInteger calls = new AtomicInteger();
        ExtractService extract = ExtractService.inMemory(request -> {
            if (calls.incrementAndGet() == 1) {
                throw new ExtractExpertException("temporary expert failure");
            }
            return personJson();
        }, 2, 10_000, 0);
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
            queue.acquireRate();
            secondStarted.incrementAndGet();
        });
        waiter.start();
        Thread.sleep(200);
        assertEquals(0, secondStarted.get());
        waiter.interrupt();
        waiter.join(1_000);
    }

    private static Map<String, Object> item(String text) {
        return Map.of("text", text);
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

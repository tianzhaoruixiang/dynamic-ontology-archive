package com.archive.extract;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

public class ExtractQueue {
    private final ExecutorService workers;
    private final Semaphore concurrency;
    private final int ratePerMinute;
    private final Deque<Long> callTimes = new ArrayDeque<>();

    public ExtractQueue(int concurrency, int ratePerMinute) {
        int permits = Math.max(1, concurrency);
        this.concurrency = new Semaphore(permits);
        this.ratePerMinute = Math.max(1, ratePerMinute);
        this.workers = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "extract-worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void submit(Runnable task) {
        submit(task, null);
    }

    public void submit(Runnable task, Runnable onAbort) {
        workers.submit(() -> {
            boolean acquired = false;
            try {
                concurrency.acquire();
                acquired = true;
                task.run();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                if (onAbort != null) {
                    onAbort.run();
                }
            } finally {
                if (acquired) {
                    concurrency.release();
                }
            }
        });
    }

    public void acquireRate() throws InterruptedException {
        synchronized (callTimes) {
            while (true) {
                long now = System.currentTimeMillis();
                while (!callTimes.isEmpty() && now - callTimes.peekFirst() >= 60_000L) {
                    callTimes.removeFirst();
                }
                if (callTimes.size() < ratePerMinute) {
                    callTimes.addLast(now);
                    callTimes.notifyAll();
                    return;
                }
                long waitMs = 60_000L - (now - callTimes.peekFirst());
                callTimes.wait(Math.max(1L, waitMs));
            }
        }
    }
}

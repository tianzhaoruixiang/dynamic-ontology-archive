package com.archive.extract;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public class ExtractQueue {
    private final BlockingQueue<Job> pending = new LinkedBlockingQueue<>();
    private final List<Thread> workers = new ArrayList<>();
    private final int ratePerMinute;
    private final Deque<Long> callTimes = new ArrayDeque<>();
    private volatile boolean stopped;

    public ExtractQueue(int concurrency, int ratePerMinute) {
        int permits = Math.max(1, concurrency);
        this.ratePerMinute = Math.max(1, ratePerMinute);
        for (int i = 0; i < permits; i++) {
            Thread thread = new Thread(this::work, "extract-worker");
            thread.setDaemon(true);
            workers.add(thread);
            thread.start();
        }
    }

    public void submit(Runnable task) {
        submit(task, null);
    }

    public void submit(Runnable task, Runnable onAbort) {
        Job job = new Job(task, onAbort);
        if (stopped) {
            abort(job);
            return;
        }
        pending.add(job);
        if (stopped && pending.remove(job)) {
            abort(job);
        }
    }

    public int pendingCount() {
        return pending.size();
    }

    public void shutdown() {
        stopped = true;
        failPending();
        for (Thread worker : workers) {
            worker.interrupt();
        }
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

    private void work() {
        try {
            while (!stopped) {
                Job job = pending.take();
                if (stopped) {
                    abort(job);
                    return;
                }
                try {
                    job.task.run();
                } catch (RuntimeException ignored) {
                    // item processing records its own failure
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            failPending();
        }
    }

    private void failPending() {
        Job job;
        while ((job = pending.poll()) != null) {
            abort(job);
        }
    }

    private static void abort(Job job) {
        if (job != null && job.onAbort != null) {
            job.onAbort.run();
        }
    }

    private record Job(Runnable task, Runnable onAbort) {
    }
}

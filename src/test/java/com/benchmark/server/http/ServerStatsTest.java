package com.benchmark.server.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.5 bước 1: ServerStats đúng khi nhiều thread ghi và đọc cùng lúc. */
@Timeout(30)
class ServerStatsTest {

    private static final int THREADS = 8;
    private static final int ROUNDS = 20_000;

    @Test
    void freshStats_areAllZero() {
        ServerStats.Snapshot s = new ServerStats().snapshot();

        assertEquals(0, s.inFlight);
        assertEquals(0, s.peakInFlight);
        assertEquals(0, s.completed);
        assertEquals(0, s.rejected);
    }

    @Test
    void singleThread_sequenceIsCountedExactly() {
        ServerStats stats = new ServerStats();

        stats.requestStarted();
        stats.requestStarted();
        stats.requestFinished();
        stats.requestRejected();

        ServerStats.Snapshot s = stats.snapshot();
        assertEquals(1, s.inFlight);
        assertEquals(2, s.peakInFlight);
        assertEquals(1, s.completed);
        assertEquals(1, s.rejected);
    }

    @Test
    void finishWithoutStart_throwsAndChangesNothing() {
        ServerStats stats = new ServerStats();

        assertThrows(IllegalStateException.class, stats::requestFinished);

        ServerStats.Snapshot s = stats.snapshot();
        assertEquals(0, s.inFlight);
        assertEquals(0, s.completed);
    }

    /** Mất cập nhật (lost update) sẽ làm tổng nhỏ hơn kỳ vọng. */
    @Test
    void concurrentUpdates_loseNothing() throws InterruptedException {
        ServerStats stats = new ServerStats();

        runConcurrently(THREADS, () -> {
            for (int i = 0; i < ROUNDS; i++) {
                stats.requestStarted();
                stats.requestFinished();
                stats.requestRejected();
            }
        });

        ServerStats.Snapshot s = stats.snapshot();
        assertEquals(0, s.inFlight);
        assertEquals((long) THREADS * ROUNDS, s.completed);
        assertEquals((long) THREADS * ROUNDS, s.rejected);
        assertTrue(s.peakInFlight >= 1 && s.peakInFlight <= THREADS, "peak = " + s.peakInFlight);
    }

    /** Tám thread cùng "đang chạy" thì đỉnh phải đúng bằng tám, không hơn không kém. */
    @Test
    void peak_equalsRealMaximumConcurrency() throws InterruptedException {
        ServerStats stats = new ServerStats();
        CountDownLatch allStarted = new CountDownLatch(THREADS);

        runConcurrently(THREADS, () -> {
            stats.requestStarted();
            allStarted.countDown();
            await(allStarted);
            stats.requestFinished();
        });

        ServerStats.Snapshot s = stats.snapshot();
        assertEquals(THREADS, s.peakInFlight);
        assertEquals(0, s.inFlight);
        assertEquals(THREADS, s.completed);
    }

    /**
     * Một thread đọc liên tục trong khi các thread khác ghi: mọi ảnh chụp phải thỏa
     * 0 <= inFlight <= peakInFlight. Đọc từng số riêng lẻ ở các thời điểm khác nhau sẽ làm vỡ điều này.
     */
    @Test
    void snapshots_areAlwaysConsistentWhileOthersWrite() throws InterruptedException {
        ServerStats stats = new ServerStats();
        AtomicBoolean writing = new AtomicBoolean(true);
        AtomicReference<String> violation = new AtomicReference<>();

        Thread reader = new Thread(() -> {
            long lastCompleted = 0;
            while (writing.get()) {
                ServerStats.Snapshot s = stats.snapshot();
                if (s.inFlight < 0 || s.inFlight > s.peakInFlight) {
                    violation.compareAndSet(null, "inFlight=" + s.inFlight + " peak=" + s.peakInFlight);
                }
                if (s.completed < lastCompleted) {
                    violation.compareAndSet(null, "completed went backwards: " + lastCompleted + " -> " + s.completed);
                }
                lastCompleted = s.completed;
            }
        });
        reader.start();

        runConcurrently(4, () -> {
            for (int i = 0; i < ROUNDS * 5; i++) {
                stats.requestStarted();
                stats.requestFinished();
            }
        });
        writing.set(false);
        reader.join();

        assertNull(violation.get(), "ảnh chụp không nhất quán: " + violation.get());
    }

    // ---- hạ tầng test ----

    private static void runConcurrently(int threads, Runnable task) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> started = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread thread = new Thread(() -> {
                await(go);
                try {
                    task.run();
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                }
            });
            started.add(thread);
            thread.start();
        }
        go.countDown();
        for (Thread thread : started) {
            thread.join();
        }
        if (failure.get() != null) {
            throw new AssertionError("một thread bị lỗi: " + failure.get(), failure.get());
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("latch timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

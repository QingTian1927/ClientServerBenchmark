package com.benchmark.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M3.2: ResultCollector gom kết quả từ nhiều thread mà không mất và không lệch. */
@Timeout(60)
class ResultCollectorTest {

    private static RequestResult result(Outcome outcome, long latencyNanos) {
        return new RequestResult(outcome, outcome == Outcome.SUCCESS ? 200 : 0, latencyNanos);
    }

    @Test
    void empty_hasZeroEverything() {
        ResultCollector.Snapshot snapshot = new ResultCollector().snapshot();

        assertEquals(0, snapshot.total());
        for (Outcome outcome : Outcome.values()) {
            assertEquals(0, snapshot.count(outcome), outcome.toString());
        }
        assertTrue(snapshot.latenciesNanos().isEmpty());
    }

    @Test
    void record_countsEachOutcome_andKeepsEveryLatency() {
        ResultCollector collector = new ResultCollector();
        collector.record(result(Outcome.SUCCESS, 10));
        collector.record(result(Outcome.SUCCESS, 30));
        collector.record(result(Outcome.HTTP_ERROR, 20));
        collector.record(result(Outcome.TIMEOUT, 500));

        ResultCollector.Snapshot snapshot = collector.snapshot();

        assertEquals(4, snapshot.total());
        assertEquals(2, snapshot.count(Outcome.SUCCESS));
        assertEquals(1, snapshot.count(Outcome.HTTP_ERROR));
        assertEquals(1, snapshot.count(Outcome.TIMEOUT));
        assertEquals(0, snapshot.count(Outcome.CONNECTION_ERROR));
        List<Long> sorted = new ArrayList<>(snapshot.latenciesNanos());
        sorted.sort(null);
        assertEquals(List.of(10L, 20L, 30L, 500L), sorted);
    }

    /** M3.4: độ trễ của SUCCESS được giữ riêng, ảnh chụp cũ không đổi. */
    @Test
    void successLatencies_containOnlySuccess() {
        ResultCollector collector = new ResultCollector();
        collector.record(result(Outcome.SUCCESS, 10));
        collector.record(result(Outcome.HTTP_ERROR, 20));
        collector.record(result(Outcome.TIMEOUT, 30));
        collector.record(result(Outcome.CONNECTION_ERROR, 40));
        ResultCollector.Snapshot snapshot = collector.snapshot();
        collector.record(result(Outcome.SUCCESS, 50));

        assertEquals(List.of(10L), snapshot.successLatenciesNanos());
        assertEquals(4, snapshot.latenciesNanos().size());
        assertEquals(2, collector.snapshot().successLatenciesNanos().size());
    }

    @Test
    void record_null_isRejected() {
        assertThrows(NullPointerException.class, () -> new ResultCollector().record(null));
    }

    /** Ảnh chụp cũ không đổi khi collector nhận thêm, và danh sách độ trễ không sửa được từ bên ngoài. */
    @Test
    void snapshot_isImmutable_andIndependentOfLaterRecords() {
        ResultCollector collector = new ResultCollector();
        collector.record(result(Outcome.SUCCESS, 10));
        ResultCollector.Snapshot before = collector.snapshot();

        collector.record(result(Outcome.SUCCESS, 20));

        assertEquals(1, before.total());
        assertEquals(1, before.latenciesNanos().size());
        assertEquals(2, collector.snapshot().total());
        assertThrows(UnsupportedOperationException.class, () -> before.latenciesNanos().add(1L));
    }

    /** Nhiều thread cùng ghi: không được mất kết quả nào (`count++` không nguyên tử sẽ mất, xem M2.5). */
    @Test
    void concurrentRecords_loseNothing() throws Exception {
        int threads = 8;
        int perThread = 20_000;
        ResultCollector collector = new ResultCollector();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            for (int t = 0; t < threads; t++) {
                final int id = t;
                pool.execute(() -> {
                    awaitQuietly(start);
                    Outcome[] outcomes = Outcome.values();
                    for (int i = 0; i < perThread; i++) {
                        collector.record(result(outcomes[(id + i) % outcomes.length], i));
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        ResultCollector.Snapshot snapshot = collector.snapshot();
        long expected = (long) threads * perThread;
        assertEquals(expected, snapshot.total());
        assertEquals(expected, snapshot.latenciesNanos().size());
        for (Outcome outcome : Outcome.values()) {
            assertEquals(expected / Outcome.values().length, snapshot.count(outcome), outcome.toString());
        }
    }

    /**
     * Đọc trong lúc đang ghi: mỗi ảnh chụp phải nhất quán, tức số độ trễ luôn bằng tổng số kết quả.
     * (Bất biến nhiều trường như ở M2.5 `inFlight/peak`: cần chụp dưới cùng một khóa. Test nhiều luồng không
     * chứng minh được tính đúng, nhưng nếu đọc rời từng trường thì thường sẽ bị bắt ở đây.)
     */
    @Test
    void snapshotDuringWrites_isAlwaysConsistent() throws Exception {
        ResultCollector collector = new ResultCollector();
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<String> failure = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            for (int t = 0; t < 4; t++) {
                pool.execute(() -> {
                    try {
                        long i = 0;
                        while (!stop.get()) {
                            collector.record(result(Outcome.SUCCESS, i++));
                        }
                    } catch (Throwable e) {
                        failure.compareAndSet(null, "writer: " + e);
                    }
                });
            }
            pool.execute(() -> {
                try {
                    long deadline = System.nanoTime() + 1_000_000_000L;
                    while (System.nanoTime() < deadline && failure.get() == null) {
                        ResultCollector.Snapshot snapshot = collector.snapshot();
                        if (snapshot.latenciesNanos().size() != snapshot.total()) {
                            failure.compareAndSet(null, "total=" + snapshot.total() + " nhưng có "
                                    + snapshot.latenciesNanos().size() + " độ trễ");
                        }
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, "reader: " + e);
                } finally {
                    stop.set(true);
                }
            });
            pool.shutdown();
            assertTrue(pool.awaitTermination(20, TimeUnit.SECONDS));
        } finally {
            stop.set(true);
            pool.shutdownNow();
        }
        assertTrue(collector.snapshot().total() > 0, "không có kết quả nào được ghi");
        assertNull(failure.get(), failure.get());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

package com.benchmark.workload;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

class TimedWorkloadTest {

    /** Đồng hồ giả: mỗi lần gọi trả về giá trị kế tiếp trong danh sách. */
    private static LongSupplier clock(long... values) {
        AtomicInteger next = new AtomicInteger();
        return () -> values[next.getAndIncrement()];
    }

    private static final Workload NOTHING = durationMs -> { };

    @Test
    void runCallsTheDelegateOnceWithTheSameDuration() {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger seen = new AtomicInteger(-1);
        TimedWorkload timed = new TimedWorkload(ms -> {
            calls.incrementAndGet();
            seen.set(ms);
        }, clock(0, 10));

        timed.run(7);

        assertEquals(1, calls.get());
        assertEquals(7, seen.get());
    }

    @Test
    void runRecordsTheElapsedTime() {
        TimedWorkload timed = new TimedWorkload(NOTHING, clock(1_000, 3_500));

        timed.run(5);

        TimedWorkload.Snapshot s = timed.snapshot();
        assertEquals(1, s.calls());
        assertEquals(2_500, s.totalNanos());
        assertEquals(0, s.failures());
    }

    @Test
    void everyCallIsRecordedSeparately() {
        TimedWorkload timed = new TimedWorkload(NOTHING, clock(0, 100, 200, 500, 1_000, 1_600));

        timed.run(1);
        timed.run(1);
        timed.run(1);

        TimedWorkload.Snapshot s = timed.snapshot();
        assertEquals(3, s.calls());
        assertEquals(100 + 300 + 600, s.totalNanos());
    }

    @Test
    void aFailingDelegateIsStillTimedCountedAndRethrownUnchanged() {
        IllegalStateException boom = new IllegalStateException("boom");
        TimedWorkload timed = new TimedWorkload(ms -> {
            throw boom;
        }, clock(0, 4_000_000));

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> timed.run(5));

        assertSame(boom, thrown);
        TimedWorkload.Snapshot s = timed.snapshot();
        assertEquals(1, s.calls());
        assertEquals(1, s.failures());
        assertEquals(4_000_000, s.totalNanos());
    }

    @Test
    void successfulCallsDoNotCountAsFailures() {
        TimedWorkload timed = new TimedWorkload(NOTHING, clock(0, 1, 2, 3));
        timed.run(1);
        timed.run(1);
        assertEquals(0, timed.snapshot().failures());
    }

    @Test
    void bucketForUsesTheFirstBoundThatIsAtLeastTheValue() {
        assertEquals(0, TimedWorkload.bucketFor(0));
        assertEquals(0, TimedWorkload.bucketFor(250_000));
        assertEquals(1, TimedWorkload.bucketFor(250_001));
        assertEquals(1, TimedWorkload.bucketFor(500_000));
        assertEquals(2, TimedWorkload.bucketFor(1_000_000));
        assertEquals(3, TimedWorkload.bucketFor(2_000_000));
        assertEquals(4, TimedWorkload.bucketFor(5_000_000));
        assertEquals(5, TimedWorkload.bucketFor(10_000_000));
        assertEquals(6, TimedWorkload.bucketFor(50_000_000));
    }

    @Test
    void bucketForPutsVeryLargeValuesInTheOverflowBucket() {
        assertEquals(7, TimedWorkload.bucketFor(50_000_001));
        assertEquals(7, TimedWorkload.bucketFor(Long.MAX_VALUE));
    }

    @Test
    void aCallLandsInTheBucketOfItsElapsedTime() {
        TimedWorkload timed = new TimedWorkload(NOTHING, clock(0, 700_000));
        timed.run(1);
        assertArrayEquals(new long[] {0, 0, 1, 0, 0, 0, 0, 0}, timed.snapshot().bucketCounts());
    }

    @Test
    void prometheusTextHasCumulativeBucketsThatEndAtTheCount() {
        TimedWorkload timed = new TimedWorkload(NOTHING,
                clock(0, 100_000, 0, 700_000, 0, 3_000_000, 0, 60_000_000));
        for (int i = 0; i < 4; i++) {
            timed.run(1);
        }

        String text = timed.prometheusText();

        assertTrue(text.contains("# TYPE workload_duration_seconds histogram\n"));
        assertTrue(text.contains("workload_duration_seconds_bucket{le=\"0.00025\"} 1\n"), text);
        assertTrue(text.contains("workload_duration_seconds_bucket{le=\"0.0005\"} 1\n"), text);
        assertTrue(text.contains("workload_duration_seconds_bucket{le=\"0.001\"} 2\n"), text);
        assertTrue(text.contains("workload_duration_seconds_bucket{le=\"0.002\"} 2\n"), text);
        assertTrue(text.contains("workload_duration_seconds_bucket{le=\"0.005\"} 3\n"), text);
        assertTrue(text.contains("workload_duration_seconds_bucket{le=\"0.01\"} 3\n"), text);
        assertTrue(text.contains("workload_duration_seconds_bucket{le=\"0.05\"} 3\n"), text);
        assertTrue(text.contains("workload_duration_seconds_bucket{le=\"+Inf\"} 4\n"), text);
        assertTrue(text.contains("workload_duration_seconds_count 4\n"), text);
        assertTrue(text.contains("workload_duration_seconds_sum 0.063800000\n"), text);
    }

    @Test
    void prometheusTextShowsTheFailureCount() {
        TimedWorkload timed = new TimedWorkload(ms -> {
            throw new IllegalStateException();
        }, clock(0, 1, 2, 3));
        assertThrows(IllegalStateException.class, () -> timed.run(1));
        assertThrows(IllegalStateException.class, () -> timed.run(1));

        assertTrue(timed.prometheusText().contains("workload_failures_total 2\n"));
    }

    @Test
    void manyThreadsDoNotLoseCounts() throws Exception {
        TimedWorkload timed = new TimedWorkload(NOTHING, System::nanoTime);
        int threads = 8;
        int perThread = 2_000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < threads; t++) {
            pool.execute(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < perThread; i++) {
                    timed.run(1);
                }
            });
        }
        go.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

        TimedWorkload.Snapshot s = timed.snapshot();
        assertEquals(threads * perThread, s.calls());
        long sum = 0;
        for (long c : s.bucketCounts()) {
            sum += c;
        }
        assertEquals(threads * perThread, sum);
    }

    @Test
    void closeClosesAnAutoCloseableDelegateOnce() throws Exception {
        class Closeable implements Workload, AutoCloseable {
            int closed;

            @Override
            public void run(int durationMs) {
            }

            @Override
            public void close() {
                closed++;
            }
        }
        Closeable inner = new Closeable();

        new TimedWorkload(inner, System::nanoTime).close();

        assertEquals(1, inner.closed);
    }

    @Test
    void closeIsHarmlessWhenTheDelegateIsNotCloseable() {
        TimedWorkload timed = new TimedWorkload(NOTHING, System::nanoTime);
        assertFalse(NOTHING instanceof AutoCloseable);
        timed.snapshot();
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(timed::close);
    }

    @Test
    void rejectsNullArguments() {
        assertThrows(NullPointerException.class, () -> new TimedWorkload(null, System::nanoTime));
        assertThrows(NullPointerException.class, () -> new TimedWorkload(NOTHING, null));
    }
}

package com.benchmark.concurrent;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.7: bốn cấu hình pool hành vi đúng khi nhàn rỗi, khi đầy, và khi quá tải. */
@Timeout(30)
class PoolFactoriesTest {

    private static final String PREFIX = "lab-";

    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger counter = new AtomicInteger();
    private final ThreadFactory threadFactory = task -> {
        Thread thread = new Thread(task, PREFIX + counter.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    };
    private ThreadPoolExecutor pool;

    @AfterEach
    void tearDown() {
        release.countDown();
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    // ---- boundedFixed ----

    @Test
    void boundedFixed_acceptsThreadsPlusQueue_thenRejects() throws Exception {
        pool = PoolFactories.boundedFixed(2, 2, threadFactory);
        CountDownLatch started = new CountDownLatch(2);

        for (int i = 0; i < 4; i++) {
            pool.execute(blockingTask(started));
        }
        assertTrue(started.await(5, TimeUnit.SECONDS));

        assertEquals(2, pool.getPoolSize());
        assertEquals(2, pool.getQueue().size());
        assertThrows(RejectedExecutionException.class, () -> pool.execute(() -> { }));

        release.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        assertEquals(4, pool.getCompletedTaskCount());
    }

    @Test
    void boundedFixed_usesGivenThreadFactory() throws Exception {
        pool = PoolFactories.boundedFixed(1, 1, threadFactory);
        AtomicReference<String> name = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        pool.execute(() -> {
            name.set(Thread.currentThread().getName());
            done.countDown();
        });

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertTrue(name.get().startsWith(PREFIX), name.get());
    }

    // ---- elastic ----

    /** Điều nhiều người không biết: thread vượt core chỉ được tạo khi hàng đợi đã ĐẦY, không phải khi core bận. */
    @Test
    void elastic_growsBeyondCoreOnlyWhenQueueIsFull() throws Exception {
        pool = PoolFactories.elastic(2, 4, 2, Duration.ofMillis(100), threadFactory);
        CountDownLatch started = new CountDownLatch(4);

        pool.execute(blockingTask(started));
        pool.execute(blockingTask(started));
        assertEquals(2, pool.getPoolSize());

        pool.execute(blockingTask(started));
        pool.execute(blockingTask(started));
        assertEquals(2, pool.getPoolSize(), "hai việc chờ trong hàng đợi, chưa tạo thread mới");
        assertEquals(2, pool.getQueue().size());

        pool.execute(blockingTask(started));
        pool.execute(blockingTask(started));
        assertEquals(4, pool.getPoolSize(), "hàng đợi đầy mới tạo thread vượt core");
        assertEquals(2, pool.getQueue().size());

        assertThrows(RejectedExecutionException.class, () -> pool.execute(() -> { }));
    }

    @Test
    void elastic_extraThreadsAreReclaimedAfterKeepAlive() throws Exception {
        pool = PoolFactories.elastic(1, 3, 1, Duration.ofMillis(100), threadFactory);
        CountDownLatch started = new CountDownLatch(3);
        for (int i = 0; i < 4; i++) {
            pool.execute(blockingTask(started));
        }
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertEquals(3, pool.getPoolSize());

        release.countDown();

        long deadline = System.nanoTime() + 5_000_000_000L;
        while (pool.getPoolSize() > 1 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(1, pool.getPoolSize(), "thread vượt core phải được thu hồi, còn lại core");
    }

    // ---- directHandoff ----

    @Test
    void directHandoff_oneThreadPerTask_noQueue_thenRejects() throws Exception {
        pool = PoolFactories.directHandoff(3, threadFactory);
        CountDownLatch started = new CountDownLatch(3);

        for (int i = 0; i < 3; i++) {
            pool.execute(blockingTask(started));
        }
        assertTrue(started.await(5, TimeUnit.SECONDS));

        assertEquals(3, pool.getPoolSize());
        assertEquals(0, pool.getQueue().size());
        assertThrows(RejectedExecutionException.class, () -> pool.execute(() -> { }));
    }

    // ---- callerRuns ----

    @Test
    void callerRuns_overflowRunsOnTheSubmittingThread() throws Exception {
        pool = PoolFactories.callerRuns(1, 1, threadFactory);
        CountDownLatch started = new CountDownLatch(1);
        pool.execute(blockingTask(started));   // chiếm thread duy nhất
        assertTrue(started.await(5, TimeUnit.SECONDS));
        pool.execute(() -> { });               // vào hàng đợi (đầy)

        AtomicReference<Thread> ranOn = new AtomicReference<>();
        pool.execute(() -> ranOn.set(Thread.currentThread()));

        assertSame(Thread.currentThread(), ranOn.get(), "việc quá tải phải chạy xong ngay trên thread gọi execute");
    }

    // ---- describe ----

    @Test
    void describe_reportsPoolState() throws Exception {
        pool = PoolFactories.boundedFixed(2, 2, threadFactory);
        assertEquals("poolSize=0 active=0 queued=0 largest=0 completed=0", PoolFactories.describe(pool));

        CountDownLatch started = new CountDownLatch(2);
        for (int i = 0; i < 4; i++) {
            pool.execute(blockingTask(started));
        }
        assertTrue(started.await(5, TimeUnit.SECONDS));

        assertEquals("poolSize=2 active=2 queued=2 largest=2 completed=0", PoolFactories.describe(pool));
    }

    // ---- tham số sai ----

    @Test
    void invalidArguments_areRejected() {
        assertThrows(NullPointerException.class, () -> PoolFactories.boundedFixed(1, 1, null));
        assertThrows(IllegalArgumentException.class, () -> PoolFactories.boundedFixed(0, 1, threadFactory));
        assertThrows(IllegalArgumentException.class, () -> PoolFactories.boundedFixed(1, 0, threadFactory));
        assertThrows(IllegalArgumentException.class, () -> PoolFactories.callerRuns(0, 1, threadFactory));
        assertThrows(IllegalArgumentException.class, () -> PoolFactories.elastic(0, 2, 1, Duration.ofSeconds(1), threadFactory));
        assertThrows(IllegalArgumentException.class, () -> PoolFactories.elastic(3, 2, 1, Duration.ofSeconds(1), threadFactory));
        assertThrows(IllegalArgumentException.class, () -> PoolFactories.elastic(1, 2, 0, Duration.ofSeconds(1), threadFactory));
        assertThrows(IllegalArgumentException.class, () -> PoolFactories.elastic(1, 2, 1, Duration.ofMillis(-1), threadFactory));
        assertThrows(NullPointerException.class, () -> PoolFactories.elastic(1, 2, 1, null, threadFactory));
        assertThrows(IllegalArgumentException.class, () -> PoolFactories.directHandoff(0, threadFactory));
    }

    // ---- hạ tầng test ----

    /** Việc chạy tới khi test thả {@code release}; báo đã bắt đầu qua {@code started}. */
    private Runnable blockingTask(CountDownLatch started) {
        return () -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }
}

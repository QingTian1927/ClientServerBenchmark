package com.benchmark.server.http;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.6 bước 1: ThreadStates đếm đúng các thread theo trạng thái. */
@Timeout(20)
class ThreadStatesTest {

    private static final String PREFIX = "tstates-";

    private final Object heldMonitor = new Object();
    private final Object waitMonitor = new Object();
    private final CountDownLatch holderReady = new CountDownLatch(1);
    private volatile boolean spin = true;
    private final List<Thread> threads = new ArrayList<>();

    @AfterEach
    void stopThreads() throws InterruptedException {
        spin = false;
        for (Thread thread : threads) {
            thread.interrupt();
        }
        for (Thread thread : threads) {
            thread.join(2_000);
        }
    }

    @Test
    void nullPrefix_isRejected() {
        assertThrows(NullPointerException.class, () -> ThreadStates.countByState(null));
    }

    @Test
    void noMatchingThread_returnsEmptyMap() {
        assertTrue(ThreadStates.countByState("no-such-thread-prefix-").isEmpty());
    }

    /** Bốn thread, bốn trạng thái khác nhau: RUNNABLE, BLOCKED, WAITING, TIMED_WAITING. */
    @Test
    void countsThreadsByTheirState() throws InterruptedException {
        startHolderOfMonitor();
        start(PREFIX + "runnable", () -> {
            while (spin) {
                // quay vòng: luôn sẵn sàng chạy
            }
        });
        start(PREFIX + "blocked", () -> {
            synchronized (heldMonitor) {
                // không bao giờ vào được cho tới khi holder thả
            }
        });
        start(PREFIX + "waiting", () -> {
            synchronized (waitMonitor) {
                try {
                    waitMonitor.wait();
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        start(PREFIX + "timed", () -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });

        Map<Thread.State, Integer> expected = new EnumMap<>(Thread.State.class);
        expected.put(Thread.State.RUNNABLE, 1);
        expected.put(Thread.State.BLOCKED, 1);
        expected.put(Thread.State.WAITING, 1);
        expected.put(Thread.State.TIMED_WAITING, 1);

        assertEventually(expected);
    }

    @Test
    void threadsWithOtherNames_areIgnored() throws InterruptedException {
        start("other-" + "sleeper", () -> sleepQuietly(60_000));
        start(PREFIX + "mine", () -> sleepQuietly(60_000));

        Map<Thread.State, Integer> expected = new EnumMap<>(Thread.State.class);
        expected.put(Thread.State.TIMED_WAITING, 1);

        assertEventually(expected);
    }

    @Test
    void terminatedThreads_areNotCounted() throws InterruptedException {
        Thread done = start(PREFIX + "short", () -> { });
        done.join();

        assertTrue(ThreadStates.countByState(PREFIX).isEmpty());
    }

    @Test
    void describe_listsStatesInDeclarationOrder() {
        Map<Thread.State, Integer> counts = new java.util.HashMap<>();
        counts.put(Thread.State.WAITING, 2);
        counts.put(Thread.State.TIMED_WAITING, 4);
        counts.put(Thread.State.RUNNABLE, 1);

        assertEquals("RUNNABLE=1, WAITING=2, TIMED_WAITING=4", ThreadStates.describe(counts));
        assertEquals("none", ThreadStates.describe(Collections.<Thread.State, Integer>emptyMap()));
    }

    // ---- hạ tầng test ----

    private Thread start(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        threads.add(thread);
        thread.start();
        return thread;
    }

    /** Một thread giữ monitor để thread "blocked" không vào được. */
    private void startHolderOfMonitor() throws InterruptedException {
        start("holder-not-counted", () -> {
            synchronized (heldMonitor) {
                holderReady.countDown();
                sleepQuietly(60_000);
            }
        });
        assertTrue(holderReady.await(5, TimeUnit.SECONDS));
    }

    /** Trạng thái thread đổi theo thời gian nên phải chờ tới khi ổn định, không đọc đúng một lần. */
    private static void assertEventually(Map<Thread.State, Integer> expected) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        Map<Thread.State, Integer> actual = ThreadStates.countByState(PREFIX);
        while (!expected.equals(actual) && System.nanoTime() < deadline) {
            Thread.sleep(20);
            actual = ThreadStates.countByState(PREFIX);
        }
        assertEquals(expected, actual);
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

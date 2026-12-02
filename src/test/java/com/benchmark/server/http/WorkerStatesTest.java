package com.benchmark.server.http;

import com.benchmark.workload.Workload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.6 bước 2: các thread http-worker-* của server thật ở đúng trạng thái theo việc chúng đang làm. */
@Timeout(30)
class WorkerStatesTest {

    private static final String WORKER_PREFIX = "http-worker-";
    private static final int LIMIT = HttpBenchmarkServer.WORK_MAX_CONCURRENT;

    private final Logger errorLogger = Logger.getLogger(ErrorHandlingHandler.class.getName());
    private boolean previousUseParentHandlers;
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch entered = new CountDownLatch(LIMIT);
    private volatile boolean spin = true;
    private ExecutorService clients;
    private HttpBenchmarkServer server;

    @BeforeEach
    void setUp() throws InterruptedException {
        previousUseParentHandlers = errorLogger.getUseParentHandlers();
        errorLogger.setUseParentHandlers(false);
        clients = Executors.newCachedThreadPool();
        // Worker của test khác có thể chưa kịp tắt: chờ cho sạch rồi mới đếm.
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!ThreadStates.countByState(WORKER_PREFIX).isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(ThreadStates.countByState(WORKER_PREFIX).isEmpty(),
                "còn worker của test trước: " + ThreadStates.describe(ThreadStates.countByState(WORKER_PREFIX)));
    }

    @AfterEach
    void tearDown() {
        spin = false;
        release.countDown();
        if (server != null) {
            server.stop();
        }
        clients.shutdownNow();
        errorLogger.setUseParentHandlers(previousUseParentHandlers);
    }

    /** Pool tạo worker lười: sau một request, các worker đã tạo đều rảnh và đang chờ việc. */
    @Test
    void idleWorkers_areWaiting() throws Exception {
        startServer(durationMs -> { });
        assertEquals(200, status("/health"));

        Map<Thread.State, Integer> counts = awaitWorkers(c -> c.size() == 1 && c.containsKey(Thread.State.WAITING));

        assertFalse(counts.isEmpty());
        assertEquals(1, counts.size(), "worker rảnh phải chỉ ở WAITING: " + ThreadStates.describe(counts));
    }

    /** Workload ngủ/chờ có hạn giờ (await có timeout): worker ở TIMED_WAITING, và worker dự phòng vẫn WAITING. */
    @Test
    void workersHoldingWork_whenSleeping_areTimedWaiting_andSpareWorkerWaits() throws Exception {
        startServer(durationMs -> {
            entered.countDown();
            awaitQuietly(release);
        });
        List<Future<Integer>> running = saturate();
        assertEquals(503, status("/work?durationMs=1"));

        Map<Thread.State, Integer> counts = awaitWorkers(
                c -> c.getOrDefault(Thread.State.TIMED_WAITING, 0) == LIMIT && c.containsKey(Thread.State.WAITING));

        assertEquals(LIMIT, (int) counts.getOrDefault(Thread.State.TIMED_WAITING, 0),
                ThreadStates.describe(counts));
        assertTrue(counts.getOrDefault(Thread.State.WAITING, 0) >= 1,
                "phải còn worker dự phòng đang WAITING: " + ThreadStates.describe(counts));
        assertFalse(counts.containsKey(Thread.State.BLOCKED), ThreadStates.describe(counts));

        release.countDown();
        for (Future<Integer> future : running) {
            assertEquals(200, future.get(5, TimeUnit.SECONDS));
        }
    }

    /** Workload đốt CPU: worker ở RUNNABLE (đang chạy hoặc sẵn sàng chạy). */
    @Test
    void workersBurningCpu_areRunnable() throws Exception {
        startServer(durationMs -> {
            entered.countDown();
            while (spin) {
                // đốt CPU
            }
        });
        List<Future<Integer>> running = saturate();

        Map<Thread.State, Integer> counts = awaitWorkers(
                c -> c.getOrDefault(Thread.State.RUNNABLE, 0) == LIMIT);

        assertEquals(LIMIT, (int) counts.getOrDefault(Thread.State.RUNNABLE, 0), ThreadStates.describe(counts));

        spin = false;
        for (Future<Integer> future : running) {
            assertEquals(200, future.get(5, TimeUnit.SECONDS));
        }
    }

    // ---- hạ tầng test ----

    private void startServer(Workload workload) throws IOException {
        server = new HttpBenchmarkServer(0, workload);
        server.start();
    }

    private List<Future<Integer>> saturate() throws Exception {
        List<Future<Integer>> running = new ArrayList<>();
        for (int i = 0; i < LIMIT; i++) {
            running.add(clients.submit(() -> status("/work?durationMs=1")));
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS), "chưa đủ request vào workload");
        return running;
    }

    private interface Condition {
        boolean test(Map<Thread.State, Integer> counts);
    }

    /** Trạng thái thread đổi liên tục nên chờ tới khi điều kiện đúng (tối đa 5 giây) rồi mới trả về. */
    private static Map<Thread.State, Integer> awaitWorkers(Condition condition) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        Map<Thread.State, Integer> counts = ThreadStates.countByState(WORKER_PREFIX);
        while (!condition.test(counts) && System.nanoTime() < deadline) {
            Thread.sleep(20);
            counts = ThreadStates.countByState(WORKER_PREFIX);
        }
        return counts;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private int status(String path) throws IOException {
        URL url = new URL("http://127.0.0.1:" + server.getPort() + path);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(2_000);
        connection.setReadTimeout(5_000);
        try {
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }
}

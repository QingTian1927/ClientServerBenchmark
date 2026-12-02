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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.5 bước 2: ConcurrencyLimitHandler ghi số liệu vào ServerStats của server. */
@Timeout(20)
class StatsWiringTest {

    private final Logger errorLogger = Logger.getLogger(ErrorHandlingHandler.class.getName());
    private boolean previousUseParentHandlers;
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch entered = new CountDownLatch(HttpBenchmarkServer.WORK_MAX_CONCURRENT);
    private ExecutorService clients;
    private HttpBenchmarkServer server;

    @BeforeEach
    void setUp() {
        previousUseParentHandlers = errorLogger.getUseParentHandlers();
        errorLogger.setUseParentHandlers(false);
        clients = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        if (server != null) {
            server.stop();
        }
        clients.shutdownNow();
        errorLogger.setUseParentHandlers(previousUseParentHandlers);
    }

    @Test
    void whileSaturated_statsShowInFlightPeakAndRejected() throws Exception {
        startServer(blockingWorkload());
        List<Future<Integer>> running = saturate();

        assertEquals(503, status("/work?durationMs=1"));
        assertEquals(503, status("/work?durationMs=1"));

        ServerStats.Snapshot during = server.stats().snapshot();
        assertEquals(HttpBenchmarkServer.WORK_MAX_CONCURRENT, during.inFlight);
        assertEquals(HttpBenchmarkServer.WORK_MAX_CONCURRENT, during.peakInFlight);
        assertEquals(2, during.rejected);
        assertEquals(0, during.completed);

        release.countDown();
        for (Future<Integer> future : running) {
            assertEquals(200, future.get(5, TimeUnit.SECONDS));
        }
        ServerStats.Snapshot after = awaitCompleted(HttpBenchmarkServer.WORK_MAX_CONCURRENT);
        assertEquals(0, after.inFlight);
        assertEquals(HttpBenchmarkServer.WORK_MAX_CONCURRENT, after.peakInFlight);
        assertEquals(2, after.rejected);
    }

    /** Rejected request không được tính là đã chạy: không vào inFlight, không vào completed. */
    @Test
    void rejectedRequests_neverCountAsStartedOrCompleted() throws Exception {
        startServer(blockingWorkload());
        List<Future<Integer>> running = saturate();

        for (int i = 0; i < 5; i++) {
            assertEquals(503, status("/work?durationMs=1"));
        }

        ServerStats.Snapshot s = server.stats().snapshot();
        assertEquals(5, s.rejected);
        assertEquals(HttpBenchmarkServer.WORK_MAX_CONCURRENT, s.inFlight);
        assertEquals(HttpBenchmarkServer.WORK_MAX_CONCURRENT, s.peakInFlight);
        release.countDown();
        for (Future<Integer> future : running) {
            future.get(5, TimeUnit.SECONDS);
        }
    }

    /** Workload ném lỗi vẫn phải trả inFlight về 0 (requestFinished nằm trong finally). */
    @Test
    void failingWorkload_stillLeavesInFlightAtZero() throws Exception {
        startServer(durationMs -> {
            throw new IllegalStateException("boom");
        });

        assertEquals(500, status("/work?durationMs=1"));
        assertEquals(500, status("/work?durationMs=1"));

        ServerStats.Snapshot s = awaitCompleted(2);
        assertEquals(0, s.inFlight);
        assertEquals(2, s.completed);
        assertEquals(0, s.rejected);
    }

    // ---- hạ tầng test ----

    private void startServer(Workload workload) throws IOException {
        server = new HttpBenchmarkServer(0, workload);
        server.start();
    }

    private Workload blockingWorkload() {
        return durationMs -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    private List<Future<Integer>> saturate() throws Exception {
        List<Future<Integer>> running = new ArrayList<>();
        for (int i = 0; i < HttpBenchmarkServer.WORK_MAX_CONCURRENT; i++) {
            running.add(clients.submit(() -> status("/work?durationMs=1")));
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS), "chưa đủ request vào workload");
        return running;
    }

    /** Client nhận response trước khi finally ở server chạy xong, nên phải chờ ngắn chứ không đọc ngay. */
    private ServerStats.Snapshot awaitCompleted(long expected) throws InterruptedException {
        long deadline = System.nanoTime() + 3_000_000_000L;
        ServerStats.Snapshot s = server.stats().snapshot();
        while (s.completed < expected && System.nanoTime() < deadline) {
            Thread.sleep(10);
            s = server.stats().snapshot();
        }
        return s;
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

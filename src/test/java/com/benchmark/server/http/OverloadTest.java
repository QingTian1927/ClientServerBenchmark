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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.4 bước 2: server thật bị /work chiếm hết chỗ vẫn phải trả lời nhanh, không treo. */
@Timeout(20)
class OverloadTest {

    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch entered = new CountDownLatch(HttpBenchmarkServer.WORK_MAX_CONCURRENT);
    private ExecutorService clients;
    private HttpBenchmarkServer server;

    @BeforeEach
    void startServer() throws IOException {
        clients = Executors.newCachedThreadPool();
        Workload blocking = durationMs -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        server = new HttpBenchmarkServer(0, blocking);
        server.start();
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        server.stop();
        clients.shutdownNow();
    }

    @Test
    void whenWorkIsSaturated_extraWorkGets503Quickly() throws Exception {
        List<Future<Integer>> running = saturateWork();

        long start = System.nanoTime();
        int status = status("/work?durationMs=1");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(503, status);
        assertTrue(elapsedMs < 1_000, "503 phải trả ngay, nhưng mất " + elapsedMs + " ms");

        release.countDown();
        for (Future<Integer> future : running) {
            assertEquals(200, future.get(5, TimeUnit.SECONDS));
        }
    }

    /** /work chiếm hết chỗ không được kéo theo /health: health check mà treo thì orchestrator tưởng server chết. */
    @Test
    void whenWorkIsSaturated_healthStillAnswers() throws Exception {
        saturateWork();

        long start = System.nanoTime();
        int status = status("/health");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(200, status);
        assertTrue(elapsedMs < 1_000, "/health mất " + elapsedMs + " ms");
    }

    @Test
    void afterLoadEnds_workIsServedAgain() throws Exception {
        List<Future<Integer>> running = saturateWork();
        assertEquals(503, status("/work?durationMs=1"));

        release.countDown();
        for (Future<Integer> future : running) {
            assertEquals(200, future.get(5, TimeUnit.SECONDS));
        }

        assertEquals(200, status("/work?durationMs=1"));
    }

    // ---- hạ tầng test ----

    /** Gửi đủ request /work để chiếm hết chỗ, và chờ tới khi tất cả đã vào workload. */
    private List<Future<Integer>> saturateWork() throws Exception {
        List<Future<Integer>> running = new ArrayList<>();
        for (int i = 0; i < HttpBenchmarkServer.WORK_MAX_CONCURRENT; i++) {
            running.add(clients.submit(() -> status("/work?durationMs=1")));
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS), "chưa đủ request vào workload");
        return running;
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

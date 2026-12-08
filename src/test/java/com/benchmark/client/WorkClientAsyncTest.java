package com.benchmark.client;

import com.benchmark.server.http.HttpBenchmarkServer;
import com.benchmark.workload.Workload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M3.3 bước 1: WorkClient.getAsync không chặn, đo từ giờ dự định gửi, và không bao giờ hoàn tất bằng exception. */
@Timeout(30)
class WorkClientAsyncTest {

    private static final long MS = 1_000_000L;

    private final Logger errorLogger = Logger.getLogger("com.benchmark.server.http.ErrorHandlingHandler");
    private boolean previousUseParentHandlers;
    private final CountDownLatch release = new CountDownLatch(1);
    private HttpBenchmarkServer server;

    @BeforeEach
    void setUp() {
        previousUseParentHandlers = errorLogger.getUseParentHandlers();
        errorLogger.setUseParentHandlers(false);
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        if (server != null) {
            server.stop();
        }
        errorLogger.setUseParentHandlers(previousUseParentHandlers);
    }

    @Test
    void getAsync_returnsBeforeTheResponseArrives() throws Exception {
        startServer(durationMs -> sleepQuietly(150));
        WorkClient client = client(5_000);

        long t0 = System.nanoTime();
        CompletableFuture<RequestResult> future = client.getAsync(1, t0);
        long returnedAfter = System.nanoTime() - t0;

        assertTrue(returnedAfter < 100 * MS, "getAsync chặn thread gọi " + returnedAfter / 1e6 + " ms");
        assertFalse(future.isDone(), "server còn đang ngủ 150 ms mà future đã xong");
        RequestResult result = future.get(5, TimeUnit.SECONDS);
        assertEquals(Outcome.SUCCESS, result.outcome());
        assertEquals(200, result.statusCode());
        assertTrue(result.latencyNanos() >= 150 * MS, "latency ms = " + result.latencyNanos() / 1e6);
    }

    /** Giờ dự định gửi nằm trong quá khứ 300 ms (bộ phát bị trễ nhịp): độ trễ phải gồm cả 300 ms đó. */
    @Test
    void latency_isMeasuredFromTheIntendedStart() throws Exception {
        startServer(durationMs -> { });
        WorkClient client = client(5_000);

        long intended = System.nanoTime() - 300 * MS;
        RequestResult result = client.getAsync(1, intended).get(5, TimeUnit.SECONDS);

        assertEquals(Outcome.SUCCESS, result.outcome());
        assertTrue(result.latencyNanos() >= 300 * MS, "latency ms = " + result.latencyNanos() / 1e6);
        assertTrue(result.latencyNanos() < 3_000 * MS, "latency ms = " + result.latencyNanos() / 1e6);
    }

    @Test
    void non2xx_isHttpError_completedNormally() throws Exception {
        startServer(durationMs -> { });

        RequestResult result = client(2_000).getAsync(500, System.nanoTime()).get(5, TimeUnit.SECONDS);

        assertEquals(Outcome.HTTP_ERROR, result.outcome());
        assertEquals(400, result.statusCode());
    }

    /** Timeout: exception thật là HttpTimeoutException nằm trong CompletionException; kết quả vẫn phải là TIMEOUT. */
    @Test
    void timeout_isTimeout_notAnExceptionalFuture() throws Exception {
        startServer(durationMs -> awaitQuietly(release));

        CompletableFuture<RequestResult> future = client(200).getAsync(1, System.nanoTime());
        RequestResult result = future.get(5, TimeUnit.SECONDS);

        assertFalse(future.isCompletedExceptionally());
        assertEquals(Outcome.TIMEOUT, result.outcome());
        assertEquals(0, result.statusCode());
        assertTrue(result.latencyNanos() >= 150 * MS, "latency ms = " + result.latencyNanos() / 1e6);
    }

    @Test
    void connectionRefused_isConnectionError_notAnExceptionalFuture() throws Exception {
        startServer(durationMs -> { });
        int deadPort = server.getPort();
        server.stop();
        WorkClient client = new WorkClient(URI.create("http://127.0.0.1:" + deadPort),
                Duration.ofSeconds(5), Duration.ofSeconds(5));

        CompletableFuture<RequestResult> future = client.getAsync(1, System.nanoTime());
        RequestResult result = future.get(5, TimeUnit.SECONDS);

        assertFalse(future.isCompletedExceptionally());
        assertEquals(Outcome.CONNECTION_ERROR, result.outcome());
        assertEquals(0, result.statusCode());
        assertTrue(result.latencyNanos() < 2_000 * MS, "latency ms = " + result.latencyNanos() / 1e6);
    }

    @Test
    void manyAsyncRequests_inParallel_allComplete() throws Exception {
        startServer(durationMs -> sleepQuietly(20));
        WorkClient client = client(5_000);

        CompletableFuture<?>[] futures = new CompletableFuture<?>[4];
        long t0 = System.nanoTime();
        for (int i = 0; i < futures.length; i++) {
            futures[i] = client.getAsync(1, System.nanoTime());
        }
        CompletableFuture.allOf(futures).get(5, TimeUnit.SECONDS);
        long elapsed = System.nanoTime() - t0;

        for (CompletableFuture<?> future : futures) {
            assertEquals(Outcome.SUCCESS, ((RequestResult) future.get()).outcome());
        }
        assertTrue(elapsed < 2_000 * MS, "elapsed ms = " + elapsed / 1e6);
    }

    // ---- hạ tầng test ----

    private void startServer(Workload workload) throws IOException {
        server = new HttpBenchmarkServer(0, workload);
        server.start();
    }

    private WorkClient client(long requestTimeoutMs) {
        return new WorkClient(URI.create("http://127.0.0.1:" + server.getPort()),
                Duration.ofSeconds(2), Duration.ofMillis(requestTimeoutMs));
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

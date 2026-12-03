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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M3.1: WorkClient gửi request tới server thật và phân loại kết quả đúng. */
@Timeout(30)
class WorkClientTest {

    private static final long MS = 1_000_000L;

    private final Logger errorLogger = Logger.getLogger("com.benchmark.server.http.ErrorHandlingHandler");
    private boolean previousUseParentHandlers;
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch entered = new CountDownLatch(HttpBenchmarkServer.WORK_MAX_CONCURRENT);
    private ExecutorService background;
    private HttpBenchmarkServer server;

    @BeforeEach
    void setUp() {
        previousUseParentHandlers = errorLogger.getUseParentHandlers();
        errorLogger.setUseParentHandlers(false);
        background = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        if (server != null) {
            server.stop();
        }
        background.shutdownNow();
        errorLogger.setUseParentHandlers(previousUseParentHandlers);
    }

    // ---- Bước 1: constructor ----

    @Test
    void constructor_rejectsNullAndNonPositiveArguments() {
        URI uri = URI.create("http://127.0.0.1:1");
        Duration ok = Duration.ofSeconds(1);

        assertThrows(NullPointerException.class, () -> new WorkClient(null, ok, ok));
        assertThrows(NullPointerException.class, () -> new WorkClient(uri, null, ok));
        assertThrows(NullPointerException.class, () -> new WorkClient(uri, ok, null));
        assertThrows(IllegalArgumentException.class, () -> new WorkClient(uri, Duration.ZERO, ok));
        assertThrows(IllegalArgumentException.class, () -> new WorkClient(uri, ok, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new WorkClient(uri, ok, Duration.ofMillis(-5)));
    }

    // ---- Bước 2: request thành công ----

    @Test
    void successfulRequest_isSuccess_withStatus200() throws Exception {
        startServer(durationMs -> { });

        RequestResult result = client(2_000).get(1);

        assertEquals(Outcome.SUCCESS, result.outcome());
        assertEquals(200, result.statusCode());
        assertTrue(result.latencyNanos() > 0);
    }

    /** Độ trễ phải bao gồm thời gian server xử lý: server ngủ 80 ms thì client không thể đo ít hơn 80 ms. */
    @Test
    void latency_includesServerProcessingTime() throws Exception {
        startServer(durationMs -> sleepQuietly(80));

        RequestResult result = client(2_000).get(1);

        assertEquals(Outcome.SUCCESS, result.outcome());
        assertTrue(result.latencyNanos() >= 80 * MS, "latency ms = " + result.latencyNanos() / 1e6);
        assertTrue(result.latencyNanos() < 3_000 * MS, "latency ms = " + result.latencyNanos() / 1e6);
    }

    /** Dùng lại một client cho nhiều request (tái sử dụng kết nối) vẫn đúng. */
    @Test
    void oneClient_serves_manySequentialRequests() throws Exception {
        startServer(durationMs -> { });
        WorkClient client = client(2_000);

        for (int i = 0; i < 30; i++) {
            assertEquals(Outcome.SUCCESS, client.get(1).outcome(), "request " + (i + 1));
        }
    }

    // ---- Bước 3: phân loại lỗi ----

    /** Server trả 400 vì durationMs vượt giới hạn: client có response nhưng không phải 2xx. */
    @Test
    void non2xxResponse_isHttpError_withItsStatus() throws Exception {
        startServer(durationMs -> { });

        RequestResult result = client(2_000).get(500);

        assertEquals(Outcome.HTTP_ERROR, result.outcome());
        assertEquals(400, result.statusCode());
    }

    /** Server quá tải trả 503: là HTTP_ERROR (server trả lời và từ chối), không phải TIMEOUT. */
    @Test
    void overloadedServer_503_isHttpError_andFast() throws Exception {
        startServer(durationMs -> {
            entered.countDown();
            awaitQuietly(release);
        });
        WorkClient patient = client(10_000);
        List<Future<RequestResult>> running = new ArrayList<>();
        for (int i = 0; i < HttpBenchmarkServer.WORK_MAX_CONCURRENT; i++) {
            running.add(background.submit(() -> patient.get(1)));
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS), "chưa đủ request vào workload");

        RequestResult rejected = client(2_000).get(1);

        assertEquals(Outcome.HTTP_ERROR, rejected.outcome());
        assertEquals(503, rejected.statusCode());
        assertTrue(rejected.latencyNanos() < 1_000 * MS, "503 mất " + rejected.latencyNanos() / 1e6 + " ms");

        release.countDown();
        for (Future<RequestResult> future : running) {
            assertEquals(Outcome.SUCCESS, future.get(5, TimeUnit.SECONDS).outcome());
        }
    }

    /** Server không trả lời kịp: TIMEOUT, không có status, và độ trễ xấp xỉ timeout chứ không phải thời gian server chạy. */
    @Test
    void slowServer_isTimeout_withoutStatus() throws Exception {
        startServer(durationMs -> awaitQuietly(release));

        RequestResult result = client(300).get(1);

        assertEquals(Outcome.TIMEOUT, result.outcome());
        assertEquals(0, result.statusCode());
        assertTrue(result.latencyNanos() >= 250 * MS, "latency ms = " + result.latencyNanos() / 1e6);
        assertTrue(result.latencyNanos() < 3_000 * MS, "latency ms = " + result.latencyNanos() / 1e6);
    }

    /** Không có server nào lắng nghe: CONNECTION_ERROR, và phải báo ngay chứ không chờ hết timeout. */
    @Test
    void nothingListening_isConnectionError_andFast() throws Exception {
        startServer(durationMs -> { });
        int deadPort = server.getPort();
        server.stop();

        WorkClient client = new WorkClient(URI.create("http://127.0.0.1:" + deadPort),
                Duration.ofSeconds(5), Duration.ofSeconds(5));
        RequestResult result = client.get(1);

        assertEquals(Outcome.CONNECTION_ERROR, result.outcome());
        assertEquals(0, result.statusCode());
        assertTrue(result.latencyNanos() < 2_000 * MS, "latency ms = " + result.latencyNanos() / 1e6);
    }

    @Test
    void interruptedThread_getsInterruptedException() throws Exception {
        startServer(durationMs -> { });
        WorkClient client = client(2_000);

        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> client.get(1));
        } finally {
            Thread.interrupted(); // dọn cờ ngắt để không ảnh hưởng test khác
        }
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

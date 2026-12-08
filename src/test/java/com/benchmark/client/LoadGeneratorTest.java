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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M3.3 bước 2: LoadGenerator phát theo nhịp, không chờ response, giới hạn số request đang bay. */
@Timeout(60)
class LoadGeneratorTest {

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
    void constructorAndArguments_areValidated() throws Exception {
        assertThrows(NullPointerException.class, () -> new LoadGenerator(null));

        startServer(durationMs -> { });
        LoadGenerator generator = new LoadGenerator(client(2_000));
        Duration oneSecond = Duration.ofSeconds(1);

        assertThrows(IllegalArgumentException.class, () -> generator.run(0, oneSecond, 1, 10));
        assertThrows(IllegalArgumentException.class, () -> generator.run(10, Duration.ZERO, 1, 10));
        assertThrows(IllegalArgumentException.class, () -> generator.run(10, Duration.ofMillis(1_500), 1, 10));
        assertThrows(IllegalArgumentException.class, () -> generator.run(10, oneSecond, 1, 0));
    }

    /** Số request phát ra đúng bằng rps * giây, và sent + dropped = offered, kết quả gom đủ số đã gửi. */
    @Test
    void run_offersExactCount_andAccountsForEveryRequest() throws Exception {
        startServer(durationMs -> { });
        LoadGenerator generator = new LoadGenerator(client(2_000));

        LoadGenerator.LoadResult result = generator.run(50, Duration.ofSeconds(1), 1, 50);

        assertEquals(50, result.offered());
        assertEquals(result.offered(), result.sent() + result.dropped());
        assertEquals(0, result.dropped(), "maxInFlight 50 rộng rãi, không được bỏ request nào");
        assertEquals(result.sent(), result.snapshot().total());
        assertTrue(result.snapshot().count(Outcome.SUCCESS) >= 45,
                "success = " + result.snapshot().count(Outcome.SUCCESS));
    }

    /** Phát theo nhịp: 100 request ở 100 RPS phải kéo dài gần 1 giây, không được bắn hết trong vài mili giây. */
    @Test
    void run_isPaced() throws Exception {
        startServer(durationMs -> { });
        LoadGenerator generator = new LoadGenerator(client(2_000));

        LoadGenerator.LoadResult result = generator.run(100, Duration.ofSeconds(1), 1, 100);

        double elapsedMs = result.elapsedNanos() / 1e6;
        assertTrue(elapsedMs >= 900, "phát quá nhanh, elapsed ms = " + elapsedMs);
        assertTrue(elapsedMs <= 1_800, "phát quá chậm, elapsed ms = " + elapsedMs);
        assertEquals(100, result.sent() + result.dropped());
    }

    /** Không chờ response: server chậm 50 ms mà vẫn phát được 100 RPS (một vòng lặp đồng bộ chỉ đạt khoảng 20). */
    @Test
    void run_doesNotWaitForResponses_andCapsInFlight() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        startServer(durationMs -> {
            int now = inFlight.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            sleepQuietly(50);
            inFlight.decrementAndGet();
        });
        LoadGenerator generator = new LoadGenerator(client(2_000));

        LoadGenerator.LoadResult result = generator.run(100, Duration.ofSeconds(1), 1, 2);

        assertTrue(peak.get() <= 2, "server thấy " + peak.get() + " request cùng lúc, maxInFlight là 2");
        assertTrue(peak.get() >= 2, "không có song song thật: peak = " + peak.get());
        assertTrue(result.dropped() > 0, "100 RPS * 50 ms cần 5 request cùng lúc, mà chỉ cho 2");
        assertEquals(100, result.sent() + result.dropped());
        assertEquals(result.sent(), result.snapshot().total());
        assertTrue(result.elapsedNanos() < 1_800 * MS, "elapsed ms = " + result.elapsedNanos() / 1e6);
    }

    /** Lỗi kết nối phải giải phóng permit: nếu quên thì maxInFlight = 1 sẽ chặn mọi request sau request đầu. */
    @Test
    void connectionErrors_areRecorded_andReleaseTheirPermit() throws Exception {
        startServer(durationMs -> { });
        int deadPort = server.getPort();
        server.stop();
        WorkClient client = new WorkClient(URI.create("http://127.0.0.1:" + deadPort),
                Duration.ofSeconds(2), Duration.ofSeconds(2));

        LoadGenerator.LoadResult result = new LoadGenerator(client).run(20, Duration.ofSeconds(1), 1, 1);

        assertEquals(20, result.offered());
        assertEquals(0, result.dropped(), "permit không được trả sau lỗi");
        assertEquals(20, result.snapshot().count(Outcome.CONNECTION_ERROR));
    }

    /**
     * Server chậm hơn timeout: mọi request là TIMEOUT, và run phải kết thúc (không treo chờ mãi).
     * Server ngủ 200 ms, client chỉ chờ 80 ms: 10 RPS nên server chỉ có 2 đến 3 việc dở dang, dưới giới hạn 4
     * (nếu cao hơn thì server trả 503 vì còn "request ma" của các lần timeout trước, xem M2.4).
     */
    @Test
    void timeouts_areRecorded_andRunStillFinishes() throws Exception {
        startServer(durationMs -> sleepQuietly(200));
        LoadGenerator generator = new LoadGenerator(client(80));

        long t0 = System.nanoTime();
        LoadGenerator.LoadResult result = generator.run(10, Duration.ofSeconds(1), 1, 10);
        long elapsed = System.nanoTime() - t0;

        assertEquals(result.sent(), result.snapshot().count(Outcome.TIMEOUT));
        assertEquals(10, result.sent());
        assertTrue(elapsed < 4_000 * MS, "run mất " + elapsed / 1e6 + " ms");
    }

    /** Thread của bộ hẹn giờ phải được giải phóng sau mỗi lần run (thread không daemon sẽ giữ JVM không thoát). */
    @Test
    void run_doesNotLeakThreads() throws Exception {
        startServer(durationMs -> { });
        LoadGenerator generator = new LoadGenerator(client(2_000));
        generator.run(10, Duration.ofSeconds(1), 1, 10); // khởi động: HttpClient tạo thread của nó
        int before = Thread.getAllStackTraces().size();

        for (int i = 0; i < 3; i++) {
            generator.run(10, Duration.ofSeconds(1), 1, 10);
        }

        int after = Thread.getAllStackTraces().size();
        assertTrue(after <= before + 2, "số thread tăng từ " + before + " lên " + after + " sau 3 lần run");
    }

    @Test
    void interruptedThread_getsInterruptedException() throws Exception {
        startServer(durationMs -> { });
        LoadGenerator generator = new LoadGenerator(client(2_000));

        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> generator.run(10, Duration.ofSeconds(1), 1, 10));
        } finally {
            Thread.interrupted();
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
}

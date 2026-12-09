package com.benchmark.server.vertx;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Bước B: gọi server thật qua HTTP. Workload giả cho phép "giữ máy pha" đúng lúc test cần. */
@Timeout(20)
class VertxBenchmarkServerTest {

    private static final String BUSY = "{\"error\":\"Server busy\"}";
    private static final String BAD = "{\"error\":\"durationMs must be an integer between 0 and 100\"}";

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<Integer> ran = new CopyOnWriteArrayList<>();
    private VertxBenchmarkServer server;

    private void start(com.benchmark.workload.Workload workload, int maxConcurrent) throws Exception {
        server = new VertxBenchmarkServer(workload, maxConcurrent, 1);
        server.start(0);
    }

    @AfterEach
    void stop() throws Exception {
        if (server != null) {
            server.close();
        }
    }

    private HttpResponse<String> send(String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .timeout(Duration.ofSeconds(5))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private CompletableFuture<HttpResponse<String>> sendAsync(String path) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .timeout(Duration.ofSeconds(10)).GET().build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void healthAnswersUp() throws Exception {
        start(ran::add, 2);

        HttpResponse<String> response = send("GET", "/health");

        assertEquals(200, response.statusCode());
        assertEquals("{\"status\":\"UP\"}", response.body());
    }

    @Test
    void unknownPathIs404() throws Exception {
        start(ran::add, 2);

        assertEquals(404, send("GET", "/nothing").statusCode());
    }

    @Test
    void workWithoutParameterRunsFiveMillis() throws Exception {
        start(ran::add, 2);

        HttpResponse<String> response = send("GET", "/work");

        assertEquals(200, response.statusCode());
        assertEquals("{\"durationMs\":5}", response.body());
        assertEquals(List.of(5), ran);
    }

    @Test
    void workRunsTheRequestedDurationIncludingZero() throws Exception {
        start(ran::add, 2);

        assertEquals("{\"durationMs\":0}", send("GET", "/work?durationMs=0").body());
        assertEquals("{\"durationMs\":42}", send("GET", "/work?durationMs=42").body());
        assertEquals(List.of(0, 42), ran);
    }

    @Test
    void invalidDurationIs400AndRunsNothing() throws Exception {
        start(ran::add, 2);

        for (String path : List.of("/work?durationMs=abc", "/work?durationMs=101", "/work?durationMs=-1")) {
            HttpResponse<String> response = send("GET", path);
            assertEquals(400, response.statusCode(), path);
            assertEquals(BAD, response.body(), path);
        }
        assertEquals(List.of(), ran);
    }

    @Test
    void postToWorkIs405WithAllowHeader() throws Exception {
        start(ran::add, 2);

        HttpResponse<String> response = send("POST", "/work");

        assertEquals(405, response.statusCode());
        assertEquals("GET", response.headers().firstValue("Allow").orElse(""));
        assertEquals(List.of(), ran);
    }

    @Test
    void requestBeyondTheLimitGets503WithoutRunningAndHealthStaysResponsive() throws Exception {
        CountDownLatch bothInside = new CountDownLatch(2);
        CountDownLatch finish = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        start(ms -> {
            started.incrementAndGet();
            bothInside.countDown();
            try {
                finish.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, 2);
        CompletableFuture<HttpResponse<String>> first = sendAsync("/work");
        CompletableFuture<HttpResponse<String>> second = sendAsync("/work");
        try {
            assertTrue(bothInside.await(5, TimeUnit.SECONDS), "hai request đầu phải cùng được chạy");

            long t0 = System.nanoTime();
            HttpResponse<String> busy = send("GET", "/work");
            HttpResponse<String> health = send("GET", "/health");
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

            assertEquals(503, busy.statusCode());
            assertEquals(BUSY, busy.body());
            assertEquals("1", busy.headers().firstValue("Retry-After").orElse(""));
            assertEquals(200, health.statusCode());
            // Event loop chỉ có 1 thread: nếu việc nặng chạy trên đó thì hai request này sẽ phải chờ tới 10 giây.
            assertTrue(elapsedMs < 2_000, "event loop bị chặn: " + elapsedMs + " ms");
            assertEquals(2, started.get(), "request bị từ chối không được chạy workload");

            // Đơn bị từ chối không lấy thẻ nên không được trả thẻ: đơn sau vẫn phải bị từ chối.
            assertEquals(503, send("GET", "/work").statusCode());
        } finally {
            finish.countDown();
        }
        assertEquals(200, first.get(5, TimeUnit.SECONDS).statusCode());
        assertEquals(200, second.get(5, TimeUnit.SECONDS).statusCode());
    }

    @Test
    void permitComesBackAfterSuccess() throws Exception {
        start(ran::add, 1);

        for (int i = 0; i < 5; i++) {
            assertEquals(200, retryWhileBusy("/work").statusCode(), "lần " + i);
        }
        assertEquals(5, ran.size());
    }

    @Test
    void failingWorkloadIs500AndStillReturnsThePermit() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        start(ms -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("máy pha hỏng (cố ý trong test)");
            }
        }, 1);

        assertEquals(500, send("GET", "/work").statusCode());

        assertEquals(200, retryWhileBusy("/work").statusCode());
    }

    @Test
    void invalidRequestDoesNotKeepAPermit() throws Exception {
        start(ran::add, 1);
        assertEquals(400, send("GET", "/work?durationMs=abc").statusCode());

        assertEquals(200, retryWhileBusy("/work").statusCode());
    }

    /** Thẻ có thể được trả trễ hơn câu trả lời một chút, nên thử lại trong 2 giây. Rò thẻ thì vẫn đỏ. */
    private HttpResponse<String> retryWhileBusy(String path) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (true) {
            HttpResponse<String> response = send("GET", path);
            if (response.statusCode() != 503 || System.nanoTime() > deadline) {
                return response;
            }
            Thread.sleep(10);
        }
    }
}

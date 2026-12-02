package com.benchmark.server.http;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.4 bước 1: ConcurrencyLimitHandler giới hạn số request chạy cùng lúc và từ chối phần vượt bằng 503. */
@Timeout(15)
class ConcurrencyLimitHandlerTest {

    private static final String BUSY_BODY = "{\"error\":\"Server busy\"}";

    private final Logger errorLogger = Logger.getLogger(ErrorHandlingHandler.class.getName());
    private boolean previousUseParentHandlers;
    private HttpServer server;
    private ExecutorService serverThreads;
    private ExecutorService clients;
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void setUp() {
        previousUseParentHandlers = errorLogger.getUseParentHandlers();
        errorLogger.setUseParentHandlers(false);
        clients = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        errorLogger.setUseParentHandlers(previousUseParentHandlers);
        if (server != null) {
            server.stop(0);
            serverThreads.shutdownNow();
        }
        clients.shutdownNow();
    }

    @Test
    void invalidArguments_areRejectedImmediately() {
        HttpHandler ok = exchange -> { };

        assertThrows(NullPointerException.class, () -> new ConcurrencyLimitHandler(null, 1));
        assertThrows(IllegalArgumentException.class, () -> new ConcurrencyLimitHandler(ok, 0));
        assertThrows(IllegalArgumentException.class, () -> new ConcurrencyLimitHandler(ok, -3));
    }

    @Test
    void withinLimit_returnsDelegateResponse() throws IOException {
        serve(2, exchange -> reply(exchange, 200, "ok"));

        Response response = get();

        assertEquals(200, response.status);
        assertEquals("ok", response.body);
    }

    /** Request thứ ba khi giới hạn là hai: 503 ngay, delegate không được gọi cho request đó. */
    @Test
    void overLimit_returns503WithRetryAfter_andDoesNotCallDelegate() throws Exception {
        AtomicInteger delegateCalls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(2);
        serve(2, exchange -> {
            delegateCalls.incrementAndGet();
            entered.countDown();
            await(release);
            reply(exchange, 200, "ok");
        });

        List<Future<Response>> running = new ArrayList<>();
        running.add(clients.submit(this::get));
        running.add(clients.submit(this::get));
        assertTrue(entered.await(5, TimeUnit.SECONDS), "hai request đầu chưa vào delegate");

        long start = System.nanoTime();
        Response rejected = get();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(503, rejected.status);
        assertEquals(BUSY_BODY, rejected.body);
        assertEquals("1", rejected.retryAfter);
        assertEquals("application/json; charset=utf-8", rejected.contentType);
        assertTrue(elapsedMs < 1_000, "503 phải trả ngay, nhưng mất " + elapsedMs + " ms");
        assertEquals(2, delegateCalls.get());

        release.countDown();
        for (Future<Response> future : running) {
            assertEquals(200, future.get(5, TimeUnit.SECONDS).status);
        }
    }

    /** Quên release thì sau vài request server sẽ trả 503 mãi mãi. */
    @Test
    void permit_isReleasedAfterEachRequest() throws IOException {
        serve(1, exchange -> reply(exchange, 200, "ok"));

        for (int i = 0; i < 5; i++) {
            assertEquals(200, get().status, "request thứ " + (i + 1));
        }
    }

    /** Delegate ném lỗi mà không release thì permit mất vĩnh viễn. */
    @Test
    void permit_isReleasedWhenDelegateThrows() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        serve(1, exchange -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("boom");
            }
            reply(exchange, 200, "ok");
        });

        assertEquals(500, get().status);
        assertEquals(200, get().status);
        assertEquals(200, get().status);
    }

    // ---- hạ tầng test ----

    private void serve(int maxConcurrent, HttpHandler delegate) throws IOException {
        serverThreads = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/work",
                new ErrorHandlingHandler(new ConcurrencyLimitHandler(delegate, maxConcurrent)));
        server.start();
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Response get() throws IOException {
        URL url = new URL("http://127.0.0.1:" + server.getAddress().getPort() + "/work");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(2_000);
        connection.setReadTimeout(5_000);
        try {
            int status = connection.getResponseCode();
            InputStream stream = status < 400 ? connection.getInputStream() : connection.getErrorStream();
            return new Response(status, read(stream),
                    connection.getHeaderField("Retry-After"), connection.getHeaderField("Content-Type"));
        } finally {
            connection.disconnect();
        }
    }

    private static String read(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static final class Response {
        private final int status;
        private final String body;
        private final String retryAfter;
        private final String contentType;

        private Response(int status, String body, String retryAfter, String contentType) {
            this.status = status;
            this.body = body;
            this.retryAfter = retryAfter;
            this.contentType = contentType;
        }
    }
}

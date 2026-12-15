package com.benchmark.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** WorkClient gửi mã request trong header Idempotency-Key khi được cho mã. */
@Timeout(15)
class WorkClientIdempotencyTest {

    /** Giá trị header Idempotency-Key của từng request server nhận được ("-" nếu không có). */
    private final List<String> seenKeys = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private WorkClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/work", exchange -> {
            String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
            seenKeys.add(key == null ? "-" : key);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        client = new WorkClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                Duration.ofSeconds(2), Duration.ofSeconds(5));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void requestIdIsSentInTheIdempotencyKeyHeader() {
        RequestResult result = client.getAsync(5, System.nanoTime(), 42).join();

        assertEquals(Outcome.SUCCESS, result.outcome());
        assertEquals(List.of("42"), seenKeys);
    }

    @Test
    void sameRequestIdSentTwiceArrivesAsTheSameKey() {
        client.getAsync(5, System.nanoTime(), 7).join();
        client.getAsync(5, System.nanoTime(), 7).join();

        assertEquals(List.of("7", "7"), seenKeys);
    }

    @Test
    void theOldMethodSendsNoKey() {
        client.getAsync(5, System.nanoTime()).join();

        assertEquals(List.of("-"), seenKeys);
    }

    @Test
    void theDurationIsStillSentWithAKey() {
        List<String> queries = new CopyOnWriteArrayList<>();
        server.removeContext("/work");
        server.createContext("/work", exchange -> {
            queries.add(exchange.getRequestURI().getQuery());
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });

        client.getAsync(33, System.nanoTime(), 1).join();

        assertEquals(List.of("durationMs=33"), queries);
    }
}

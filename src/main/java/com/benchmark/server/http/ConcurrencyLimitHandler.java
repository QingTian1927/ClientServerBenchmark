package com.benchmark.server.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.Semaphore;

/**
 * Bọc một handler khác và giới hạn số request được chạy cùng lúc.
 * Request vượt giới hạn bị từ chối ngay bằng 503, không xếp hàng chờ.
 *
 * Task M2.4 bước 1: xem docs/lessons/M2-04-overload.md.
 */
final class ConcurrencyLimitHandler implements HttpHandler {
    private static final String BUSY_JSON = "{\"error\":\"Server busy\"}";

    private final HttpHandler delegate;
    private final Semaphore permits;

    /**
     * @param delegate      handler thật
     * @param maxConcurrent số request tối đa chạy delegate cùng lúc
     * @throws NullPointerException     nếu delegate null
     * @throws IllegalArgumentException nếu maxConcurrent < 1
     */
    ConcurrencyLimitHandler(HttpHandler delegate, int maxConcurrent) {
        if (maxConcurrent <= 0) {
            throw new IllegalArgumentException("maxConcurrent <= 0: " + maxConcurrent);
        }
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.permits = new Semaphore(maxConcurrent);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!permits.tryAcquire()) {
            byte[] body = BUSY_JSON.getBytes(StandardCharsets.UTF_8);

            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.getResponseHeaders().add("Retry-After", "1");
            exchange.sendResponseHeaders(503, body.length);

            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
            return;
        }

        try {
            delegate.handle(exchange);
        } finally {
            permits.release();
        }
    }
}

package com.benchmark.server.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Handler cho GET /health.
 *
 * Acceptance criteria: xem docs/CAPSTONE_PROGRESS.md, mục "Acceptance criteria M1.1".
 */
final class HealthHandler implements HttpHandler {
    private static final byte[] BODY = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            if (!HttpBenchmarkServer.HEALTH_PATH.equals(path)) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }

            String method = exchange.getRequestMethod();
            if (!"GET".equals(method)) {
                exchange.getResponseHeaders().set("Allow", "GET");
                exchange.sendResponseHeaders(405, -1);
                return;
            }

            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, BODY.length);

            try (OutputStream os = exchange.getResponseBody()) {
                os.write(BODY);
            }
        } finally {
            exchange.close();
        }
    }
}

package com.benchmark.server.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Handler cho GET /work?durationMs=N. Bản M1.3 chỉ validate input, chưa chạy CPU workload.
 *
 * Task M1.3: xem docs/lessons/M1-03-work-endpoint.md.
 */
final class WorkHandler implements HttpHandler {

    private static final String ERROR_JSON = "{\"error\":\"durationMs must be an integer between 0 and 100\"}";
    private static final String DURATION_MS_PARAMETER = "durationMs";
    static final int DEFAULT_DURATION_MS = 5;
    static final int MAX_DURATION_MS = 100;

    /**
     * Bước 1.
     *
     * @param query query string của request, ví dụ "durationMs=10&verbose=1"; có thể null
     * @return giá trị durationMs, hoặc DEFAULT_DURATION_MS nếu request không có tham số này
     * @throws IllegalArgumentException nếu giá trị không hợp lệ
     */
    static int parseDurationMs(String query) {
        if (query == null) {
            return DEFAULT_DURATION_MS;
        }

        Integer result = null;
        String[] parts = query.split("&");
        for (String part : parts) {
            String[] pair = part.split("=", 2);

            if (!DURATION_MS_PARAMETER.equals(pair[0])) {
                continue;
            }

            if (pair.length < 2) {
                throw new IllegalArgumentException("Invalid query parameter: " + part);
            }

            if (result != null) {
                throw new IllegalArgumentException("Duplicate parameter durationMs");
            }

            result = Integer.parseInt(pair[1]);
            if (result < 0 || result > MAX_DURATION_MS) {
                throw new IllegalArgumentException("Invalid parameter durationMs: " + result);
            }
        }

        if (result == null) {
            result = DEFAULT_DURATION_MS;
        }
        return result;
    }

    /** Bước 2. */
    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (!HttpBenchmarkServer.WORK_PATH.equals(path)) {
            exchange.sendResponseHeaders(404, -1);
            return;
        }

        String method = exchange.getRequestMethod();
        if (!"GET".equals(method)) {
            exchange.getResponseHeaders().set("Allow", "GET");
            exchange.sendResponseHeaders(405, -1);
            return;
        }

        int durationMs;
        try {
            durationMs = parseDurationMs(exchange.getRequestURI().getQuery());
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, ERROR_JSON);
            return;
        }

        sendJson(exchange, 200, "{\"durationMs\":" + durationMs + "}");
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);

        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }
}

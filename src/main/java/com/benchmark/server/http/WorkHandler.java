package com.benchmark.server.http;

import com.benchmark.workload.IdempotentWorkload;
import com.benchmark.workload.Workload;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Handler cho GET /work?durationMs=N: validate input rồi chạy {@link Workload} được inject qua constructor.
 *
 * Task M1.3: xem docs/lessons/M1-03-work-endpoint.md.
 * Task M2.3: xem docs/lessons/M2-03-wire-workload.md.
 */
final class WorkHandler implements HttpHandler {

    private static final String DURATION_MS_ERROR_JSON = "{\"error\":\"durationMs must be an integer between 0 and 100\"}";
    private static final String DURATION_MS_PARAMETER = "durationMs";
    private static final String IDEMPOTENCY_KEY_ERROR_JSON = "{\"error\":\"Idempotency-Key must be a long greater than 0\"}";
    /** Header client gửi để đánh dấu request; mọi lần gọi lại của một request mang cùng giá trị. */
    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    static final int DEFAULT_DURATION_MS = 5;
    static final int MAX_DURATION_MS = 100;

    private final Workload workload;

    /**
     * Task M2.3 bước 1 (khung do mentor thêm).
     *
     * @param workload việc nặng chạy cho mỗi request hợp lệ
     */
    WorkHandler(Workload workload) {
        this.workload = Objects.requireNonNull(workload, "workload");
    }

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
            sendJson(exchange, 400, DURATION_MS_ERROR_JSON);
            return;
        }

        if (!(workload instanceof IdempotentWorkload) || exchange.getRequestHeaders().get(IDEMPOTENCY_KEY_HEADER) == null) {
            workload.run(durationMs);
        } else {
            long requestId;
            try {
                requestId = Long.parseLong(exchange.getRequestHeaders().getFirst(IDEMPOTENCY_KEY_HEADER));
                if (requestId < 0) {
                    sendJson(exchange, 400, IDEMPOTENCY_KEY_ERROR_JSON);
                    return;
                }

                ((IdempotentWorkload) workload).run(durationMs, requestId);
            } catch (NumberFormatException e) {
                sendJson(exchange, 400, IDEMPOTENCY_KEY_ERROR_JSON);
                return;
            }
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

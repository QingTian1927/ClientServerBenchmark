package com.benchmark.server.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Bọc một handler khác để lỗi của nó luôn được ghi log và client luôn nhận được phản hồi.
 *
 * Task M1.2: xem docs/lessons/M1-02-exception-handling.md.
 */
final class ErrorHandlingHandler implements HttpHandler {

    private static final Logger LOGGER = Logger.getLogger(ErrorHandlingHandler.class.getName());
    private final HttpHandler delegate;

    ErrorHandlingHandler(HttpHandler delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            delegate.handle(exchange);
        } catch (Exception e) {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            LOGGER.log(Level.SEVERE, "Exception occurred: " + method + " " + path, e);

            if (exchange.getResponseCode() == -1) {
                byte[] body = "{\"error\":\"Internal Server Error\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(500, body.length);

                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            }
        } finally {
            exchange.close();
        }
    }
}

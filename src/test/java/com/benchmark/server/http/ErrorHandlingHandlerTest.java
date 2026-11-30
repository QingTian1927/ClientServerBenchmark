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
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Acceptance test của task M1.2. */
@Timeout(10)
class ErrorHandlingHandlerTest {

    private static final String ERROR_BODY = "{\"error\":\"Internal Server Error\"}";

    private final BlockingQueue<LogRecord> logs = new LinkedBlockingQueue<>();
    private final Logger logger = Logger.getLogger(ErrorHandlingHandler.class.getName());
    private final Handler logCollector = new Handler() {
        @Override
        public void publish(LogRecord record) {
            logs.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    private HttpServer server;

    @BeforeEach
    void setUp() throws IOException {
        logger.addHandler(logCollector);
        logger.setUseParentHandlers(false);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        logger.removeHandler(logCollector);
        logger.setUseParentHandlers(true);
    }

    @Test
    void delegateSucceeds_responseIsUnchangedAndNothingLogged() throws IOException {
        route("/ok", exchange -> {
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });

        Response response = get("/ok");

        assertEquals(200, response.status);
        assertEquals("ok", response.body);
        assertTrue(logs.isEmpty());
    }

    @Test
    void runtimeException_returns500Json() throws IOException {
        route("/boom", exchange -> {
            throw new IllegalStateException("db password is wrong");
        });

        Response response = get("/boom");

        assertEquals(500, response.status);
        assertEquals("application/json; charset=utf-8", response.contentType);
        assertEquals(ERROR_BODY, response.body);
    }

    @Test
    void ioException_returns500() throws IOException {
        route("/io", exchange -> {
            throw new IOException("disk failure");
        });

        assertEquals(500, get("/io").status);
    }

    @Test
    void errorBody_doesNotLeakExceptionMessage() throws IOException {
        route("/boom", exchange -> {
            throw new IllegalStateException("db password is wrong");
        });

        assertFalse(get("/boom").body.contains("password"));
    }

    @Test
    void exception_isLoggedWithCauseMethodAndPath() throws Exception {
        RuntimeException failure = new IllegalStateException("boom");
        route("/boom", exchange -> {
            throw failure;
        });

        get("/boom");

        LogRecord record = logs.poll(2, TimeUnit.SECONDS);
        assertNotNull(record, "expected a log record");
        assertSame(failure, record.getThrown());
        assertTrue(record.getMessage().contains("GET"), record.getMessage());
        assertTrue(record.getMessage().contains("/boom"), record.getMessage());
    }

    @Test
    void exceptionAfterResponseSent_keepsOriginalStatusAndLogs() throws Exception {
        route("/late", exchange -> {
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
            throw new IllegalStateException("failed after response");
        });

        Response response = get("/late");

        assertEquals(200, response.status);
        assertEquals("ok", response.body);
        assertNotNull(logs.poll(2, TimeUnit.SECONDS), "expected a log record");
    }

    @Test
    void serverKeepsServing_afterErrors() throws IOException {
        route("/boom", exchange -> {
            throw new IllegalStateException("boom");
        });

        for (int i = 0; i < 20; i++) {
            assertEquals(500, get("/boom").status, "request #" + i);
        }
    }

    @Test
    void nullDelegate_isRejectedImmediately() {
        assertThrows(NullPointerException.class, () -> new ErrorHandlingHandler(null));
    }

    private void route(String path, HttpHandler delegate) {
        server.createContext(path, new ErrorHandlingHandler(delegate));
    }

    private Response get(String path) throws IOException {
        URL url = new URL("http://127.0.0.1:" + server.getAddress().getPort() + path);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(2_000);
        connection.setReadTimeout(2_000);
        try {
            int status = connection.getResponseCode();
            InputStream stream = status < 400 ? connection.getInputStream() : connection.getErrorStream();
            return new Response(status, read(stream), connection.getHeaderField("Content-Type"));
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
        private final String contentType;

        private Response(int status, String body, String contentType) {
            this.status = status;
            this.body = body;
            this.contentType = contentType;
        }
    }
}

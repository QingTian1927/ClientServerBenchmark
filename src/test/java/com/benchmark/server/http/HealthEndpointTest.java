package com.benchmark.server.http;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Acceptance test của task M1.1. Gọi server thật qua mạng loopback. */
@Timeout(10)
class HealthEndpointTest {

    private static final String EXPECTED_BODY = "{\"status\":\"UP\"}";

    private HttpBenchmarkServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = new HttpBenchmarkServer(0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    @Test
    void getHealth_returns200WithJsonBody() throws IOException {
        Response response = call("GET", "/health");

        assertEquals(200, response.status);
        assertEquals(EXPECTED_BODY, response.body);
    }

    @Test
    void getHealth_setsContentTypeAndFixedContentLength() throws IOException {
        Response response = call("GET", "/health");

        assertEquals("application/json; charset=utf-8", response.contentType);
        assertEquals(String.valueOf(EXPECTED_BODY.getBytes(StandardCharsets.UTF_8).length),
                response.contentLength);
        assertNull(response.transferEncoding);
    }

    @Test
    void getHealth_withQueryString_returns200() throws IOException {
        assertEquals(200, call("GET", "/health?verbose=1").status);
    }

    @Test
    void getHealth_canBeCalledRepeatedly() throws IOException {
        for (int i = 0; i < 50; i++) {
            assertEquals(200, call("GET", "/health").status, "request #" + i);
        }
    }

    @Test
    void nonGetMethod_returns405WithAllowHeader() throws IOException {
        for (String method : new String[]{"POST", "PUT", "DELETE"}) {
            Response response = call(method, "/health");

            assertEquals(405, response.status, method);
            assertEquals("GET", response.allow, method);
        }
    }

    @Test
    void similarPaths_return404() throws IOException {
        for (String path : new String[]{"/healthz", "/health/", "/health/abc"}) {
            assertEquals(404, call("GET", path).status, path);
        }
    }

    @Test
    void getPort_returnsRealPort() {
        assertEquals(true, server.getPort() > 0);
    }

    @Test
    void getPort_beforeStart_throwsIllegalState() {
        HttpBenchmarkServer notStarted = new HttpBenchmarkServer(0);

        assertThrows(IllegalStateException.class, notStarted::getPort);
    }

    @Test
    void start_startsServerTwice_throwsIllegalState() throws IOException {
        int port = server.getPort();

        assertThrows(IllegalStateException.class, server::start);
        assertEquals(200, call(port, "GET", "/health").status);
    }

    @Test
    void stop_releasesPort() throws IOException {
        int port = server.getPort();
        server.stop();

        assertThrows(ConnectException.class, () -> call(port, "GET", "/health"));
    }

    @Test
    void stop_isSafeWhenNotStartedOrCalledTwice() {
        assertDoesNotThrow(() -> new HttpBenchmarkServer(0).stop());
        assertDoesNotThrow(() -> {
            server.stop();
            server.stop();
        });
    }

    private Response call(String method, String path) throws IOException {
        return call(server.getPort(), method, path);
    }

    private static Response call(int port, String method, String path) throws IOException {
        URL url = new URL("http://127.0.0.1:" + port + path);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(2_000);
        connection.setReadTimeout(2_000);
        connection.setRequestMethod(method);
        try {
            int status = connection.getResponseCode();
            InputStream stream = status < 400 ? connection.getInputStream() : connection.getErrorStream();
            return new Response(status, read(stream), connection);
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
        private final String contentLength;
        private final String transferEncoding;
        private final String allow;

        private Response(int status, String body, HttpURLConnection connection) {
            this.status = status;
            this.body = body;
            this.contentType = connection.getHeaderField("Content-Type");
            this.contentLength = connection.getHeaderField("Content-Length");
            this.transferEncoding = connection.getHeaderField("Transfer-Encoding");
            this.allow = connection.getHeaderField("Allow");
        }
    }
}

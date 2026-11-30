package com.benchmark.server.http;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Bước 2 của M1.3: gọi server thật. */
@Timeout(10)
class WorkEndpointTest {

    private static final String JSON = "application/json; charset=utf-8";
    private static final String ERROR_BODY =
            "{\"error\":\"durationMs must be an integer between 0 and 100\"}";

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
    void getWork_withoutParameter_usesDefault() throws IOException {
        Response response = call("GET", "/work");

        assertEquals(200, response.status);
        assertEquals(JSON, response.contentType);
        assertEquals("{\"durationMs\":5}", response.body);
    }

    @Test
    void getWork_withParameter_echoesValue() throws IOException {
        Response response = call("GET", "/work?durationMs=42");

        assertEquals(200, response.status);
        assertEquals("{\"durationMs\":42}", response.body);
    }

    @Test
    void getWork_withInvalidValue_returns400Json() throws IOException {
        for (String path : new String[]{"/work?durationMs=abc", "/work?durationMs=-1", "/work?durationMs=101"}) {
            Response response = call("GET", path);

            assertEquals(400, response.status, path);
            assertEquals(JSON, response.contentType, path);
            assertEquals(ERROR_BODY, response.body, path);
        }
    }

    @Test
    void nonGetMethod_returns405WithAllowHeader() throws IOException {
        Response response = call("POST", "/work");

        assertEquals(405, response.status);
        assertEquals("GET", response.allow);
    }

    @Test
    void similarPaths_return404() throws IOException {
        for (String path : new String[]{"/workx", "/work/", "/work/abc"}) {
            assertEquals(404, call("GET", path).status, path);
        }
    }

    private Response call(String method, String path) throws IOException {
        URL url = new URL("http://127.0.0.1:" + server.getPort() + path);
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
        private final String allow;

        private Response(int status, String body, HttpURLConnection connection) {
            this.status = status;
            this.body = body;
            this.contentType = connection.getHeaderField("Content-Type");
            this.allow = connection.getHeaderField("Allow");
        }
    }
}

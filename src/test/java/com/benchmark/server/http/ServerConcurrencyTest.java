package com.benchmark.server.http;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Bước 2 của M2.1: server xử lý request trên thread pool. */
@Timeout(10)
class ServerConcurrencyTest {

    private static final String WORKER_PREFIX = "http-worker-";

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
    void slowClient_doesNotBlockOtherRequests() throws IOException, InterruptedException {
        try (Socket slowClient = new Socket("127.0.0.1", server.getPort())) {
            OutputStream out = slowClient.getOutputStream();
            // Chỉ gửi dòng đầu, không gửi dòng trống kết thúc header: server phải ngồi chờ.
            out.write("GET /health HTTP/1.1\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            Thread.sleep(200);

            assertEquals(200, getHealthStatus());
        }
    }

    @Test
    void requests_runOnNamedWorkerThreads() throws IOException {
        assertEquals(200, getHealthStatus());

        assertFalse(liveWorkers().isEmpty(), "no live thread named " + WORKER_PREFIX + "*");
    }

    @Test
    void stop_terminatesWorkerThreads() throws IOException, InterruptedException {
        assertEquals(200, getHealthStatus());
        assertFalse(liveWorkers().isEmpty(), "no live thread named " + WORKER_PREFIX + "*");

        server.stop();

        long deadline = System.nanoTime() + 2_000_000_000L;
        while (!liveWorkers().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(liveWorkers().isEmpty(), "workers still alive: " + liveWorkers());
    }

    @Test
    void startAfterStop_servesAgain() throws IOException {
        server.stop();
        server.start();

        assertEquals(200, getHealthStatus());
    }

    private int getHealthStatus() throws IOException {
        URL url = new URL("http://127.0.0.1:" + server.getPort() + "/health");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(2_000);
        connection.setReadTimeout(2_000);
        try {
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }

    private static List<Thread> liveWorkers() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith(WORKER_PREFIX) && thread.isAlive())
                .collect(Collectors.toList());
    }
}

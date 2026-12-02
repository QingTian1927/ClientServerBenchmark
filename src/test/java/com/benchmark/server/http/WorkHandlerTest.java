package com.benchmark.server.http;

import com.benchmark.workload.CpuWorkload;
import com.benchmark.workload.Workload;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.3: WorkHandler chạy Workload được truyền vào, đúng lúc và đúng điều kiện. */
@Timeout(15)
class WorkHandlerTest {

    private static final String ERROR_BODY =
            "{\"error\":\"durationMs must be an integer between 0 and 100\"}";

    /** Các lần workload giả được gọi, kèm durationMs. */
    private final List<Integer> durations = new CopyOnWriteArrayList<>();

    private final Logger errorLogger = Logger.getLogger(ErrorHandlingHandler.class.getName());
    private boolean previousUseParentHandlers;
    private HttpServer server;

    @BeforeEach
    void silenceExpectedErrorLogs() {
        previousUseParentHandlers = errorLogger.getUseParentHandlers();
        errorLogger.setUseParentHandlers(false);
    }

    @AfterEach
    void tearDown() {
        errorLogger.setUseParentHandlers(previousUseParentHandlers);
        if (server != null) {
            server.stop(0);
        }
    }

    // ---- Bước 1 ----

    @Test
    void nullWorkload_isRejectedImmediately() {
        assertThrows(NullPointerException.class, () -> new WorkHandler(null));
    }

    // ---- Bước 2 ----

    @Test
    void validRequest_runsWorkloadOnceWithRequestedDuration() throws IOException {
        serve(durations::add);

        Response response = call(port(), "GET", "/work?durationMs=42");

        assertEquals(200, response.status);
        assertEquals("{\"durationMs\":42}", response.body);
        assertEquals(Collections.singletonList(42), durations);
    }

    @Test
    void noParameter_runsWorkloadWithDefaultDuration() throws IOException {
        serve(durations::add);

        assertEquals(200, call(port(), "GET", "/work").status);

        assertEquals(Collections.singletonList(5), durations);
    }

    @Test
    void invalidInput_returns400AndDoesNotRunWorkload() throws IOException {
        serve(durations::add);

        for (String path : new String[]{"/work?durationMs=abc", "/work?durationMs=-1", "/work?durationMs=101"}) {
            Response response = call(port(), "GET", path);

            assertEquals(400, response.status, path);
            assertEquals(ERROR_BODY, response.body, path);
        }
        assertTrue(durations.isEmpty(), "workload ran for invalid input: " + durations);
    }

    @Test
    void nonGetMethod_doesNotRunWorkload() throws IOException {
        serve(durations::add);

        assertEquals(405, call(port(), "POST", "/work").status);

        assertTrue(durations.isEmpty(), "workload ran: " + durations);
    }

    @Test
    void unknownPath_doesNotRunWorkload() throws IOException {
        serve(durations::add);

        assertEquals(404, call(port(), "GET", "/work/abc").status);

        assertTrue(durations.isEmpty(), "workload ran: " + durations);
    }

    /** Lỗi của workload là lỗi của server: phải ra 500, không được bị nuốt thành 400 của client. */
    @Test
    void workloadFailure_returns500_notBadRequest() throws IOException {
        serve(durationMs -> {
            throw new IllegalArgumentException("secret boom");
        });

        Response response = call(port(), "GET", "/work?durationMs=10");

        assertEquals(500, response.status);
        assertFalse(response.body.contains("secret"), response.body);
    }

    @Test
    void response_isSentOnlyAfterWorkloadFinishes() throws IOException {
        serve(durationMs -> sleepQuietly(150));

        long start = System.nanoTime();
        assertEquals(200, call(port(), "GET", "/work?durationMs=10").status);
        double elapsedMs = (System.nanoTime() - start) / 1_000_000.0;

        assertTrue(elapsedMs >= 140, "elapsed ms = " + elapsedMs);
    }

    // ---- Bước 3 ----

    @Test
    void cpuWorkload_canBeUsedAsWorkload() {
        assertTrue(Workload.class.isAssignableFrom(CpuWorkload.class));
    }

    @Test
    void realServer_workRequestTakesAtLeastRequestedTime() throws IOException {
        HttpBenchmarkServer realServer = new HttpBenchmarkServer(0);
        realServer.start();
        try {
            long start = System.nanoTime();
            assertEquals(200, call(realServer.getPort(), "GET", "/work?durationMs=60").status);
            double elapsedMs = (System.nanoTime() - start) / 1_000_000.0;

            assertTrue(elapsedMs >= 55, "elapsed ms = " + elapsedMs + " (workload chưa được gắn vào server?)");
        } finally {
            realServer.stop();
        }
    }

    // ---- helper ----

    private void serve(Workload workload) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(HttpBenchmarkServer.WORK_PATH, new ErrorHandlingHandler(new WorkHandler(workload)));
        server.start();
    }

    private int port() {
        return server.getAddress().getPort();
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Response call(int port, String method, String path) throws IOException {
        URL url = new URL("http://127.0.0.1:" + port + path);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(2_000);
        connection.setReadTimeout(5_000);
        connection.setRequestMethod(method);
        try {
            int status = connection.getResponseCode();
            InputStream stream = status < 400 ? connection.getInputStream() : connection.getErrorStream();
            return new Response(status, read(stream));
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

        private Response(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }
}

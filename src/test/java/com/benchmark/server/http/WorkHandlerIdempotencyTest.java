package com.benchmark.server.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.benchmark.workload.IdempotentWorkload;
import com.benchmark.workload.TimedWorkload;
import com.benchmark.workload.Workload;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Header Idempotency-Key: WorkHandler chuyển mã của client xuống workload biết dùng nó. */
@Timeout(15)
class WorkHandlerIdempotencyTest {

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final Logger errorLogger = Logger.getLogger(ErrorHandlingHandler.class.getName());
    private boolean previousUseParentHandlers;
    private HttpServer server;

    /** Workload biết nhận mã request: ghi lại "keyed:duration:id". */
    private final IdempotentWorkload keyedWorkload = new IdempotentWorkload() {
        @Override
        public void run(int durationMs) {
            calls.add("plain:" + durationMs);
        }

        @Override
        public void run(int durationMs, long requestId) {
            calls.add("keyed:" + durationMs + ":" + requestId);
        }
    };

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

    @Test
    void headerIsPassedToAnIdempotentWorkload() throws Exception {
        serve(keyedWorkload);

        int status = get("/work?durationMs=7", "12345");

        assertEquals(200, status);
        assertEquals(List.of("keyed:7:12345"), calls);
    }

    /** Server thật bọc workload trong TimedWorkload; mã vẫn phải đến được workload bên trong. */
    @Test
    void headerStillReachesTheWorkloadThroughTimedWorkload() throws Exception {
        serve(new TimedWorkload(keyedWorkload, System::nanoTime));

        int status = get("/work?durationMs=7", "12345");

        assertEquals(200, status);
        assertEquals(List.of("keyed:7:12345"), calls);
    }

    @Test
    void sameKeyTwiceReachesTheWorkloadWithTheSameId() throws Exception {
        serve(keyedWorkload);

        get("/work?durationMs=5", "99");
        get("/work?durationMs=5", "99");

        assertEquals(List.of("keyed:5:99", "keyed:5:99"), calls);
    }

    @Test
    void withoutTheHeaderThePlainRunIsUsed() throws Exception {
        serve(keyedWorkload);

        int status = get("/work?durationMs=7", null);

        assertEquals(200, status);
        assertEquals(List.of("plain:7"), calls);
    }

    @Test
    void headerIsIgnoredByAWorkloadThatCannotUseIt() throws Exception {
        Workload plainOnly = durationMs -> calls.add("plain:" + durationMs);
        serve(plainOnly);

        int status = get("/work?durationMs=7", "12345");

        assertEquals(200, status);
        assertEquals(List.of("plain:7"), calls);
    }

    @Test
    void badKeyIsRejectedWith400AndTheWorkloadDoesNotRun() throws Exception {
        serve(keyedWorkload);

        for (String bad : List.of("abc", "-5", "1.5", "99999999999999999999")) {
            assertEquals(400, get("/work?durationMs=7", bad), "key=" + bad);
        }
        assertTrue(calls.isEmpty(), "workload không được chạy với key sai: " + calls);
    }

    private void serve(Workload workload) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(HttpBenchmarkServer.WORK_PATH, new ErrorHandlingHandler(new WorkHandler(workload)));
        server.start();
    }

    private int get(String path, String key) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path));
        if (key != null) {
            request.header(WorkHandler.IDEMPOTENCY_KEY_HEADER, key);
        }
        return HttpClient.newHttpClient()
                .send(request.GET().build(), HttpResponse.BodyHandlers.discarding())
                .statusCode();
    }
}

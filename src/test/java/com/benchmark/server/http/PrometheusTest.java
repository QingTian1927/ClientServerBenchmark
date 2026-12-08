package com.benchmark.server.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Bài X-01 chặng A: bảng số cho Prometheus. */
@Timeout(30)
class PrometheusTest {

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void metric_isATypeLineAndAValueLine() {
        assertEquals("# TYPE work_in_flight gauge\nwork_in_flight 2\n",
                PrometheusText.metric("work_in_flight", "gauge", 2));
        assertEquals("# TYPE x_total counter\nx_total 5000000000\n",
                PrometheusText.metric("x_total", "counter", 5_000_000_000L));
    }

    @Test
    void workMetrics_usesTheRightTypeAndValue() {
        ServerStats.Snapshot stats = new ServerStats.Snapshot(2, 9, 700, 31);

        assertEquals("# TYPE work_completed_total counter\nwork_completed_total 700\n"
                        + "# TYPE work_rejected_total counter\nwork_rejected_total 31\n"
                        + "# TYPE work_in_flight gauge\nwork_in_flight 2\n",
                PrometheusText.workMetrics(stats));
    }

    @Test
    void endpoint_showsWorkAndPoolNumbers() throws Exception {
        HttpBenchmarkServer server = new HttpBenchmarkServer(0, durationMs -> { });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();
            assertEquals(200, get(base + "/work?durationMs=1").statusCode());

            // Bộ đếm tăng ngay SAU khi response được gửi, nên đọc lại vài lần.
            HttpResponse<String> response = get(base + "/prometheus");
            for (int i = 0; i < 50 && !response.body().contains("work_completed_total 1\n"); i++) {
                Thread.sleep(20);
                response = get(base + "/prometheus");
            }

            assertEquals(200, response.statusCode());
            String body = response.body();
            assertTrue(body.contains("work_completed_total 1\n"), body);
            assertTrue(body.contains("work_rejected_total 0\n"), body);
            assertTrue(body.contains("pool_queue_size "), body);
            assertTrue(body.contains("pool_threads_by_state{state=\"RUNNABLE\"} "), body);
        } finally {
            server.stop();
        }
    }

    private HttpResponse<String> get(String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

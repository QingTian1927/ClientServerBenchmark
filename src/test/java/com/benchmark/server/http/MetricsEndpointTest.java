package com.benchmark.server.http;

import com.benchmark.metrics.ProcessMetrics;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M4.4: endpoint /metrics. */
class MetricsEndpointTest {

    @Test
    void metrics_returnsTheServerProcessNumbers() throws Exception {
        HttpBenchmarkServer server = new HttpBenchmarkServer(0, durationMs -> { });
        server.start();
        try {
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getPort() + "/metrics")).build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());
            ProcessMetrics metrics = ProcessMetrics.parse(response.body());
            assertTrue(metrics.cpuNanos() > 0);
            assertTrue(metrics.heapUsedBytes() > 0);
            assertTrue(metrics.processors() >= 1);
        } finally {
            server.stop();
        }
    }
}

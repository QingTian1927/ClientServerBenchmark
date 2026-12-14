package com.benchmark.server.http;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** /prometheus có thêm số liệu do bên ngoài cung cấp (ví dụ thời gian của workload). */
@Timeout(30)
class ExtraMetricsEndpointTest {

    private final HttpClient http = HttpClient.newHttpClient();

    private String scrape(HttpBenchmarkServer server) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + server.getPort() + "/prometheus")).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString()).body();
    }

    @Test
    void endpointAppendsTheExtraMetricsAndKeepsTheBuiltInOnes() throws Exception {
        HttpBenchmarkServer server = new HttpBenchmarkServer(0, ms -> { }, 2,
                () -> "# TYPE extra_x counter\nextra_x 7\n");
        server.start();
        try {
            String body = scrape(server);
            assertTrue(body.contains("extra_x 7\n"), body);
            assertTrue(body.contains("work_completed_total"), body);
        } finally {
            server.stop();
        }
    }

    @Test
    void theSupplierIsAskedOnEveryScrape() throws Exception {
        int[] n = {0};
        HttpBenchmarkServer server = new HttpBenchmarkServer(0, ms -> { }, 2, () -> "scrape_n " + (++n[0]) + "\n");
        server.start();
        try {
            assertTrue(scrape(server).contains("scrape_n 1\n"));
            assertTrue(scrape(server).contains("scrape_n 2\n"));
        } finally {
            server.stop();
        }
    }

    @Test
    void withoutAnExtraSupplierNothingIsAdded() throws Exception {
        HttpBenchmarkServer server = new HttpBenchmarkServer(0, ms -> { }, 2);
        server.start();
        try {
            assertFalse(scrape(server).contains("extra_x"));
        } finally {
            server.stop();
        }
    }
}

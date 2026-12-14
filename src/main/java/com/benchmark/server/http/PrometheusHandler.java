package com.benchmark.server.http;

import com.benchmark.metrics.ProcessMetrics;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Supplier;

/** GET /prometheus: bảng số cho Prometheus đọc. */
final class PrometheusHandler implements HttpHandler {

    private final ServerStats stats;
    private final ThreadPoolExecutor pool;
    private final String threadPrefix;
    private final Supplier<String> extraMetrics;

    PrometheusHandler(ServerStats stats, ThreadPoolExecutor pool, String threadPrefix) {
        this(stats, pool, threadPrefix, () -> "");
    }

    /** @param extraMetrics số liệu thêm (đã ở định dạng chữ của Prometheus), được hỏi lại mỗi lần có người đọc */
    PrometheusHandler(ServerStats stats, ThreadPoolExecutor pool, String threadPrefix, Supplier<String> extraMetrics) {
        this.stats = stats;
        this.pool = pool;
        this.threadPrefix = threadPrefix;
        this.extraMetrics = extraMetrics;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!HttpBenchmarkServer.PROMETHEUS_PATH.equals(exchange.getRequestURI().getPath())) {
            exchange.sendResponseHeaders(404, -1);
            return;
        }
        if (!"GET".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET");
            exchange.sendResponseHeaders(405, -1);
            return;
        }

        byte[] body = render().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; version=0.0.4; charset=utf-8");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }

    private String render() {
        ProcessMetrics process = ProcessMetrics.read();
        StringBuilder text = new StringBuilder();
        text.append(PrometheusText.workMetrics(stats.snapshot()));

        // Trạng thái pool. Chính request /prometheus này cũng đang chiếm một thread.
        text.append(PrometheusText.metric("pool_threads", "gauge", pool.getPoolSize()));
        text.append(PrometheusText.metric("pool_active_threads", "gauge", pool.getActiveCount()));
        text.append(PrometheusText.metric("pool_queue_size", "gauge", pool.getQueue().size()));

        // Số thread theo trạng thái, phân biệt bằng "nhãn" state="...".
        Map<Thread.State, Integer> states = ThreadStates.countByState(threadPrefix);
        text.append("# TYPE pool_threads_by_state gauge\n");
        for (Thread.State state : Thread.State.values()) {
            text.append("pool_threads_by_state{state=\"").append(state).append("\"} ")
                    .append(states.getOrDefault(state, 0)).append('\n');
        }

        text.append(PrometheusText.metric("process_cpu_millis_total", "counter", process.cpuNanos() / 1_000_000));
        text.append(PrometheusText.metric("jvm_heap_used_bytes", "gauge", process.heapUsedBytes()));
        text.append(PrometheusText.metric("jvm_gc_count_total", "counter", process.gcCount()));
        text.append(PrometheusText.metric("jvm_gc_millis_total", "counter", process.gcMillis()));
        text.append(extraMetrics.get());
        return text.toString();
    }
}

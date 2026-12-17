package com.benchmark.server.http;

import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Đếm số phản hồi theo mã trạng thái HTTP của một đường (gắn bằng {@code context.getFilters().add(...)}).
 *
 * <p>Dùng để biết lỗi phía client là mã nào: 503 do vượt giới hạn chạy cùng lúc, 500 do lỗi workload, hay mã khác.
 * Mã {@code -1} (handler chưa gửi header nào khi xong) được ghi nhãn {@code none}.
 */
final class ResponseCodeCounter extends Filter {

    private final Map<Integer, LongAdder> counts = new ConcurrentHashMap<>();

    @Override
    public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
        try {
            chain.doFilter(exchange);
        } finally {
            counts.computeIfAbsent(exchange.getResponseCode(), code -> new LongAdder()).increment();
        }
    }

    @Override
    public String description() {
        return "counts responses by status code";
    }

    /** Số liệu theo định dạng chữ của Prometheus: {@code http_responses_total{code="503"} N}, sắp theo mã. */
    String prometheusText() {
        StringBuilder text = new StringBuilder("# TYPE http_responses_total counter\n");
        counts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> text.append("http_responses_total{code=\"")
                        .append(e.getKey() == -1 ? "none" : e.getKey().toString())
                        .append("\"} ").append(e.getValue().sum()).append('\n'));
        return text.toString();
    }
}

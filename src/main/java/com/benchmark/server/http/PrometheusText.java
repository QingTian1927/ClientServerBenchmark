package com.benchmark.server.http;

/**
 * Viết số liệu theo định dạng chữ mà Prometheus đọc được.
 *
 * Bài X-01 chặng A: xem docs/lessons/X-01-prometheus.md.
 */
final class PrometheusText {

    private PrometheusText() {
    }

    /**
     * Một số liệu gồm đúng hai dòng, mỗi dòng kết thúc bằng '\n':
     * <pre>
     * # TYPE work_in_flight gauge
     * work_in_flight 2
     * </pre>
     *
     * @param type "counter" hoặc "gauge"
     */
    static String metric(String name, String type, long value) {
        return "# TYPE " + name + " " + type + "\n" + name + " " + value + "\n";
    }

    /**
     * Ba số liệu của /work, theo thứ tự: {@code work_completed_total}, {@code work_rejected_total},
     * {@code work_in_flight}. Hậu tố _total là quy ước đặt tên cho counter.
     */
    static String workMetrics(ServerStats.Snapshot stats) {

        return metric("work_completed_total", "counter", stats.completed)
                + metric("work_rejected_total", "counter", stats.rejected)
                + metric("work_in_flight", "gauge", stats.inFlight);
    }
}

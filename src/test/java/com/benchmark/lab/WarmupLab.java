package com.benchmark.lab;

import com.benchmark.client.LoadGenerator;
import com.benchmark.client.WorkClient;
import com.benchmark.report.Percentiles;
import com.benchmark.server.http.HttpBenchmarkServer;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;

/**
 * Thí nghiệm M4.2: cùng một tải chạy 6 lần liên tiếp, mỗi lần 1 giây, trên server vừa bật.
 * Client và server chung một JVM nên cả hai cùng "nguội" lúc đầu. Đoán trước: lần nào chậm nhất?
 */
public final class WarmupLab {

    public static void main(String[] args) throws Exception {
        HttpBenchmarkServer server = new HttpBenchmarkServer(0);
        server.start();
        try {
            LoadGenerator generator = new LoadGenerator(new WorkClient(
                    URI.create("http://127.0.0.1:" + server.getPort()), Duration.ofSeconds(2), Duration.ofSeconds(2)));
            for (int run = 1; run <= 6; run++) {
                LoadGenerator.LoadResult result = generator.run(200, Duration.ofSeconds(1), 5, 100);
                System.out.printf(Locale.ROOT, "lần %d: p50=%.1f ms  p99=%.1f ms  lỗi=%d%n", run,
                        Percentiles.nearestRank(result.snapshot().latenciesNanos(), 50) / 1e6,
                        Percentiles.nearestRank(result.snapshot().latenciesNanos(), 99) / 1e6,
                        result.sent() - result.snapshot().count(com.benchmark.client.Outcome.SUCCESS));
            }
        } finally {
            server.stop();
        }
    }
}

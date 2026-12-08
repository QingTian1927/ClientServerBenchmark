package com.benchmark.lab;

import com.benchmark.client.LoadGenerator;
import com.benchmark.client.Outcome;
import com.benchmark.client.RequestResult;
import com.benchmark.client.WorkClient;
import com.benchmark.server.http.HttpBenchmarkServer;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

/**
 * Thí nghiệm M3.3: bốn cách tạo tải lên cùng một server có workload ngủ 10 ms.
 *
 * Chạy: java -cp out/build/classes:out/build/test-classes com.benchmark.lab.LoadLab [targetRps]
 * (mặc định 150 RPS trong 3 giây). Server là server thật của dự án, trong cùng JVM với client, nên số đo chỉ để
 * so sánh các cách với nhau, không phải đo hiệu năng server.
 */
public final class LoadLab {

    private static final int SECONDS = 3;
    private static final int WORK_MS = 10;

    public static void main(String[] args) throws Exception {
        int targetRps = args.length > 0 ? Integer.parseInt(args[0]) : 150;
        HttpBenchmarkServer server = new HttpBenchmarkServer(0, ms -> sleep(WORK_MS));
        server.start();
        try {
            WorkClient client = new WorkClient(URI.create("http://127.0.0.1:" + server.getPort()),
                    Duration.ofSeconds(2), Duration.ofSeconds(2));
            for (int i = 0; i < 50; i++) {
                client.get(1); // khởi động kết nối và JIT
            }
            System.out.println("mục tiêu " + targetRps + " RPS trong " + SECONDS + " giây, workload ngủ " + WORK_MS + " ms");
            System.out.printf("%-44s %6s %9s %8s %7s %9s %9s%n",
                    "cách", "gửi", "đạt RPS", "503", "lỗi khác", "p50 ms", "p95 ms");
            closedLoopSleepAfter(client, targetRps);
            closedLoopPaced(client, targetRps);
            closedLoopThreads(client, 4);
            openLoop(client, targetRps);
        } finally {
            server.stop();
        }
    }

    /** A: một thread, gửi xong chờ response rồi ngủ đủ một chu kỳ ("sleep-loop" ngây thơ). */
    private static void closedLoopSleepAfter(WorkClient client, int rps) throws Exception {
        long interval = 1_000_000_000L / rps;
        List<RequestResult> results = new ArrayList<>();
        long start = System.nanoTime();
        long end = start + SECONDS * 1_000_000_000L;
        while (System.nanoTime() < end) {
            results.add(client.get(1));
            LockSupport.parkNanos(interval);
        }
        report("A: 1 thread, get() rồi ngủ một chu kỳ", results, System.nanoTime() - start);
    }

    /** B: một thread, canh theo lịch (giờ gửi thứ k = start + k * chu kỳ), nhưng vẫn chờ response mỗi request. */
    private static void closedLoopPaced(WorkClient client, int rps) throws Exception {
        long interval = 1_000_000_000L / rps;
        List<RequestResult> results = new ArrayList<>();
        long start = System.nanoTime();
        long end = start + SECONDS * 1_000_000_000L;
        long next = start;
        while (System.nanoTime() < end) {
            long wait = next - System.nanoTime();
            if (wait > 0) {
                LockSupport.parkNanos(wait);
            }
            results.add(client.get(1));
            next += interval;
        }
        report("B: 1 thread, theo lịch, vẫn chờ response", results, System.nanoTime() - start);
    }

    /** C: N thread, mỗi thread gửi liên tục không nghỉ ("closed loop" nhiều thread). */
    private static void closedLoopThreads(WorkClient client, int threads) throws Exception {
        List<RequestResult> results = Collections.synchronizedList(new ArrayList<>());
        long start = System.nanoTime();
        long end = start + SECONDS * 1_000_000_000L;
        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            workers[t] = new Thread(() -> {
                try {
                    while (System.nanoTime() < end) {
                        results.add(client.get(1));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            workers[t].start();
        }
        for (Thread worker : workers) {
            worker.join();
        }
        report("C: " + threads + " thread, gửi liên tục, chờ response", results, System.nanoTime() - start);
    }

    /** D: LoadGenerator (open loop): bộ hẹn giờ phát theo nhịp, sendAsync, không chờ response. */
    private static void openLoop(WorkClient client, int rps) throws Exception {
        long start = System.nanoTime();
        LoadGenerator.LoadResult result = new LoadGenerator(client).run(rps, Duration.ofSeconds(SECONDS), 1, 100);
        long elapsed = System.nanoTime() - start;
        List<Long> latencies = new ArrayList<>(result.snapshot().latenciesNanos());
        Collections.sort(latencies);
        long success = result.snapshot().count(Outcome.SUCCESS);
        long http = result.snapshot().count(Outcome.HTTP_ERROR);
        long other = result.snapshot().total() - success - http;
        System.out.printf("%-44s %6d %9.1f %8d %7d %9.1f %9.1f%n", "D: LoadGenerator (open loop, sendAsync)",
                result.sent(), success / (elapsed / 1e9), http, other, pct(latencies, 50), pct(latencies, 95));
    }

    private static void report(String name, List<RequestResult> results, long elapsedNanos) {
        List<Long> latencies = new ArrayList<>();
        long success = 0;
        long http = 0;
        for (RequestResult r : results) {
            latencies.add(r.latencyNanos());
            if (r.outcome() == Outcome.SUCCESS) {
                success++;
            } else if (r.outcome() == Outcome.HTTP_ERROR) {
                http++;
            }
        }
        Collections.sort(latencies);
        System.out.printf("%-44s %6d %9.1f %8d %7d %9.1f %9.1f%n", name, results.size(),
                success / (elapsedNanos / 1e9), http, results.size() - success - http, pct(latencies, 50),
                pct(latencies, 95));
    }

    private static double pct(List<Long> sortedNanos, int percent) {
        if (sortedNanos.isEmpty()) {
            return Double.NaN;
        }
        int index = (int) Math.min(sortedNanos.size() - 1, Math.ceil(percent / 100.0 * sortedNanos.size()) - 1);
        return sortedNanos.get(Math.max(0, index)) / 1e6;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

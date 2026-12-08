package com.benchmark.report;

import com.benchmark.client.LoadGenerator;
import com.benchmark.client.WorkClient;
import com.benchmark.metrics.ProcessMetrics;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** SweepMain [các mức rps] [giây mỗi mức] [giây làm nóng] [url], ví dụ: SweepMain 100,400,1000 10 5 */
public final class SweepMain {

    private static final int WORK_DURATION_MS = 5;
    private static final int MAX_IN_FLIGHT = 100;
    private static final Path CSV_FILE = Path.of("results", "benchmark.csv");
    private static final Path SERVER_FILE = Path.of("results", "server.csv");

    private SweepMain() {
    }

    public static void main(String[] args) throws InterruptedException, IOException {
        List<Integer> levels = Sweep.parseLevels(args.length > 0 ? args[0] : "100,400,1000");
        Duration measure = Duration.ofSeconds(args.length > 1 ? Integer.parseInt(args[1]) : 10);
        Duration warmup = Duration.ofSeconds(args.length > 2 ? Integer.parseInt(args[2]) : 5);
        URI url = URI.create(args.length > 3 ? args[3] : "http://127.0.0.1:8080");

        LoadGenerator generator = new LoadGenerator(
                new WorkClient(url, Duration.ofSeconds(2), Duration.ofSeconds(2)));

        System.out.println("levels=" + levels + ", warmup=" + warmup.toSeconds() + "s, mỗi mức "
                + measure.toSeconds() + "s, " + url);
        ServerUsageLog serverLog = new ServerUsageLog(url, SERVER_FILE);
        boolean[] warmingUp = {!warmup.isZero()}; // lần gọi đầu tiên là làm nóng, không ghi
        Sweep.run((rps, duration) -> {
            System.out.println("đang chạy " + rps + " rps trong " + duration.toSeconds() + "s ...");
            ProcessMetrics before = serverLog.read();
            LoadGenerator.LoadResult result = generator.run(rps, duration, WORK_DURATION_MS, MAX_IN_FLIGHT);
            if (warmingUp[0]) {
                warmingUp[0] = false;
            } else {
                serverLog.record(rps, before);
            }
            return result;
        }, levels, warmup, measure, CSV_FILE);
        System.out.println("xong, xem " + CSV_FILE + " và " + SERVER_FILE);
    }
}

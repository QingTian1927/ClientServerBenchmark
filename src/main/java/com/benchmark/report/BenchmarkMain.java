package com.benchmark.report;

import com.benchmark.client.LoadGenerator;
import com.benchmark.client.WorkClient;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

/** Chạy tải vào một server đang chạy rồi in tổng hợp: BenchmarkMain [rps] [giây] [maxInFlight] [url]. */
public final class BenchmarkMain {

    private static final int WORK_DURATION_MS = 5;
    private static final Path CSV_FILE = Path.of("results", "benchmark.csv");

    private BenchmarkMain() {
    }

    public static void main(String[] args) throws InterruptedException, IOException {
        int rps = args.length > 0 ? Integer.parseInt(args[0]) : 100;
        int seconds = args.length > 1 ? Integer.parseInt(args[1]) : 10;
        int maxInFlight = args.length > 2 ? Integer.parseInt(args[2]) : 100;
        URI url = URI.create(args.length > 3 ? args[3] : "http://127.0.0.1:8080");

        WorkClient client = new WorkClient(url, Duration.ofSeconds(2), Duration.ofSeconds(2));
        System.out.printf("target=%d rps, %d s, maxInFlight=%d, %s%n", rps, seconds, maxInFlight, url);
        LoadGenerator.LoadResult result = new LoadGenerator(client)
                .run(rps, Duration.ofSeconds(seconds), WORK_DURATION_MS, maxInFlight);
        Summary summary = new Summary(result);
        System.out.print(summary.toText());
        CsvReport.append(CSV_FILE, CsvReport.row(rps, summary));
        System.out.println("đã ghi thêm vào " + CSV_FILE);
    }
}

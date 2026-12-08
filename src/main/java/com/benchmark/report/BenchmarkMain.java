package com.benchmark.report;

import com.benchmark.client.LoadGenerator;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Chạy tải vào một server đang chạy rồi in tổng hợp: BenchmarkMain [rps] [giây] [maxInFlight] [url].
 * URL {@code http://...} gửi bằng HTTP, {@code grpc://host:port} gửi bằng gRPC.
 */
public final class BenchmarkMain {

    private static final int WORK_DURATION_MS = 5;

    private BenchmarkMain() {
    }

    public static void main(String[] args) throws InterruptedException, IOException {
        int rps = args.length > 0 ? Integer.parseInt(args[0]) : 100;
        int seconds = args.length > 1 ? Integer.parseInt(args[1]) : 10;
        int maxInFlight = args.length > 2 ? Integer.parseInt(args[2]) : 100;
        URI url = URI.create(args.length > 3 ? args[3] : "http://127.0.0.1:8080");

        Path csv = Clients.csvFile(url);
        System.out.printf("target=%d rps, %d s, maxInFlight=%d, %s%n", rps, seconds, maxInFlight, url);
        LoadGenerator.LoadResult result;
        try (Clients.Opened client = Clients.open(url)) {
            result = new LoadGenerator(client.client())
                    .run(rps, Duration.ofSeconds(seconds), WORK_DURATION_MS, maxInFlight);
        }
        Summary summary = new Summary(result);
        System.out.print(summary.toText());
        CsvReport.append(csv, CsvReport.row(rps, summary));
        System.out.println("đã ghi thêm vào " + csv);
    }
}

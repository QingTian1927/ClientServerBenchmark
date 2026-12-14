package com.benchmark.report;

import com.benchmark.client.Backoff;
import com.benchmark.client.LoadGenerator;
import com.benchmark.client.RetryBudget;
import com.benchmark.client.RetryingWorkClient;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntToLongFunction;

/**
 * Chạy tải vào một server đang chạy rồi in tổng hợp: BenchmarkMain [rps] [giây] [maxInFlight] [url].
 * URL {@code http://...} gửi bằng HTTP, {@code grpc://host:port} gửi bằng gRPC.
 * {@code -Dclient.maxRetries=N} (mặc định 0) bật gọi lại khi 503, timeout hoặc lỗi kết nối.
 * {@code -Dclient.backoffMillis=B} (mặc định 0 = gọi lại ngay) chờ theo {@link Backoff}: trần B, 2B, 4B, ... tối đa 10B.
 * {@code -Dclient.retryBudgetPercent=P} (mặc định -1 = không giới hạn) chỉ cho gọi lại tối đa P% số request.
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

        int maxRetries = Integer.getInteger("client.maxRetries", 0);

        long backoffMillis = Long.getLong("client.backoffMillis", 0L);
        IntToLongFunction delay = backoffMillis <= 0
                ? retryNumber -> 0L
                : retryNumber -> Backoff.delayMillis(
                        retryNumber, backoffMillis, 10 * backoffMillis, ThreadLocalRandom.current().nextDouble());

        int budgetPercent = Integer.getInteger("client.retryBudgetPercent", -1);
        RetryBudget budget = budgetPercent < 0 ? null : new RetryBudget(budgetPercent, 100);

        Path csv = Clients.csvFile(url);
        System.out.printf("target=%d rps, %d s, maxInFlight=%d, %s%n", rps, seconds, maxInFlight, url);
        LoadGenerator.LoadResult result;
        long attempts;
        try (Clients.Opened client = Clients.open(url)) {
            // maxRetries = 0 vẫn bọc: mỗi request gọi đúng một lần, và đếm được số lần gọi.
            RetryingWorkClient retrying = new RetryingWorkClient(client.client(), maxRetries, delay, budget);
            result = new LoadGenerator(retrying)
                    .run(rps, Duration.ofSeconds(seconds), WORK_DURATION_MS, maxInFlight);
            attempts = retrying.attempts();
        }
        Summary summary = new Summary(result);
        System.out.print(summary.toText());
        System.out.printf("maxRetries=%d backoffMillis=%d retryBudgetPercent=%d attempts=%d sent=%d dropped=%d%n",
                maxRetries, backoffMillis, budgetPercent, attempts, result.sent(), result.dropped());
        CsvReport.append(csv, CsvReport.row(rps, summary));
        System.out.println("đã ghi thêm vào " + csv);
    }
}

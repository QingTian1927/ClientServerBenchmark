package com.benchmark.report;

import com.benchmark.metrics.ProcessMetrics;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

/** Bọc một lần chạy tải: đọc /metrics trước và sau, ghi phần chênh vào CSV riêng. */
final class ServerUsageLog {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final URI metrics;
    private final Path file;

    ServerUsageLog(URI serverUrl, Path file) {
        this.metrics = URI.create(serverUrl + "/metrics");
        this.file = file;
    }

    ProcessMetrics read() throws InterruptedException {
        try {
            HttpResponse<String> response = http.send(
                    HttpRequest.newBuilder(metrics).timeout(Duration.ofSeconds(5)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException(metrics + " trả " + response.statusCode());
            }
            return ProcessMetrics.parse(response.body());
        } catch (IOException e) {
            throw new IllegalStateException("không đọc được " + metrics, e);
        }
    }

    void record(int rps, ProcessMetrics before) throws InterruptedException {
        ServerUsage usage = new ServerUsage(before, read());
        try {
            Files.createDirectories(file.getParent());
            if (Files.notExists(file)) {
                Files.writeString(file, ServerUsage.HEADER + "\n");
            }
            Files.writeString(file, usage.row(rps) + "\n", StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("không ghi được " + file, e);
        }
        System.out.println("server: " + ServerUsage.HEADER + " = " + usage.row(rps));
    }
}

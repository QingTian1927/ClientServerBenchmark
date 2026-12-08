package com.benchmark.server.grpc;

import com.benchmark.metrics.ProcessMetrics;
import com.benchmark.workload.CpuWorkload;
import com.sun.net.httpserver.HttpServer;
import io.grpc.Server;
import io.grpc.ServerBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Entry point: GrpcServerMain [port], mặc định 50051 (cổng quen dùng cho gRPC).
 * Mở thêm HTTP {@code /metrics} ở cổng {@code -Dmetrics.port} (mặc định 8081) để đo CPU như với HTTP server.
 */
public final class GrpcServerMain {

    private static final int DEFAULT_PORT = 50051;
    private static final int DEFAULT_METRICS_PORT = 8081;

    /** Giống HTTP server, để so sánh công bằng. */
    private static final int DEFAULT_MAX_CONCURRENT = 2;

    private GrpcServerMain() {
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        int maxConcurrent = Integer.getInteger("work.maxConcurrent", DEFAULT_MAX_CONCURRENT);

        // Mặc định gRPC dùng pool không giới hạn số thread. Đặt pool cố định như HTTP server:
        // số suất pha, cộng một thread để từ chối đơn thừa.
        ExecutorService workers = Executors.newFixedThreadPool(maxConcurrent + 1);
        Server server = ServerBuilder.forPort(port)
                .executor(workers)
                .addService(new BenchmarkGrpcService(new CpuWorkload(), maxConcurrent))
                .build()
                .start();

        startMetrics(Integer.getInteger("metrics.port", DEFAULT_METRICS_PORT));

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.shutdown();
            try {
                server.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            workers.shutdown();
        }));
        System.out.println("gRPC server listening on port " + server.getPort()
                + ", work.maxConcurrent=" + maxConcurrent);
        // Thread của gRPC là daemon, nên main phải chờ ở đây, không thì chương trình thoát ngay.
        server.awaitTermination();
    }

    /** Chỉ được gọi trước và sau mỗi mức tải, nên gần như không tốn thêm CPU. */
    private static void startMetrics(int port) throws IOException {
        HttpServer metrics = HttpServer.create(new InetSocketAddress(port), 0);
        metrics.createContext("/metrics", exchange -> {
            byte[] body = ProcessMetrics.read().toText().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        metrics.start();
    }
}

package com.benchmark.server.http;

import com.benchmark.workload.CpuWorkload;

import java.io.IOException;

/** Entry point: ServerMain [port], mặc định 8080. */
public final class ServerMain {

    private static final int DEFAULT_PORT = 8080;

    /**
     * Số request /work chạy cùng lúc khi chạy server thật. Chọn 2 theo phép đo với 1 CPU (thử 1, 2, 4, 8):
     * 1 làm phí CPU vì không có chỗ chờ; 4 và 8 không tăng thông lượng mà p95 cao hơn.
     * Khác {@link HttpBenchmarkServer#WORK_MAX_CONCURRENT}, là mặc định của lớp server dùng trong test.
     */
    private static final int DEFAULT_MAX_CONCURRENT = 2;

    /** Tắt thuật toán Nagle (bật TCP_NODELAY) cho kết nối của HttpServer. */
    private static final String NODELAY_PROPERTY = "sun.net.httpserver.nodelay";

    private ServerMain() {
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;

        // Phải đặt TRƯỚC khi tạo HttpServer: JDK chỉ đọc thuộc tính này một lần.
        // Truyền -Dsun.net.httpserver.nodelay=false để tắt khi muốn đo so sánh.
        if (System.getProperty(NODELAY_PROPERTY) == null) {
            System.setProperty(NODELAY_PROPERTY, "true");
        }

        // -Dwork.maxConcurrent=N để thử các giá trị khác khi tuning.
        int maxConcurrent = Integer.getInteger("work.maxConcurrent", DEFAULT_MAX_CONCURRENT);
        HttpBenchmarkServer server = new HttpBenchmarkServer(port, new CpuWorkload(), maxConcurrent);
        server.start();
        // Chạy khi JVM nhận tín hiệu tắt (Ctrl+C, SIGTERM).
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        System.out.println("HTTP server listening on port " + server.getPort()
                + ", work.maxConcurrent=" + maxConcurrent);
    }
}

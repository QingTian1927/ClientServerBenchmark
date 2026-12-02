package com.benchmark.server.http;

import com.benchmark.workload.CpuWorkload;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * HTTP server của Capstone, dùng com.sun.net.httpserver.HttpServer của JDK.
 *
 * Task M1.1: xem docs/lessons/M1-01-http-server.md, mục 6.
 */
public final class HttpBenchmarkServer {

    public static final String HEALTH_PATH = "/health";
    public static final String WORK_PATH = "/work";

    private static final int WORKER_THREADS = 4;
    private static final String WORKER_THREAD_PREFIX = "http-worker-";

    private final int requestedPort;
    private HttpServer server = null;
    private ExecutorService workers = null;

    /**
     * @param port port cần lắng nghe; 0 nghĩa là để OS chọn port trống
     */
    public HttpBenchmarkServer(int port) {
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("port must be between 0 and 65535: " + port);
        }
        this.requestedPort = port;
    }

    /** Bind port, đăng ký route "/health" và bắt đầu nhận request. */
    public void start() throws IOException {
        if (this.server != null) {
            throw new IllegalStateException("server already started");
        }

        HttpServer newServer = HttpServer.create(new InetSocketAddress(this.requestedPort), 0);
        ExecutorService newWorkers = Executors.newFixedThreadPool(WORKER_THREADS, new NamedThreadFactory(WORKER_THREAD_PREFIX));
        newServer.setExecutor(newWorkers);


        newServer.createContext(HEALTH_PATH, new ErrorHandlingHandler(new HealthHandler()));
        newServer.createContext(WORK_PATH, new ErrorHandlingHandler(new WorkHandler(new CpuWorkload())));

        newServer.start();
        this.server = newServer;
        this.workers = newWorkers;
    }

    /** Dừng server và giải phóng port. An toàn khi chưa start hoặc gọi nhiều lần. */
    public void stop() {
        if (this.server != null) {
            this.server.stop(0);
            this.workers.shutdown();

            this.server = null;
            this.workers = null;
        }
    }

    /**
     * @return port server đang thực sự lắng nghe
     * @throws IllegalStateException nếu server chưa chạy
     */
    public int getPort() {
        if (this.server == null) {
            throw new IllegalStateException("server not started");
        }
        return this.server.getAddress().getPort();
    }
}

package com.benchmark.server.http;

import com.benchmark.workload.CpuWorkload;
import com.benchmark.workload.Workload;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Supplier;

/**
 * HTTP server của Capstone, dùng com.sun.net.httpserver.HttpServer của JDK.
 *
 * Task M1.1: xem docs/lessons/M1-01-http-server.md, mục 6.
 */
public final class HttpBenchmarkServer {

    public static final String HEALTH_PATH = "/health";
    public static final String WORK_PATH = "/work";
    public static final String METRICS_PATH = "/metrics";
    public static final String PROMETHEUS_PATH = "/prometheus";

    /** Số request /work được chạy cùng lúc. Task M2.4: xem docs/lessons/M2-04-overload.md. */
    public static final int WORK_MAX_CONCURRENT = 4;

    private static final String WORKER_THREAD_PREFIX = "http-worker-";

    private final int requestedPort;
    private final Workload workload;
    private final int maxConcurrentWork;
    private final Supplier<String> extraMetrics;
    private final ServerStats stats = new ServerStats();
    private HttpServer server = null;
    private ExecutorService workers = null;

    /**
     * @param port port cần lắng nghe; 0 nghĩa là để OS chọn port trống
     */
    public HttpBenchmarkServer(int port) {
        this(port, new CpuWorkload());
    }

    /**
     * Task M2.4 (khung do mentor thêm): cho test truyền workload giả.
     *
     * @param workload việc nặng chạy cho mỗi request /work hợp lệ
     */
    public HttpBenchmarkServer(int port, Workload workload) {
        this(port, workload, WORK_MAX_CONCURRENT);
    }

    /**
     * @param maxConcurrentWork số request /work chạy cùng lúc, tối thiểu 1. Pool có thêm đúng một thread để
     *                          luôn còn người trả 503, /health và /metrics.
     */
    public HttpBenchmarkServer(int port, Workload workload, int maxConcurrentWork) {
        this(port, workload, maxConcurrentWork, () -> "");
    }

    /**
     * @param extraMetrics số liệu thêm cho /prometheus (định dạng chữ của Prometheus), hỏi lại mỗi lần có người đọc;
     *                     ví dụ thời gian chạy của workload
     */
    public HttpBenchmarkServer(int port, Workload workload, int maxConcurrentWork, Supplier<String> extraMetrics) {
        this.extraMetrics = Objects.requireNonNull(extraMetrics, "extraMetrics");
        if (maxConcurrentWork < 1) {
            throw new IllegalArgumentException("maxConcurrentWork must be at least 1: " + maxConcurrentWork);
        }
        this.maxConcurrentWork = maxConcurrentWork;
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("port must be between 0 and 65535: " + port);
        }
        this.requestedPort = port;
        this.workload = Objects.requireNonNull(workload, "workload");
    }

    /** Bind port, đăng ký route "/health" và bắt đầu nhận request. */
    public void start() throws IOException {
        if (this.server != null) {
            throw new IllegalStateException("server already started");
        }

        HttpServer newServer = HttpServer.create(new InetSocketAddress(this.requestedPort), 0);
        ExecutorService newWorkers = Executors.newFixedThreadPool(this.maxConcurrentWork + 1, new NamedThreadFactory(WORKER_THREAD_PREFIX));
        QueueWaitExecutor queueWait = new QueueWaitExecutor(newWorkers);
        ResponseCodeCounter responseCodes = new ResponseCodeCounter();
        newServer.setExecutor(queueWait);
        newServer.createContext(PROMETHEUS_PATH, new ErrorHandlingHandler(
                new PrometheusHandler(this.stats, (ThreadPoolExecutor) newWorkers, WORKER_THREAD_PREFIX,
                        () -> this.extraMetrics.get() + responseCodes.prometheusText() + queueWait.prometheusText())));

        newServer.createContext(HEALTH_PATH, new ErrorHandlingHandler(new HealthHandler()));
        newServer.createContext(METRICS_PATH, new ErrorHandlingHandler(new MetricsHandler()));
        newServer.createContext(
                WORK_PATH,
                new ErrorHandlingHandler(new ConcurrencyLimitHandler(
                        new WorkHandler(this.workload), this.maxConcurrentWork, this.stats
                        )
                )
        ).getFilters().add(responseCodes);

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

    /** Task M2.5 (khung do mentor thêm): số liệu của server, dùng chung cho mọi lần start. */
    ServerStats stats() {
        return this.stats;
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

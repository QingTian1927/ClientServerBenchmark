package com.benchmark.server.vertx;

import com.benchmark.workload.Workload;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.WorkerExecutor;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpServer;
import io.vertx.core.http.HttpServerRequest;

import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Bản Vert.x của server HTTP: cùng /health và /work, cùng giới hạn số request chạy cùng lúc.
 *
 * Event loop chỉ nhận request và quyết định; việc đốt CPU chạy ở worker pool riêng. Khung do mentor viết,
 * {@link #parseDurationMs} và {@link #handleWork} là của bạn.
 *
 * Task V-01: xem docs/lessons/V-01-vertx.md.
 */
public final class VertxBenchmarkServer implements AutoCloseable {

    static final int DEFAULT_DURATION_MS = 5;
    static final int MAX_DURATION_MS = 100;

    private static final String JSON = "application/json; charset=utf-8";
    private static final String BAD_DURATION = "{\"error\":\"durationMs must be an integer between 0 and 100\"}";

    private final Workload workload;
    private final Semaphore permits;
    private final Vertx vertx;
    private final WorkerExecutor workers;
    private HttpServer server;

    /**
     * @param maxConcurrent số request /work chạy cùng lúc, cũng là số thread của worker pool, tối thiểu 1
     * @param eventLoops    số thread event loop
     */
    public VertxBenchmarkServer(Workload workload, int maxConcurrent, int eventLoops) {
        if (maxConcurrent < 1 || eventLoops < 1) {
            throw new IllegalArgumentException("maxConcurrent and eventLoops must be at least 1");
        }
        this.workload = Objects.requireNonNull(workload, "workload");
        this.permits = new Semaphore(maxConcurrent);
        this.vertx = Vertx.vertx(new VertxOptions().setEventLoopPoolSize(eventLoops));
        this.workers = vertx.createSharedWorkerExecutor("work", maxConcurrent);
    }

    /** Mở cổng (0 = tự chọn) và chờ tới khi sẵn sàng nhận request. */
    public void start(int port) throws Exception {
        server = vertx.createHttpServer().requestHandler(this::route);
        server.listen(port).toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    public int port() {
        return server.actualPort();
    }

    @Override
    public void close() throws Exception {
        vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private void route(HttpServerRequest req) {
        switch (req.path()) {
            case "/health":
                if (req.method() != HttpMethod.GET) {
                    req.response().setStatusCode(405).putHeader("Allow", "GET").end();
                    return;
                }
                req.response().putHeader("Content-Type", JSON).end("{\"status\":\"UP\"}");
                break;
            case "/work":
                handleWork(req);
                break;
            default:
                req.response().setStatusCode(404).end();
        }
    }

    /**
     * Bước A: giá trị của tham số durationMs.
     *
     * @param raw chuỗi tham số, hoặc null nếu request không có tham số này
     * @return DEFAULT_DURATION_MS nếu raw là null, ngược lại là số nguyên trong khoảng 0..MAX_DURATION_MS
     * @throws IllegalArgumentException nếu raw không phải số nguyên hoặc ngoài khoảng
     */
    static int parseDurationMs(String raw) {
        if (raw == null) {
            return DEFAULT_DURATION_MS;
        }

        int durationMs;
        try {
            durationMs = Integer.parseInt(raw);
            if (durationMs < 0 || durationMs > MAX_DURATION_MS) {
                throw new IllegalArgumentException("Invalid duration ms: " + raw);
            }
            return durationMs;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid duration ms: " + raw);
        }
    }

    /**
     * Bước B: xử lý GET /work, chạy trên event loop nên KHÔNG được chặn.
     *
     * 1. Không phải GET: 405 và header Allow: GET.
     * 2. durationMs không hợp lệ: 400, body {"error":"durationMs must be an integer between 0 and 100"}.
     * 3. Hết thẻ (permits.tryAcquire() thất bại): 503, header Retry-After: 1, body {"error":"Server busy"}.
     * 4. Có thẻ: giao việc cho worker bằng workers.executeBlocking(...), xong thì trả thẻ rồi trả lời 200 với body
     *    {"durationMs":N}. Việc ném lỗi: trả thẻ và trả 500.
     *    Truyền tham số thứ hai {@code ordered = false}: mặc định (true) Vert.x chạy các việc lần lượt từng cái một,
     *    dù pool có 2 thread. Xem mục 4 của bài học.
     */
    private void handleWork(HttpServerRequest req) {
        if (req.method() != HttpMethod.GET) {
            req.response().setStatusCode(405).putHeader("Allow", "GET").end();
            return;
        }

        int durationMs;
        try {
            durationMs = parseDurationMs(req.getParam("durationMs"));
        } catch (IllegalArgumentException e) {
            req.response().setStatusCode(400)
                    .putHeader("Content-Type", JSON)
                    .end(BAD_DURATION);
            return;
        }

        if (!permits.tryAcquire()) {
            req.response().setStatusCode(503)
                    .putHeader("Retry-After", "1")
                    .putHeader("Content-Type", JSON)
                    .end("{\"error\":\"Server busy\"}");
            return;
        }

        workers.executeBlocking(() -> {
            workload.run(durationMs);
            return null;
        }, false).onComplete(ar -> {
            permits.release();

            if (ar.succeeded()) {
                req.response().putHeader("Content-Type", JSON)
                        .end("{\"durationMs\":" + durationMs + "}");
            } else {
                req.response().setStatusCode(500).end();
            }
        });
    }
}

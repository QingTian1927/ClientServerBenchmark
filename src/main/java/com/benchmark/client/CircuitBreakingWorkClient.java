package com.benchmark.client;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bọc một client khác bằng cầu dao.
 *
 * Cầu dao không cho gửi: trả ngay một kết quả lỗi tạo ở client ({@link Outcome#CONNECTION_ERROR}, mã 0), không gọi
 * server, và tăng {@link #blocked()}.
 *
 * Cầu dao cho gửi: gọi client bên trong; khi có kết quả thì báo cho cầu dao rồi trả nguyên kết quả đó.
 * Lỗi của server là: timeout, lỗi kết nối, hoặc mã HTTP từ 500 trở lên. Còn lại (kể cả 400) tính là server đang khoẻ.
 */
public final class CircuitBreakingWorkClient implements AsyncWorkClient {

    private final AsyncWorkClient delegate;
    private final CircuitBreaker breaker;
    private final AtomicLong blocked = new AtomicLong();

    public CircuitBreakingWorkClient(AsyncWorkClient delegate, CircuitBreaker breaker) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.breaker = Objects.requireNonNull(breaker, "breaker");
    }

    /** Số request bị cầu dao chặn ngay tại client. */
    public long blocked() {
        return blocked.get();
    }

    @Override
    public CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos) {
        if (!breaker.tryAcquire()) {
            blocked.incrementAndGet();
            return CompletableFuture.completedFuture(blockedResult(intendedStartNanos));
        }

        return delegate.getAsync(durationMs, intendedStartNanos).thenApply(result -> {
            if (isServerFailure(result)) {
                breaker.onFailure();
            } else {
                breaker.onSuccess();
            }
            return result;
        });
    }

    private RequestResult blockedResult(long intendedStartNanos) {
        return new RequestResult(Outcome.CONNECTION_ERROR, 0, Math.max(0, System.nanoTime() - intendedStartNanos));
    }

    private static boolean isServerFailure(RequestResult result) {
        return result.outcome() == Outcome.TIMEOUT
                || result.outcome() == Outcome.CONNECTION_ERROR
                || result.statusCode() >= 500;
    }
}

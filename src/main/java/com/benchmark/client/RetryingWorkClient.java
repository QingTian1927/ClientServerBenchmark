package com.benchmark.client;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntToLongFunction;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bọc một client khác và gọi lại (ngay, hoặc sau khi chờ) khi lỗi có thể thử lại (decorator, giống TimedWorkload phía server).
 *
 * Thử lại khi: HTTP 503, {@link Outcome#TIMEOUT}, {@link Outcome#CONNECTION_ERROR}.
 * Không thử lại: thành công, và mọi mã HTTP khác (400, 500, ...).
 *
 * Mỗi request gọi client bên trong nhiều nhất {@code 1 + maxRetries} lần và trả về kết quả của lần CUỐI.
 * Mọi lần gọi dùng cùng {@code durationMs} và cùng {@code intendedStartNanos}, nên độ trễ của kết quả cuối
 * gồm cả thời gian của các lần trước.
 *
 * Không được chặn thread gọi: không dùng {@code join()}, {@code get()} hay {@code sleep}.
 */
public final class RetryingWorkClient implements AsyncWorkClient {
    private static final int HTTP_SERVER_BUSY = 503;

    private final AsyncWorkClient delegate;
    private final int maxRetries;
    /** Cho số thứ tự lần thử lại (1, 2, 3, ...), trả về số mili giây phải chờ trước lần đó. */
    private final IntToLongFunction delayMillis;
    private final AtomicLong attempts = new AtomicLong();

    /** Gọi lại ngay, không chờ. */
    public RetryingWorkClient(AsyncWorkClient delegate, int maxRetries) {
        this(delegate, maxRetries, retryNumber -> 0L);
    }

    /**
     * @throws NullPointerException     nếu delegate null
     * @throws IllegalArgumentException nếu maxRetries âm
     */
    public RetryingWorkClient(AsyncWorkClient delegate, int maxRetries, IntToLongFunction delayMillis) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries < 0: " + maxRetries);
        }
        this.maxRetries = maxRetries;
        this.delayMillis = Objects.requireNonNull(delayMillis, "delayMillis");
    }

    /** Tổng số lần đã gọi client bên trong, cộng dồn qua mọi request. Dùng để đo mức khuếch đại tải. */
    public long attempts() {
        return attempts.get();
    }

    @Override
    public CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos) {
        return attempt(durationMs, intendedStartNanos, maxRetries);
    }

    private CompletableFuture<RequestResult> attempt(int durationMs, long start, int left) {
        attempts.incrementAndGet();
        return delegate.getAsync(durationMs, start).thenCompose(
                result -> (left > 0 && isRetryable(result))
                        ? CompletableFuture.runAsync(() -> { },
                            CompletableFuture.delayedExecutor(
                                    delayMillis.applyAsLong(maxRetries - left + 1),
                                    TimeUnit.MILLISECONDS)
                            ).thenCompose(ignored -> attempt(durationMs, start, left - 1))
                        : CompletableFuture.completedFuture(result)
        );
    }

    private static boolean isRetryable(RequestResult result) {
        return result.statusCode() == HTTP_SERVER_BUSY ||
                result.outcome().equals(Outcome.TIMEOUT) ||
                result.outcome().equals(Outcome.CONNECTION_ERROR);
    }
}

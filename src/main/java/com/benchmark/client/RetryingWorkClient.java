package com.benchmark.client;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntToLongFunction;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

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
    /** {@code null} nghĩa là không giới hạn số lần gọi lại theo ngân sách. */
    private final RetryBudget budget;
    /** Nguồn mã request; {@code null} nghĩa là không gửi mã (gọi client bên trong như cũ). */
    private final LongSupplier requestIds;

    /** Gọi lại ngay, không chờ. */
    public RetryingWorkClient(AsyncWorkClient delegate, int maxRetries) {
        this(delegate, maxRetries, retryNumber -> 0L);
    }

    /**
     * @throws NullPointerException     nếu delegate null
     * @throws IllegalArgumentException nếu maxRetries âm
     */
    public RetryingWorkClient(AsyncWorkClient delegate, int maxRetries, IntToLongFunction delayMillis) {
        this(delegate, maxRetries, delayMillis, null);
    }

    /** Như trên, thêm ngân sách retry dùng chung cho mọi request ({@code null} = không giới hạn). */
    public RetryingWorkClient(AsyncWorkClient delegate, int maxRetries, IntToLongFunction delayMillis,
                              RetryBudget budget) {
        this(delegate, maxRetries, delayMillis, budget, null);
    }

    /**
     * Như trên, thêm nguồn mã request: mỗi request xin ĐÚNG MỘT mã, mọi lần thử lại dùng lại mã đó, để server nhận
     * ra và không xử lý trùng. Chỉ có tác dụng khi client bên trong là {@link IdempotentAsyncWorkClient}.
     */
    public RetryingWorkClient(AsyncWorkClient delegate, int maxRetries, IntToLongFunction delayMillis,
                              RetryBudget budget, LongSupplier requestIds) {
        this.requestIds = requestIds;
        this.budget = budget;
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
        recordRequest();

        Long requestId = null;
        if (requestIds != null) {
            requestId = requestIds.getAsLong();
        }

        return attempt(durationMs, intendedStartNanos, maxRetries, requestId);
    }

    private CompletableFuture<RequestResult> attempt(int durationMs, long start, int left, Long requestId) {
        attempts.incrementAndGet();
        return call(durationMs, start, requestId).thenCompose(
                result -> (left > 0 && isRetryable(result) && budgetAllowsRetry())
                        ? CompletableFuture.runAsync(() -> { },
                            CompletableFuture.delayedExecutor(
                                    delayMillis.applyAsLong(maxRetries - left + 1),
                                    TimeUnit.MILLISECONDS)
                            ).thenCompose(ignored -> attempt(durationMs, start, left - 1, requestId))
                        : CompletableFuture.completedFuture(result)
        );
    }

    /** Gọi client bên trong, kèm mã request nếu có mã và client biết gửi nó. */
    private CompletableFuture<RequestResult> call(int durationMs, long start, Long requestId) {
        if (requestId != null && delegate instanceof IdempotentAsyncWorkClient keyed) {
            return keyed.getAsync(durationMs, start, requestId);
        }
        return delegate.getAsync(durationMs, start);
    }

    /** Báo cho ngân sách biết có một request mới. */
    private void recordRequest() {
        if (budget != null) {
            budget.onRequest();
        }
    }

    /** Xin ngân sách một lượt gọi lại. Gọi hàm này là TIÊU tiền nếu trả về true. */
    private boolean budgetAllowsRetry() {
        return budget == null || budget.tryRetry();
    }

    private static boolean isRetryable(RequestResult result) {
        return result.statusCode() == HTTP_SERVER_BUSY ||
                result.outcome().equals(Outcome.TIMEOUT) ||
                result.outcome().equals(Outcome.CONNECTION_ERROR);
    }
}

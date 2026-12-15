package com.benchmark.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Mọi lần thử lại của một request phải mang cùng một mã; mỗi request mới có mã riêng. */
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RetryingWorkClientIdempotencyTest {

    private static final RequestResult OK = new RequestResult(Outcome.SUCCESS, 200, 1);
    private static final RequestResult BUSY = new RequestResult(Outcome.HTTP_ERROR, 503, 1);
    private static final RequestResult TIMEOUT = new RequestResult(Outcome.TIMEOUT, 0, 1);

    /** Trả kết quả theo kịch bản; ghi lại mã đã nhận ("plain" nếu gọi hàm không có mã). */
    private static final class FakeKeyedClient implements IdempotentAsyncWorkClient {
        final Deque<RequestResult> script = new ArrayDeque<>();
        final List<String> calls = new ArrayList<>();

        FakeKeyedClient(RequestResult... results) {
            script.addAll(List.of(results));
        }

        @Override
        public CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos) {
            calls.add("plain");
            return CompletableFuture.completedFuture(script.poll());
        }

        @Override
        public CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos, long requestId) {
            calls.add("id=" + requestId);
            return CompletableFuture.completedFuture(script.poll());
        }
    }

    private static final class CountingIds implements java.util.function.LongSupplier {
        final AtomicLong next = new AtomicLong(100);
        int asked;

        @Override
        public long getAsLong() {
            asked++;
            return next.getAndIncrement();
        }
    }

    @Test
    void everyAttemptOfOneRequestCarriesTheSameId() {
        FakeKeyedClient delegate = new FakeKeyedClient(TIMEOUT, BUSY, OK);
        CountingIds ids = new CountingIds();
        RetryingWorkClient client = new RetryingWorkClient(delegate, 3, n -> 0L, null, ids);

        RequestResult result = client.getAsync(5, System.nanoTime()).join();

        assertEquals(OK, result);
        assertEquals(List.of("id=100", "id=100", "id=100"), delegate.calls);
        assertEquals(1, ids.asked, "mỗi request chỉ được xin mã MỘT lần, không phải mỗi lần thử");
    }

    @Test
    void eachRequestGetsItsOwnId() {
        FakeKeyedClient delegate = new FakeKeyedClient(OK, OK, OK);
        CountingIds ids = new CountingIds();
        RetryingWorkClient client = new RetryingWorkClient(delegate, 3, n -> 0L, null, ids);

        client.getAsync(5, System.nanoTime()).join();
        client.getAsync(5, System.nanoTime()).join();
        client.getAsync(5, System.nanoTime()).join();

        assertEquals(List.of("id=100", "id=101", "id=102"), delegate.calls);
    }

    @Test
    void withoutAnIdSourceTheOldMethodIsUsed() {
        FakeKeyedClient delegate = new FakeKeyedClient(TIMEOUT, OK);
        RetryingWorkClient client = new RetryingWorkClient(delegate, 3, n -> 0L, null, null);

        client.getAsync(5, System.nanoTime()).join();

        assertEquals(List.of("plain", "plain"), delegate.calls);
    }

    @Test
    void aDelegateThatCannotSendIdsIsCalledTheOldWay() {
        List<String> calls = new ArrayList<>();
        Deque<RequestResult> script = new ArrayDeque<>(List.of(BUSY, OK));
        AsyncWorkClient plainOnly = (durationMs, start) -> {
            calls.add("plain");
            return CompletableFuture.completedFuture(script.poll());
        };
        RetryingWorkClient client = new RetryingWorkClient(plainOnly, 3, n -> 0L, null, new CountingIds());

        RequestResult result = client.getAsync(5, System.nanoTime()).join();

        assertEquals(OK, result);
        assertEquals(List.of("plain", "plain"), calls);
    }
}

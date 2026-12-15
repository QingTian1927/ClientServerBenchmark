package com.benchmark.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Client có cầu dao: chặn khi cầu dao mở, báo kết quả cho cầu dao khi đã gửi. */
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class CircuitBreakingWorkClientTest {

    private static final long SECOND = 1_000_000_000L;
    private static final RequestResult OK = new RequestResult(Outcome.SUCCESS, 200, 1);
    private static final RequestResult BUSY = new RequestResult(Outcome.HTTP_ERROR, 503, 1);
    private static final RequestResult BAD_REQUEST = new RequestResult(Outcome.HTTP_ERROR, 400, 1);
    private static final RequestResult TIMEOUT = new RequestResult(Outcome.TIMEOUT, 0, 1);

    private long now = SECOND;
    private final AtomicInteger calls = new AtomicInteger();
    private RequestResult answer = OK;
    private final CircuitBreakingWorkClient client = new CircuitBreakingWorkClient(
            (durationMs, start) -> {
                calls.incrementAndGet();
                return CompletableFuture.completedFuture(answer);
            },
            new CircuitBreaker(2, Duration.ofSeconds(5), () -> now));

    private RequestResult send() {
        return client.getAsync(5, System.nanoTime()).join();
    }

    @Test
    void healthyServerAnswersPassThrough() {
        assertSame(OK, send());
        assertEquals(1, calls.get());
        assertEquals(0, client.blocked());
    }

    @Test
    void afterTwoFailuresTheServerIsNoLongerCalled() {
        answer = BUSY;
        assertSame(BUSY, send());
        assertSame(BUSY, send());

        RequestResult third = send();

        assertEquals(2, calls.get(), "cầu dao đã nhảy: không được gọi server");
        assertEquals(Outcome.CONNECTION_ERROR, third.outcome());
        assertEquals(0, third.statusCode());
        assertEquals(1, client.blocked());
    }

    @Test
    void timeoutsAlsoTripTheBreaker() {
        answer = TIMEOUT;
        send();
        send();
        send();

        assertEquals(2, calls.get());
    }

    @Test
    void badRequestsDoNotTripTheBreaker() {
        answer = BAD_REQUEST;
        send();
        send();
        send();

        assertEquals(3, calls.get());
    }

    @Test
    void successfulProbeRestoresTraffic() {
        answer = BUSY;
        send();
        send();
        now += 5 * SECOND;
        answer = OK;

        assertSame(OK, send());
        assertSame(OK, send());
        assertEquals(4, calls.get());
    }

    @Test
    void doesNotBlockWhileWaitingForTheServer() {
        CompletableFuture<RequestResult> pending = new CompletableFuture<>();
        CircuitBreakingWorkClient slow = new CircuitBreakingWorkClient(
                (durationMs, start) -> pending, new CircuitBreaker(2, Duration.ofSeconds(5), () -> now));

        CompletableFuture<RequestResult> result = slow.getAsync(5, System.nanoTime());

        assertFalse(result.isDone());
        pending.complete(OK);
        assertSame(OK, result.join());
    }
}

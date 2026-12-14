package com.benchmark.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Retry bước 2b: chờ trước mỗi lần gọi lại, không chặn thread. */
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RetryingWorkClientBackoffTest {

    private static final RequestResult OK = new RequestResult(Outcome.SUCCESS, 200, 1);
    private static final RequestResult BUSY = new RequestResult(Outcome.HTTP_ERROR, 503, 1);
    private static final long MS = 1_000_000L;

    private final AtomicInteger calls = new AtomicInteger();

    /** Server giả luôn bận. */
    private CompletableFuture<RequestResult> alwaysBusy(int durationMs, long start) {
        calls.incrementAndGet();
        return CompletableFuture.completedFuture(BUSY);
    }

    @Test
    void asksForADelayBeforeEachRetryNumberedFromOne() {
        List<Integer> asked = new ArrayList<>();
        RetryingWorkClient client = new RetryingWorkClient(this::alwaysBusy, 3, retryNumber -> {
            asked.add(retryNumber);
            return 0L;
        });

        client.getAsync(5, 1L).join();

        assertEquals(List.of(1, 2, 3), asked);
        assertEquals(4, calls.get());
    }

    @Test
    void noDelayIsAskedWhenNothingIsRetried() {
        List<Integer> asked = new ArrayList<>();
        AsyncWorkClient ok = (durationMs, start) -> CompletableFuture.completedFuture(OK);

        new RetryingWorkClient(ok, 3, retryNumber -> {
            asked.add(retryNumber);
            return 0L;
        }).getAsync(5, 1L).join();

        assertEquals(List.of(), asked);
    }

    @Test
    void waitsBeforeCallingAgain() {
        RetryingWorkClient client = new RetryingWorkClient(this::alwaysBusy, 1, retryNumber -> 300L);
        long start = System.nanoTime();

        CompletableFuture<RequestResult> result = client.getAsync(5, 1L);

        assertEquals(1, calls.get(), "chưa hết thời gian chờ thì chưa được gọi lại");
        assertFalse(result.isDone());
        result.join();
        assertEquals(2, calls.get());
        assertTrue(System.nanoTime() - start >= 290 * MS, "phải chờ khoảng 300 ms");
    }

    @Test
    void waitingDoesNotHoldTheThreadThatDeliveredTheResponse() {
        CompletableFuture<RequestResult> first = new CompletableFuture<>();
        AsyncWorkClient server = (durationMs, start) ->
                calls.incrementAndGet() == 1 ? first : CompletableFuture.completedFuture(OK);
        CompletableFuture<RequestResult> result =
                new RetryingWorkClient(server, 1, retryNumber -> 500L).getAsync(5, 1L);

        long before = System.nanoTime();
        first.complete(BUSY);

        assertTrue(System.nanoTime() - before < 250 * MS, "complete() bị giữ lại: đang ngủ trên thread này");
        assertEquals(OK, result.join());
    }

    @Test
    void rejectsMissingDelayFunction() {
        assertThrows(NullPointerException.class, () -> new RetryingWorkClient(this::alwaysBusy, 1, null));
    }
}

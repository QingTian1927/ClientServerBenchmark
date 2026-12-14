package com.benchmark.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Retry budget gắn vào client: chỉ request mới được bỏ tiền, chỉ lần gọi lại thật mới tiêu tiền. */
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RetryingWorkClientBudgetTest {

    private static final RequestResult OK = new RequestResult(Outcome.SUCCESS, 200, 1);
    private static final RequestResult BUSY = new RequestResult(Outcome.HTTP_ERROR, 503, 1);

    private final AtomicInteger calls = new AtomicInteger();
    private volatile RequestResult answer = BUSY;

    private CompletableFuture<RequestResult> server(int durationMs, long start) {
        calls.incrementAndGet();
        return CompletableFuture.completedFuture(answer);
    }

    private RetryingWorkClient client(int maxRetries, RetryBudget budget) {
        return new RetryingWorkClient(this::server, maxRetries, retryNumber -> 0L, budget);
    }

    private static void send(RetryingWorkClient client, int times) {
        for (int i = 0; i < times; i++) {
            client.getAsync(5, 1L).join();
        }
    }

    @Test
    void noMoneyMeansNoRetry() {
        send(client(3, new RetryBudget(10, 10)), 1);

        assertEquals(1, calls.get());
    }

    @Test
    void oneRequestPaysInOnceEvenIfItIsRetried() {
        send(client(3, new RetryBudget(100, 10)), 1);

        assertEquals(2, calls.get(), "1 request bỏ vào đúng 100 xu, đủ cho đúng 1 lần gọi lại");
    }

    @Test
    void retriesStayWithinTenPercentWhenTheServerIsAlwaysBusy() {
        send(client(3, new RetryBudget(10, 100)), 200);

        assertEquals(220, calls.get());
    }

    @Test
    void successfulRequestsDoNotSpendTheBudget() {
        RetryingWorkClient client = client(3, new RetryBudget(100, 10));
        answer = OK;
        send(client, 2);
        answer = BUSY;
        calls.set(0);

        send(client, 1);

        assertEquals(4, calls.get(), "heo có 300 xu: đủ cho cả 3 lần gọi lại");
    }

    @Test
    void nothingIsSpentWhenNoAttemptsAreLeft() {
        RetryBudget budget = new RetryBudget(100, 10);

        send(client(0, budget), 1);

        assertTrue(budget.tryRetry(), "không được gọi lại thì tiền phải còn nguyên");
    }

    @Test
    void withoutABudgetRetriesAreOnlyLimitedByMaxRetries() {
        send(client(3, null), 5);

        assertEquals(20, calls.get());
    }
}

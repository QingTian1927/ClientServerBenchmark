package com.benchmark.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Retry budget: số lần gọi lại bị giới hạn theo phần trăm số request. */
@Timeout(20)
class RetryBudgetTest {

    private static void requests(RetryBudget budget, int count) {
        for (int i = 0; i < count; i++) {
            budget.onRequest();
        }
    }

    private static int retriesAvailable(RetryBudget budget) {
        int granted = 0;
        while (granted < 1_000_000 && budget.tryRetry()) {
            granted++;
        }
        return granted;
    }

    @Test
    void emptyBudgetAllowsNoRetry() {
        assertFalse(new RetryBudget(10, 100).tryRetry());
    }

    @Test
    void tenRequestsPayForOneRetryAtTenPercent() {
        RetryBudget budget = new RetryBudget(10, 100);
        requests(budget, 9);
        assertFalse(budget.tryRetry(), "mới có 90 xu");

        budget.onRequest();
        assertTrue(budget.tryRetry());
        assertFalse(budget.tryRetry(), "đã tiêu hết");
    }

    @Test
    void retriesStayAtTheGivenPercent() {
        RetryBudget budget = new RetryBudget(10, 1000);
        requests(budget, 250);
        assertEquals(25, retriesAvailable(budget));
    }

    @Test
    void savingsNeverExceedCapacity() {
        RetryBudget budget = new RetryBudget(10, 3);
        requests(budget, 1000);
        assertEquals(3, retriesAvailable(budget));
    }

    @Test
    void zeroAndHundredPercent() {
        RetryBudget none = new RetryBudget(0, 5);
        requests(none, 1000);
        assertEquals(0, retriesAvailable(none));

        RetryBudget all = new RetryBudget(100, 50);
        requests(all, 7);
        assertEquals(7, retriesAvailable(all));
    }

    @Test
    void manyThreadsDoNotLoseOrInventMoney() throws InterruptedException {
        RetryBudget budget = new RetryBudget(10, 1_000_000);
        AtomicInteger granted = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            threads.add(new Thread(() -> {
                for (int i = 0; i < 200_000; i++) {
                    budget.onRequest();
                    if (i % 10 == 9 && budget.tryRetry()) {
                        granted.incrementAndGet();
                    }
                }
            }));
        }
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            thread.join();
        }

        assertEquals(160_000, granted.get() + retriesAvailable(budget), "1.600.000 request x 10%");
    }

    @Test
    void rejectsBadArguments() {
        assertThrows(IllegalArgumentException.class, () -> new RetryBudget(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> new RetryBudget(101, 1));
        assertThrows(IllegalArgumentException.class, () -> new RetryBudget(10, 0));
    }
}

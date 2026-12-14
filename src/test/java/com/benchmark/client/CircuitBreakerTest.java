package com.benchmark.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Circuit breaker: ba trạng thái, đồng hồ giả để không phải ngủ trong test. */
@Timeout(20)
class CircuitBreakerTest {

    private static final long SECOND = 1_000_000_000L;

    private long now = 7 * SECOND;
    private final CircuitBreaker breaker = new CircuitBreaker(3, Duration.ofSeconds(5), () -> now);

    private void fail(int times) {
        for (int i = 0; i < times; i++) {
            breaker.onFailure();
        }
    }

    @Test
    void closedBreakerLetsRequestsThrough() {
        assertTrue(breaker.tryAcquire());
        assertTrue(breaker.tryAcquire());
    }

    @Test
    void opensAfterThresholdConsecutiveFailures() {
        fail(2);
        assertTrue(breaker.tryAcquire(), "mới 2 lỗi, chưa nhảy");

        fail(1);
        assertFalse(breaker.tryAcquire());
    }

    @Test
    void aSuccessResetsTheFailureCount() {
        fail(2);
        breaker.onSuccess();
        fail(2);

        assertTrue(breaker.tryAcquire(), "4 lỗi nhưng không liên tiếp");
    }

    @Test
    void staysOpenUntilCooldownHasPassed() {
        fail(3);
        now += 5 * SECOND - 1;
        assertFalse(breaker.tryAcquire());

        now += 1;
        assertTrue(breaker.tryAcquire());
    }

    @Test
    void onlyOneProbeAfterCooldown() {
        fail(3);
        now += 5 * SECOND;

        assertTrue(breaker.tryAcquire());
        assertFalse(breaker.tryAcquire());
        now += 60 * SECOND;
        assertFalse(breaker.tryAcquire(), "vẫn đang chờ kết quả dò");
    }

    @Test
    void successfulProbeClosesTheBreaker() {
        fail(3);
        now += 5 * SECOND;
        breaker.tryAcquire();
        breaker.onSuccess();

        assertTrue(breaker.tryAcquire());
        assertTrue(breaker.tryAcquire());
        fail(2);
        assertTrue(breaker.tryAcquire(), "bộ đếm phải bắt đầu lại từ 0");
    }

    @Test
    void failedProbeOpensForAFullCooldownAgain() {
        fail(3);
        now += 5 * SECOND;
        breaker.tryAcquire();
        breaker.onFailure();

        now += 5 * SECOND - 1;
        assertFalse(breaker.tryAcquire());
        now += 1;
        assertTrue(breaker.tryAcquire());
    }

    @Test
    void lateResultsWhileOpenAreIgnored() {
        fail(3);
        breaker.onSuccess();
        assertFalse(breaker.tryAcquire(), "request cũ về muộn không được đóng cầu dao");

        now += 4 * SECOND;
        breaker.onFailure();
        now += SECOND;
        assertTrue(breaker.tryAcquire(), "lỗi về muộn không được kéo dài thời gian chờ");
    }

    @Test
    void manyThreadsGetExactlyOneProbe() throws InterruptedException {
        // Đồng hồ cố tình chậm để mở rộng khoảng giữa "đọc trạng thái" và "đổi trạng thái": thiếu khóa là lộ ngay.
        CircuitBreaker shared = new CircuitBreaker(1, Duration.ofSeconds(1), () -> {
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return now;
        });
        shared.onFailure();
        now += 2 * SECOND;
        AtomicInteger allowed = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            threads.add(new Thread(() -> {
                if (shared.tryAcquire()) {
                    allowed.incrementAndGet();
                }
            }));
        }
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            thread.join();
        }

        assertEquals(1, allowed.get());
    }

    @Test
    void rejectsBadArguments() {
        assertThrows(IllegalArgumentException.class, () -> new CircuitBreaker(0, Duration.ofSeconds(1), () -> 0));
        assertThrows(IllegalArgumentException.class, () -> new CircuitBreaker(1, Duration.ZERO, () -> 0));
        assertThrows(NullPointerException.class, () -> new CircuitBreaker(1, null, () -> 0));
    }
}

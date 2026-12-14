package com.benchmark.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Retry bước 2a: thời gian chờ tăng gấp đôi, có trần, có jitter. */
@Timeout(10)
class BackoffTest {

    /** Gần 1 nhất có thể, để đọc ra mức trần (kết quả bị cắt phần lẻ nên bằng trần trừ 1). */
    private static final double ALMOST_ONE = 0.999999999;

    private static long ceiling(int retryNumber) {
        return Backoff.delayMillis(retryNumber, 100, 1000, ALMOST_ONE) + 1;
    }

    @Test
    void firstRetryUsesBase() {
        assertEquals(100, ceiling(1));
    }

    @Test
    void ceilingDoublesEachRetry() {
        assertEquals(200, ceiling(2));
        assertEquals(400, ceiling(3));
        assertEquals(800, ceiling(4));
    }

    @Test
    void ceilingNeverExceedsMax() {
        assertEquals(1000, ceiling(5));
        assertEquals(1000, ceiling(6));
    }

    @Test
    void hugeRetryNumberStillGivesMax() {
        assertEquals(1000, ceiling(64));
        assertEquals(1000, ceiling(65));
        assertEquals(1000, ceiling(1000));
    }

    @Test
    void delayIsARandomPartOfTheCeiling() {
        assertEquals(0, Backoff.delayMillis(3, 100, 1000, 0.0));
        assertEquals(100, Backoff.delayMillis(3, 100, 1000, 0.25));
        assertEquals(200, Backoff.delayMillis(3, 100, 1000, 0.5));
    }

    @Test
    void maxEqualToBaseKeepsItConstant() {
        assertEquals(25, Backoff.delayMillis(1, 50, 50, 0.5));
        assertEquals(25, Backoff.delayMillis(7, 50, 50, 0.5));
    }
}

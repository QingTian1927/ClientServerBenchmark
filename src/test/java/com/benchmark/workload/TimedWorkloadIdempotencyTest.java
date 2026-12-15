package com.benchmark.workload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** TimedWorkload không được che mất khả năng nhận mã request của workload bên trong. */
class TimedWorkloadIdempotencyTest {

    private static final class Keyed implements IdempotentWorkload {
        final List<String> calls = new ArrayList<>();

        @Override
        public void run(int durationMs) {
            calls.add("plain:" + durationMs);
        }

        @Override
        public void run(int durationMs, long requestId) {
            calls.add("keyed:" + durationMs + ":" + requestId);
        }
    }

    @Test
    void passesTheRequestIdToAnIdempotentDelegate() {
        Keyed keyed = new Keyed();
        TimedWorkload timed = new TimedWorkload(keyed, () -> 0L);

        timed.run(5, 77);

        assertEquals(List.of("keyed:5:77"), keyed.calls);
    }

    @Test
    void aKeyedCallIsTimedAndCountedLikeAnyOther() {
        long[] now = {0};
        TimedWorkload timed = new TimedWorkload(new Keyed(), () -> now[0] += 700_000);

        timed.run(5, 1);

        assertEquals(1, timed.snapshot().calls());
        assertEquals(700_000, timed.snapshot().totalNanos());
    }

    @Test
    void aDelegateWithoutIdsIsRunTheOldWay() {
        List<Integer> durations = new ArrayList<>();
        Workload plain = durations::add;
        TimedWorkload timed = new TimedWorkload(plain, () -> 0L);

        timed.run(9, 77);

        assertEquals(List.of(9), durations);
        assertEquals(1, timed.snapshot().calls());
    }

    @Test
    void aFailingKeyedCallIsCountedAndRethrownUnchanged() {
        IllegalStateException boom = new IllegalStateException("boom");
        IdempotentWorkload failing = new IdempotentWorkload() {
            @Override
            public void run(int durationMs) {
            }

            @Override
            public void run(int durationMs, long requestId) {
                throw boom;
            }
        };
        TimedWorkload timed = new TimedWorkload(failing, () -> 0L);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> timed.run(5, 1));

        assertSame(boom, thrown);
        assertEquals(1, timed.snapshot().failures());
    }
}

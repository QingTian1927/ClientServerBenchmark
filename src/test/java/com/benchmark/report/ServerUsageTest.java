package com.benchmark.report;

import com.benchmark.metrics.ProcessMetrics;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** M4.4: phần chênh giữa hai lần đọc. */
class ServerUsageTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long MB = 1024 * 1024;

    /** Đọc lúc giây 100 và giây 110: dùng 5 giây CPU, GC thêm 3 lần, 40 ms. */
    private final ServerUsage usage = new ServerUsage(
            new ProcessMetrics(100 * SECOND, 20 * SECOND, 500 * MB, 7, 90, 1),
            new ProcessMetrics(110 * SECOND, 25 * SECOND, 64 * MB, 10, 130, 1));

    @Test
    void cpuPercent_isCpuTimeOverWallTime() {
        assertEquals(50.0, usage.cpuPercent(), 1e-9);
    }

    @Test
    void cpuPercent_canExceedOneCore() {
        ServerUsage busy = new ServerUsage(
                new ProcessMetrics(0, 0, 0, 0, 0, 10),
                new ProcessMetrics(2 * SECOND, 7 * SECOND, 0, 0, 0, 10));

        assertEquals(350.0, busy.cpuPercent(), 1e-9);
    }

    @Test
    void cpuPercent_isZeroWhenNoTimePassed() {
        ProcessMetrics same = new ProcessMetrics(SECOND, SECOND, 0, 0, 0, 1);

        assertEquals(0.0, new ServerUsage(same, same).cpuPercent());
    }

    @Test
    void gc_isTheDifference() {
        assertEquals(3, usage.gcCount());
        assertEquals(40, usage.gcMillis());
    }

    @Test
    void row_followsHeader() {
        assertEquals("400,50.0,64.0,3,40,1", usage.row(400));
    }
}

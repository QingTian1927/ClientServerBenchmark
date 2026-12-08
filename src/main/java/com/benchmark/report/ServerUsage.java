package com.benchmark.report;

import com.benchmark.metrics.ProcessMetrics;

import java.util.Locale;
import java.util.Objects;

/**
 * Server đã tốn gì giữa hai lần đọc số đồng hồ.
 *
 * Task M4.4: xem docs/lessons/M4-03-server-usage.md.
 */
public final class ServerUsage {

    public static final String HEADER = "target_rps,cpu_percent,heap_used_mb,gc_count,gc_ms,processors";

    private final ProcessMetrics before;
    private final ProcessMetrics after;

    public ServerUsage(ProcessMetrics before, ProcessMetrics after) {
        this.before = Objects.requireNonNull(before, "before");
        this.after = Objects.requireNonNull(after, "after");
    }

    /**
     * CPU đã dùng chia cho thời gian thực trôi qua, nhân 100. 100 nghĩa là bận trọn một core;
     * máy nhiều core có thể vượt 100. Không có thời gian trôi qua thì trả 0.
     */
    public double cpuPercent() {
        if (after.wallNanos() - before.wallNanos() == 0) {
            return 0.0;
        }

        double wallDuration = (after.wallNanos() - before.wallNanos());
        double cpuDuration = (after.cpuNanos() - before.cpuNanos()) * 100.0;

        return cpuDuration / wallDuration;
    }

    /** Số lần GC trong khoảng này. */
    public long gcCount() {
        return after.gcCount() - before.gcCount();
    }

    /** Thời gian GC (ms) trong khoảng này. */
    public long gcMillis() {
        return after.gcMillis() - before.gcMillis();
    }

    /** Một dòng CSV theo {@link #HEADER}. Heap là giá trị tại lần đọc sau. */
    public String row(int targetRps) {
        return String.format(Locale.ROOT, "%d,%.1f,%.1f,%d,%d,%d", targetRps, cpuPercent(),
                after.heapUsedBytes() / (1024.0 * 1024.0), gcCount(), gcMillis(), after.processors());
    }
}

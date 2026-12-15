package com.benchmark.workload;

import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

/**
 * Bọc một {@link Workload} để đo thời gian mỗi lần {@link #run} của nó (với HBase: thời gian lời gọi ghi).
 *
 * <p>Số liệu: một histogram (số lần theo từng nấc thời gian), tổng thời gian và số lần lỗi. Histogram cho thấy cả những
 * lần chậm bất thường mà trung bình che mất. Số liệu được nhiều thread ghi cùng lúc.
 *
 * <p>Lớp bọc này phải truyền được mã request xuống workload bên trong; nếu không, nó che mất khả năng của workload và
 * server âm thầm bỏ qua header Idempotency-Key (xem {@link #run(int, long)}).
 */
public final class TimedWorkload implements IdempotentWorkload, AutoCloseable {

    /** Cận trên của các nấc, tính bằng nano giây: 0,25 / 0,5 / 1 / 2 / 5 / 10 / 50 ms. Lớn hơn cận cuối là nấc tràn. */
    public static final long[] BOUNDS_NANOS = {250_000, 500_000, 1_000_000, 2_000_000, 5_000_000, 10_000_000, 50_000_000};

    private static final String[] LE_LABELS = {"0.00025", "0.0005", "0.001", "0.002", "0.005", "0.01", "0.05"};

    /** Ảnh chụp số liệu. {@code bucketCounts} có {@code BOUNDS_NANOS.length + 1} phần tử (phần tử cuối là nấc tràn). */
    public record Snapshot(long calls, long failures, long totalNanos, long[] bucketCounts) {
    }

    private final Workload delegate;
    private final LongSupplier nanoClock;
    private final LongAdder failures = new LongAdder();
    private final LongAdder totalNanos = new LongAdder();
    private final LongAdder[] buckets = new LongAdder[BOUNDS_NANOS.length + 1];

    /**
     * @param nanoClock nguồn thời gian tính bằng nano giây; server thật dùng {@code System::nanoTime}
     */
    public TimedWorkload(Workload delegate, LongSupplier nanoClock) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new LongAdder();
        }
    }

    /**
     * Chạy workload bên trong và ghi lại thời gian của nó. Nếu workload ném lỗi: vẫn ghi thời gian, tăng số lần lỗi,
     * rồi ném lại CHÍNH lỗi đó (không bọc, không nuốt).
     */
    @Override
    public void run(int durationMs) {
        timed(() -> delegate.run(durationMs));
    }

    /**
     * Như {@link #run(int)} nhưng truyền {@code requestId} xuống workload bên trong nếu nó là {@link IdempotentWorkload}.
     * Nếu không phải (ví dụ workload đốt CPU, không có trạng thái để trùng) thì chạy như {@link #run(int)}.
     */
    @Override
    public void run(int durationMs, long requestId) {
        timed(() -> {
            if (delegate instanceof IdempotentWorkload keyed) {
                keyed.run(durationMs, requestId);
            } else {
                delegate.run(durationMs);
            }
        });
    }

    private void timed(Runnable work) {
        long start = nanoClock.getAsLong();
        boolean ok = false;

        try {
            work.run();
            ok = true;
        } finally {
            long elapsed = nanoClock.getAsLong() - start;
            totalNanos.add(elapsed);
            buckets[bucketFor(elapsed)].increment();

            if (!ok) {
                failures.increment();
            }
        }
    }

    /**
     * @return chỉ số nấc của một lần đo: nấc đầu tiên có {@code nanos <= BOUNDS_NANOS[i]}; nếu lớn hơn mọi cận thì là
     *         {@code BOUNDS_NANOS.length} (nấc tràn)
     */
    public static int bucketFor(long nanos) {
        // TODO
        for (int i = 0; i < BOUNDS_NANOS.length; i++) {
            if (nanos <=  BOUNDS_NANOS[i]) {
                return i;
            }
        }
        return BOUNDS_NANOS.length;
    }

    public Snapshot snapshot() {
        long[] counts = new long[buckets.length];
        long calls = 0;
        for (int i = 0; i < counts.length; i++) {
            counts[i] = buckets[i].sum();
            calls += counts[i];
        }
        return new Snapshot(calls, failures.sum(), totalNanos.sum(), counts);
    }

    /** Số liệu theo định dạng chữ của Prometheus (histogram tích lũy, đơn vị giây). */
    public String prometheusText() {
        Snapshot s = snapshot();
        StringBuilder text = new StringBuilder();
        text.append("# TYPE workload_failures_total counter\nworkload_failures_total ").append(s.failures()).append('\n');
        text.append("# TYPE workload_duration_seconds histogram\n");
        long cumulative = 0;
        for (int i = 0; i < LE_LABELS.length; i++) {
            cumulative += s.bucketCounts()[i];
            text.append("workload_duration_seconds_bucket{le=\"").append(LE_LABELS[i]).append("\"} ")
                    .append(cumulative).append('\n');
        }
        cumulative += s.bucketCounts()[LE_LABELS.length];
        text.append("workload_duration_seconds_bucket{le=\"+Inf\"} ").append(cumulative).append('\n');
        text.append("workload_duration_seconds_sum ").append(String.format(Locale.ROOT, "%.9f", s.totalNanos() / 1e9))
                .append('\n');
        text.append("workload_duration_seconds_count ").append(cumulative).append('\n');
        return text.toString();
    }

    /** Đóng workload bên trong nếu nó cần đóng (ví dụ kết nối HBase). */
    @Override
    public void close() throws Exception {
        if (delegate instanceof AutoCloseable closeable) {
            closeable.close();
        }
    }
}

package com.benchmark.server.http;

import com.benchmark.workload.TimedWorkload;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bọc một {@link Executor} để đo thời gian mỗi tác vụ phải chờ trong hàng đợi của pool, từ lúc được đưa vào
 * ({@link #execute}) đến lúc một thread bắt đầu chạy nó. Đó là phần chờ TRƯỚC khi handler chạy, mà đồng hồ đặt trong
 * handler không thấy được.
 *
 * <p>Số liệu là một histogram (cùng các nấc với {@link TimedWorkload#BOUNDS_NANOS}) tên {@code worker_queue_wait_seconds}.
 */
final class QueueWaitExecutor implements Executor {

    private static final String[] LE_LABELS = {"0.00025", "0.0005", "0.001", "0.002", "0.005", "0.01", "0.05"};

    private final Executor delegate;
    private final LongAdder totalNanos = new LongAdder();
    private final LongAdder[] buckets = new LongAdder[TimedWorkload.BOUNDS_NANOS.length + 1];

    QueueWaitExecutor(Executor delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new LongAdder();
        }
    }

    @Override
    public void execute(Runnable task) {
        long enqueuedAt = System.nanoTime();
        delegate.execute(() -> {
            record(System.nanoTime() - enqueuedAt);
            task.run();
        });
    }

    private void record(long waitNanos) {
        totalNanos.add(waitNanos);
        buckets[TimedWorkload.bucketFor(waitNanos)].increment();
    }

    /** Histogram tích lũy theo định dạng chữ của Prometheus, đơn vị giây. */
    String prometheusText() {
        StringBuilder text = new StringBuilder("# TYPE worker_queue_wait_seconds histogram\n");
        long cumulative = 0;
        for (int i = 0; i < LE_LABELS.length; i++) {
            cumulative += buckets[i].sum();
            text.append("worker_queue_wait_seconds_bucket{le=\"").append(LE_LABELS[i]).append("\"} ")
                    .append(cumulative).append('\n');
        }
        cumulative += buckets[LE_LABELS.length].sum();
        text.append("worker_queue_wait_seconds_bucket{le=\"+Inf\"} ").append(cumulative).append('\n');
        text.append("worker_queue_wait_seconds_sum ")
                .append(String.format(Locale.ROOT, "%.9f", totalNanos.sum() / 1e9)).append('\n');
        text.append("worker_queue_wait_seconds_count ").append(cumulative).append('\n');
        return text.toString();
    }
}

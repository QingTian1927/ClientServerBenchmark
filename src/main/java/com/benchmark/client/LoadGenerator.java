package com.benchmark.client;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Phát request theo tốc độ mục tiêu (RPS), không chờ response của request trước ("open loop"), có giới hạn số
 * request đang bay.
 *
 * Task M3.3: xem docs/lessons/M3-02-load-generator.md.
 */
public final class LoadGenerator {

    private final WorkClient client;

    public LoadGenerator(WorkClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * Phát đúng {@code targetRps * duration(giây)} request, request thứ k có giờ dự định gửi là
     * {@code start + k * (1 giây / targetRps)} (tính từ k, không tính từ "bây giờ"), rồi chờ mọi request đã gửi
     * hoàn tất trước khi trả về (mỗi request có timeout riêng của {@link WorkClient} nên chắc chắn kết thúc;
     * chờ tối đa 60 giây cho chắc).
     *
     * Nếu đã có {@code maxInFlight} request đang bay khi tới nhịp thì request đó KHÔNG được gửi mà tính là
     * {@code dropped} (client tự bão hòa, không phải server từ chối). Mọi tài nguyên (thread của bộ hẹn giờ)
     * phải được giải phóng trước khi trả về, kể cả khi lỗi.
     *
     * @param targetRps   tốc độ mục tiêu, request mỗi giây, tối thiểu 1
     * @param duration    thời gian phát, tối thiểu 1 giây và là bội số nguyên của giây
     * @param durationMs  tham số {@code durationMs} gửi lên /work
     * @param maxInFlight số request đang bay tối đa, tối thiểu 1
     * @throws IllegalArgumentException nếu tham số không hợp lệ
     * @throws InterruptedException     nếu thread bị ngắt trong lúc chờ
     */
    public LoadResult run(int targetRps, Duration duration, int durationMs, int maxInFlight)
            throws InterruptedException {

        Objects.requireNonNull(duration, "duration");
        if (targetRps < 1) {
            throw new IllegalArgumentException("targetRps must be at least 1: " + targetRps);
        }
        if (maxInFlight < 1) {
            throw new IllegalArgumentException("maxInFlight must be at least 1: " + maxInFlight);
        }
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("duration must be positive: " + duration);
        }
        if (duration.toMillis() % 1000 != 0) {
            throw new IllegalArgumentException("duration must be a whole number of seconds: " + duration);
        }

        long total = targetRps * duration.toSeconds();
        if (total > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("targetRps * seconds is too large: " + total);
        }
        long interval = 1_000_000_000L / targetRps;

        AtomicLong sent = new AtomicLong();
        AtomicLong dropped = new AtomicLong();
        AtomicLong ticks = new AtomicLong();

        Semaphore permits = new Semaphore(maxInFlight);
        ResultCollector resultCollector = new ResultCollector();

        CountDownLatch hasEmittedTicks = new CountDownLatch((int) total);
        CountDownLatch everyRequestDone = new CountDownLatch((int) total);
        long start = System.nanoTime();

        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
        try {
            scheduler.scheduleAtFixedRate(() -> {
                long k = ticks.getAndIncrement();
                if (k >= total) {
                    return;
                }

                try {
                    long intended = start + k * interval;

                    if (!permits.tryAcquire()) {
                        dropped.incrementAndGet();
                        everyRequestDone.countDown();
                    } else {
                        sent.incrementAndGet();
                        client.getAsync(durationMs, intended).whenComplete((result, error) -> {
                            try {
                                if (result != null) {
                                    resultCollector.record(result);
                                }
                            } finally {
                                permits.release();
                                everyRequestDone.countDown();
                            }
                        });
                    }
                } finally {
                    hasEmittedTicks.countDown();
                }
            }, 0 , interval, TimeUnit.NANOSECONDS);

            hasEmittedTicks.await();
            long elapsed = System.nanoTime() - start;
            everyRequestDone.await();

            return new LoadResult(total, sent.get(), dropped.get(), elapsed, resultCollector.snapshot());
        } finally {
            scheduler.shutdownNow();
        }
    }

    /** Kết quả một lần chạy. */
    public static final class LoadResult {
        private final long offered;
        private final long sent;
        private final long dropped;
        private final long elapsedNanos;
        private final ResultCollector.Snapshot snapshot;

        public LoadResult(long offered, long sent, long dropped, long elapsedNanos,
                          ResultCollector.Snapshot snapshot) {
            this.offered = offered;
            this.sent = sent;
            this.dropped = dropped;
            this.elapsedNanos = elapsedNanos;
            this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        }

        /** Số request đáng lẽ phải phát (targetRps * giây). */
        public long offered() {
            return offered;
        }

        /** Số request thực sự đã gửi đi. Luôn có sent + dropped == offered. */
        public long sent() {
            return sent;
        }

        /** Số request bị bỏ vì đã đủ maxInFlight đang bay. */
        public long dropped() {
            return dropped;
        }

        /** Thời gian từ lúc bắt đầu phát tới lúc phát xong request cuối (chưa tính thời gian chờ response). */
        public long elapsedNanos() {
            return elapsedNanos;
        }

        /** Kết quả của các request đã gửi. total() == sent() khi run() trả về. */
        public ResultCollector.Snapshot snapshot() {
            return snapshot;
        }
    }
}

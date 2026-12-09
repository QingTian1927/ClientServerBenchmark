package com.benchmark.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Gom kết quả của rất nhiều request từ nhiều thread cùng lúc, rồi cho đọc một ảnh chụp nhất quán.
 *
 * {@link #record} sẽ bị gọi từ các thread của {@code HttpClient} (không phải thread của bạn), nhiều thread cùng lúc,
 * nên class này phải an toàn đa luồng. Cách cài đặt do bạn chọn (xem mục 3 của bài học: synchronized, AtomicLong,
 * LongAdder, hàng đợi không khóa...), test chỉ kiểm tra hành vi.
 *
 * Task M3.2: xem docs/lessons/M3-02-load-generator.md.
 */
public final class ResultCollector {
    private final long[] counts = new long[Outcome.values().length];
    private final List<Long> latencies = new ArrayList<>();
    private final List<Long> successLatencies = new ArrayList<>();
    private final List<Long> errorResponseLatencies = new ArrayList<>();

    public ResultCollector() {
    }

    /** Ghi một kết quả. Gọi được từ nhiều thread cùng lúc. */
    public synchronized void record(RequestResult result) {
        Objects.requireNonNull(result, "result");
        counts[result.outcome().ordinal()]++;
        latencies.add(result.latencyNanos());

        if (result.outcome().equals(Outcome.SUCCESS)) {
            successLatencies.add(result.latencyNanos());
            return;
        }

        if (result.outcome().equals(Outcome.HTTP_ERROR)) {
            errorResponseLatencies.add(result.latencyNanos());
        }
    }

    /** Ảnh chụp bất biến tại một thời điểm: dùng được tiếp dù collector vẫn đang nhận kết quả. */
    public synchronized Snapshot snapshot() {
        return new Snapshot(counts, latencies, successLatencies, errorResponseLatencies);
    }

    /** Ảnh chụp bất biến. Mọi con số trong một ảnh chụp phải khớp nhau (tổng các loại bằng total). */
    public static final class Snapshot {

        private final long total;
        private final long[] countsByOutcome;
        private final List<Long> latenciesNanos;
        private final List<Long> successLatenciesNanos;
        private final List<Long> errorResponseLatenciesNanos;

        /**
         * @param countsByOutcome số lượng theo thứ tự {@link Outcome#ordinal()}, độ dài bằng số giá trị của Outcome
         * @param latenciesNanos  độ trễ của từng kết quả đã ghi (mọi loại outcome), thứ tự tùy ý
         * @param successLatenciesNanos độ trễ của riêng các kết quả SUCCESS, thứ tự tùy ý
         */
        public Snapshot(long[] countsByOutcome, List<Long> latenciesNanos, List<Long> successLatenciesNanos) {
            this(countsByOutcome, latenciesNanos, successLatenciesNanos, List.of());
        }

        public Snapshot(long[] countsByOutcome, List<Long> latenciesNanos, List<Long> successLatenciesNanos,
                        List<Long> errorResponseLatenciesNanos) {
            if (countsByOutcome.length != Outcome.values().length) {
                throw new IllegalArgumentException("countsByOutcome.length = " + countsByOutcome.length);
            }
            long sum = 0;
            for (long c : countsByOutcome) {
                sum += c;
            }
            this.total = sum;
            this.countsByOutcome = countsByOutcome.clone();
            this.latenciesNanos = List.copyOf(latenciesNanos);
            this.successLatenciesNanos = List.copyOf(successLatenciesNanos);
            this.errorResponseLatenciesNanos = List.copyOf(errorResponseLatenciesNanos);
        }

        public long total() {
            return total;
        }

        public long count(Outcome outcome) {
            return countsByOutcome[outcome.ordinal()];
        }

        /** @return bản sao bất biến độ trễ (nano giây) của mọi kết quả đã ghi, thứ tự tùy ý */
        public List<Long> latenciesNanos() {
            return latenciesNanos;
        }

        /** @return bản sao bất biến độ trễ của riêng các kết quả SUCCESS */
        public List<Long> successLatenciesNanos() {
            return successLatenciesNanos;
        }

        /** @return bản sao bất biến độ trễ của riêng các kết quả HTTP_ERROR (khi quá tải chủ yếu là 503) */
        public List<Long> errorResponseLatenciesNanos() {
            return errorResponseLatenciesNanos;
        }
    }
}

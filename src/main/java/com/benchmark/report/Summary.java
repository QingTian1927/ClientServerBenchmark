package com.benchmark.report;

import com.benchmark.client.LoadGenerator;
import com.benchmark.client.Outcome;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * Các con số tổng hợp của một lần chạy tải. Mọi tỷ lệ là số trong khoảng 0..1 (không phải phần trăm).
 * Mẫu số bằng 0 thì kết quả là 0 (không được ra NaN hay Infinity).
 *
 * Task M3.4: xem docs/lessons/M3-03-summary.md.
 */
public final class Summary {

    private final LoadGenerator.LoadResult result;

    public Summary(LoadGenerator.LoadResult result) {
        this.result = Objects.requireNonNull(result, "result");
    }

    public long offered() {
        return result.offered();
    }

    public long sent() {
        return result.sent();
    }

    public long dropped() {
        return result.dropped();
    }

    /** Số request đã gửi có kết quả thuộc loại này. */
    public long count(Outcome outcome) {
        return result.snapshot().count(outcome);
    }

    /** Số request SUCCESS. */
    public long success() {
        return result.snapshot().count(Outcome.SUCCESS);
    }

    /** Số request đã gửi nhưng không SUCCESS (HTTP_ERROR, TIMEOUT, CONNECTION_ERROR). Không tính dropped. */
    public long failed() {
        return result.sent() - success();
    }

    /** failed / sent. */
    public double errorRate() {
        if (result.sent() == 0) return 0;
        return (double) failed() / result.sent();
    }

    /** dropped / offered. */
    public double dropRate() {
        if (result.offered() == 0) return 0;
        return (double) result.dropped() / result.offered();
    }

    /** Số request gửi đi mỗi giây: sent / thời gian phát. */
    public double sentRps() {
        if (result.elapsedNanos() == 0) return 0;
        return (double) result.sent() / (result.elapsedNanos() / 1_000_000_000.0);
    }

    /** Số request thành công mỗi giây: success / thời gian phát. */
    public double successRps() {
        if (result.elapsedNanos() == 0) return 0;
        return (double) success() / (result.elapsedNanos() / 1_000_000_000.0);
    }

    /** Percentile độ trễ (nano giây) của MỌI request đã gửi; rỗng nếu không có request nào. */
    public OptionalLong latencyNanos(double percentile) {
        List<Long> values = result.snapshot().latenciesNanos();

        if (values.isEmpty()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(Percentiles.nearestRank(values, percentile));
    }

    /** Percentile độ trễ (nano giây) của riêng request SUCCESS; rỗng nếu không có request thành công. */
    public OptionalLong successLatencyNanos(double percentile) {
        List<Long> values = result.snapshot().successLatenciesNanos();

        if (values.isEmpty()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(Percentiles.nearestRank(values, percentile));
    }

    /** Percentile độ trễ của riêng các câu trả lời lỗi (khi quá tải chủ yếu là 503); rỗng nếu không có. */
    public OptionalLong errorLatencyNanos(double percentile) {
        List<Long> values = result.snapshot().errorResponseLatenciesNanos();

        if (values.isEmpty()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(Percentiles.nearestRank(values, percentile));
    }

    /** Bản in cho người đọc (mentor viết sẵn, dùng các hàm ở trên). */
    public String toText() {
        return String.format(Locale.ROOT,
                "offered=%d sent=%d dropped=%d (dropRate=%.1f%%)%n"
                        + "success=%d failed=%d (errorRate=%.1f%%)%n"
                        + "errors: http=%d timeout=%d connection=%d%n"
                        + "sentRps=%.1f successRps=%.1f%n"
                        + "latency all     : p50=%s p90=%s p95=%s p99=%s%n"
                        + "latency success : p50=%s p90=%s p95=%s p99=%s%n"
                        + "latency error   : p50=%s p90=%s p95=%s p99=%s%n",
                result.offered(), result.sent(), result.dropped(), dropRate() * 100,
                success(), failed(), errorRate() * 100,
                count(Outcome.HTTP_ERROR), count(Outcome.TIMEOUT), count(Outcome.CONNECTION_ERROR),
                sentRps(), successRps(),
                millis(latencyNanos(50)), millis(latencyNanos(90)), millis(latencyNanos(95)), millis(latencyNanos(99)),
                millis(successLatencyNanos(50)), millis(successLatencyNanos(90)), millis(successLatencyNanos(95)),
                millis(successLatencyNanos(99)),
                millis(errorLatencyNanos(50)), millis(errorLatencyNanos(90)), millis(errorLatencyNanos(95)),
                millis(errorLatencyNanos(99)));
    }

    private static String millis(OptionalLong nanos) {
        return nanos.isPresent() ? String.format(Locale.ROOT, "%.1fms", nanos.getAsLong() / 1e6) : "n/a";
    }
}

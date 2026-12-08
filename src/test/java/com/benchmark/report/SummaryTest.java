package com.benchmark.report;

import com.benchmark.client.LoadGenerator;
import com.benchmark.client.Outcome;
import com.benchmark.client.RequestResult;
import com.benchmark.client.ResultCollector;
import org.junit.jupiter.api.Test;

import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M3.4: tổng hợp một lần chạy. */
class SummaryTest {

    private static final long SECOND = 1_000_000_000L;

    private static void record(ResultCollector collector, Outcome outcome, long latency, int times) {
        for (int i = 0; i < times; i++) {
            collector.record(new RequestResult(outcome, 0, latency));
        }
    }

    /** offered 100, sent 80, dropped 20, trong 2 giây: 20 SUCCESS (chậm), 60 lỗi (nhanh). */
    private static Summary overloaded() {
        ResultCollector collector = new ResultCollector();
        record(collector, Outcome.SUCCESS, 200, 20);
        record(collector, Outcome.HTTP_ERROR, 5, 50);
        record(collector, Outcome.TIMEOUT, 900, 6);
        record(collector, Outcome.CONNECTION_ERROR, 1, 4);
        return new Summary(new LoadGenerator.LoadResult(100, 80, 20, 2 * SECOND, collector.snapshot()));
    }

    @Test
    void counts_andRates() {
        Summary summary = overloaded();

        assertEquals(20, summary.success());
        assertEquals(60, summary.failed());
        assertEquals(0.75, summary.errorRate(), 1e-9);
        assertEquals(0.20, summary.dropRate(), 1e-9);
        assertEquals(40.0, summary.sentRps(), 1e-9);
        assertEquals(10.0, summary.successRps(), 1e-9);
    }

    /** Lỗi trả về nhanh kéo p50 chung xuống, nên phải có con số riêng cho request thành công. */
    @Test
    void latency_allVersusSuccessOnly() {
        Summary summary = overloaded();

        assertEquals(OptionalLong.of(5), summary.latencyNanos(50));
        assertEquals(OptionalLong.of(900), summary.latencyNanos(99));
        assertEquals(OptionalLong.of(200), summary.successLatencyNanos(50));
        assertEquals(OptionalLong.of(200), summary.successLatencyNanos(99));
    }

    @Test
    void nothingSent_givesZeroRates_andNoLatency() {
        Summary summary = new Summary(
                new LoadGenerator.LoadResult(0, 0, 0, 0, new ResultCollector().snapshot()));

        assertEquals(0.0, summary.errorRate());
        assertEquals(0.0, summary.dropRate());
        assertEquals(0.0, summary.sentRps());
        assertEquals(0.0, summary.successRps());
        assertEquals(OptionalLong.empty(), summary.latencyNanos(95));
        assertEquals(OptionalLong.empty(), summary.successLatencyNanos(95));
    }

    @Test
    void allFailed_hasNoSuccessLatency_andTextSaysSo() {
        ResultCollector collector = new ResultCollector();
        record(collector, Outcome.HTTP_ERROR, 5_000_000, 3);
        Summary summary = new Summary(new LoadGenerator.LoadResult(3, 3, 0, SECOND, collector.snapshot()));

        assertEquals(1.0, summary.errorRate(), 1e-9);
        assertEquals(OptionalLong.empty(), summary.successLatencyNanos(95));
        assertTrue(summary.toText().contains("latency success : p50=n/a"), summary.toText());
        assertTrue(summary.toText().contains("p95=5.0ms"), summary.toText());
    }
}

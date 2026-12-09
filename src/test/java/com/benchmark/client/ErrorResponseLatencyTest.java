package com.benchmark.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Tuning 3, bước 1: tách riêng độ trễ của các câu trả lời lỗi (503). */
class ErrorResponseLatencyTest {

    @Test
    void keepsOnlyErrorResponses() {
        ResultCollector collector = new ResultCollector();
        collector.record(new RequestResult(Outcome.SUCCESS, 200, 10));
        collector.record(new RequestResult(Outcome.HTTP_ERROR, 503, 20));
        collector.record(new RequestResult(Outcome.TIMEOUT, 0, 30));
        collector.record(new RequestResult(Outcome.CONNECTION_ERROR, 0, 40));
        collector.record(new RequestResult(Outcome.HTTP_ERROR, 503, 50));

        ResultCollector.Snapshot snapshot = collector.snapshot();

        assertEquals(List.of(20L, 50L), snapshot.errorResponseLatenciesNanos());
        assertEquals(List.of(10L), snapshot.successLatenciesNanos());
        assertEquals(5, snapshot.latenciesNanos().size());
    }
}

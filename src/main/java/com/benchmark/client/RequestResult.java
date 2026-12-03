package com.benchmark.client;

import java.util.Objects;

/** Kết quả bất biến của một request: loại kết quả, mã trạng thái HTTP (0 nếu không có), độ trễ tính bằng nano giây. */
public final class RequestResult {

    private final Outcome outcome;
    private final int statusCode;
    private final long latencyNanos;

    public RequestResult(Outcome outcome, int statusCode, long latencyNanos) {
        this.outcome = Objects.requireNonNull(outcome, "outcome");
        if (latencyNanos < 0) {
            throw new IllegalArgumentException("latencyNanos < 0: " + latencyNanos);
        }
        this.statusCode = statusCode;
        this.latencyNanos = latencyNanos;
    }

    public Outcome outcome() {
        return outcome;
    }

    /** @return mã trạng thái HTTP, hoặc 0 nếu client không nhận được response */
    public int statusCode() {
        return statusCode;
    }

    public long latencyNanos() {
        return latencyNanos;
    }

    @Override
    public String toString() {
        return "RequestResult{" + outcome + ", status=" + statusCode + ", latencyMs=" + latencyNanos / 1_000_000.0 + "}";
    }
}

package com.benchmark.client;

import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Cầu dao: lỗi liên tiếp quá nhiều thì ngừng gửi một lúc.
 *
 * CLOSED: cho gửi. Đủ {@code failureThreshold} lỗi LIÊN TIẾP thì chuyển sang OPEN.
 * OPEN: không cho gửi. Sau {@code cooldown} thì lần xin tiếp theo được đi dò và chuyển sang HALF_OPEN.
 * HALF_OPEN: không cho thêm request nào cho tới khi request dò có kết quả. Thành công thì CLOSED,
 * lỗi thì OPEN và đợi đủ một {@code cooldown} mới.
 *
 * Kết quả của các request cũ về muộn trong lúc OPEN thì bỏ qua. Nhiều thread dùng chung một instance.
 */
public final class CircuitBreaker {

    enum State { CLOSED, OPEN, HALF_OPEN }

    private final int failureThreshold;
    private final long cooldownNanos;
    private final LongSupplier nanoClock;

    private State state = State.CLOSED;
    private int consecutiveFailures;
    private long openedAtNanos;

    /**
     * @param nanoClock đồng hồ, ví dụ {@code System::nanoTime}
     * @throws IllegalArgumentException nếu failureThreshold nhỏ hơn 1 hoặc cooldown không dương
     */
    public CircuitBreaker(int failureThreshold, Duration cooldown, LongSupplier nanoClock) {
        Objects.requireNonNull(cooldown, "cooldown");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        if (failureThreshold < 1) {
            throw new IllegalArgumentException("failureThreshold < 1: " + failureThreshold);
        }
        if (cooldown.isZero() || cooldown.isNegative()) {
            throw new IllegalArgumentException("cooldown must be positive: " + cooldown);
        }
        this.failureThreshold = failureThreshold;
        this.cooldownNanos = cooldown.toNanos();
    }

    /** Xin được gửi một request. */
    public synchronized boolean tryAcquire() {
        if (state == State.CLOSED) {
            return true;
        }

        if (state == State.OPEN && (nanoClock.getAsLong() - openedAtNanos) >= cooldownNanos) {
            state = State.HALF_OPEN;
            return true;
        }

        return false;
    }

    /** Báo một request đã gửi thành công. */
    public synchronized void onSuccess() {
        if (state == State.OPEN) {
            return;
        }

        consecutiveFailures = 0;
        state = State.CLOSED;
    }

    /** Báo một request đã gửi bị lỗi. */
    public synchronized void onFailure() {
        if (state == State.OPEN) {
            return;
        }

        consecutiveFailures++;

        if (consecutiveFailures >= failureThreshold) {
            state = State.OPEN;
            openedAtNanos = nanoClock.getAsLong();
        }
    }
}

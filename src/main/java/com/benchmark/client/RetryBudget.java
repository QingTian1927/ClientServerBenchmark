package com.benchmark.client;

/**
 * Ngân sách retry, giống con heo đất: mỗi request mới bỏ vào {@code retryPercent} xu, mỗi lần gọi lại tốn 100 xu.
 * Nhờ vậy số lần gọi lại không vượt quá {@code retryPercent}% số request. Heo chứa được nhiều nhất tiền của
 * {@code maxSavedRetries} lần gọi lại. Heo mới thì rỗng.
 *
 * Nhiều thread dùng chung một instance.
 */
public final class RetryBudget {

    private static final long COST_OF_ONE_RETRY = 100;

    private final long depositPerRequest;
    private final long capacity;
    private long balance;

    /**
     * @throws IllegalArgumentException nếu retryPercent ngoài [0, 100] hoặc maxSavedRetries nhỏ hơn 1
     */
    public RetryBudget(int retryPercent, int maxSavedRetries) {
        if (retryPercent < 0 || retryPercent > 100) {
            throw new IllegalArgumentException("retryPercent must be in [0, 100]: " + retryPercent);
        }
        if (maxSavedRetries < 1) {
            throw new IllegalArgumentException("maxSavedRetries < 1: " + maxSavedRetries);
        }
        this.depositPerRequest = retryPercent;
        this.capacity = maxSavedRetries * COST_OF_ONE_RETRY;
    }

    /** Gọi một lần cho mỗi request MỚI (không tính lần gọi lại): bỏ xu vào heo, không vượt sức chứa. */
    public synchronized void onRequest() {
        balance = Math.min(balance + depositPerRequest, capacity);
    }

    /** Xin được gọi lại một lần. Đủ tiền thì trừ tiền và trả {@code true}, không đủ thì trả {@code false}. */
    public synchronized boolean tryRetry() {
        if (balance - COST_OF_ONE_RETRY < 0) {
            return false;
        }

        balance -= COST_OF_ONE_RETRY;
        return true;
    }
}

package com.benchmark.client;

/** Tính thời gian chờ trước mỗi lần gọi lại: tăng gấp đôi, có mức trần, và lấy ngẫu nhiên (full jitter). */
public final class Backoff {
    private Backoff() {
    }

    /**
     * Mức trần của lần thử lại thứ {@code retryNumber} là {@code baseMillis * 2^(retryNumber - 1)}, nhưng không
     * vượt {@code maxMillis}. Kết quả là một phần ngẫu nhiên của mức trần đó: {@code (long) (random * mức trần)}.
     *
     * Ví dụ base = 100, max = 1000: mức trần lần lượt là 100, 200, 400, 800, 1000, 1000, ...
     *
     * @param retryNumber lần thử lại thứ mấy, bắt đầu từ 1
     * @param baseMillis  mức trần của lần thử lại đầu tiên, lớn hơn 0
     * @param maxMillis   mức trần lớn nhất, không nhỏ hơn baseMillis
     * @param random      một số ngẫu nhiên trong [0, 1), do người gọi đưa vào để test được
     */
    public static long delayMillis(int retryNumber, long baseMillis, long maxMillis, double random) {
        long ceiling = baseMillis;
        for (int i = 1; i < retryNumber && ceiling < maxMillis; i++) {
            ceiling *= 2L;
        }

        ceiling = Math.min(ceiling, maxMillis);
        return (long) (ceiling * random);
    }
}

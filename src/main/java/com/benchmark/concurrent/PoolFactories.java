package com.benchmark.concurrent;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.*;

/**
 * Bốn cấu hình {@link ThreadPoolExecutor} có hành vi khác nhau khi quá tải, và một hàm mô tả trạng thái pool.
 * Mọi hàm dựng trực tiếp bằng constructor {@code ThreadPoolExecutor}, không dùng lớp {@code Executors}.
 *
 * Task M2.7: xem docs/lessons/M2-07-thread-pool-deep-dive.md.
 */
public final class PoolFactories {

    private PoolFactories() {
    }

    /**
     * Số thread cố định, hàng đợi có giới hạn, quá tải thì ném {@code RejectedExecutionException}.
     *
     * @param threads       số thread (cũng là core và max), tối thiểu 1
     * @param queueCapacity sức chứa hàng đợi, tối thiểu 1
     * @throws NullPointerException     nếu threadFactory null
     * @throws IllegalArgumentException nếu threads hoặc queueCapacity nhỏ hơn 1
     */
    public static ThreadPoolExecutor boundedFixed(int threads, int queueCapacity, ThreadFactory threadFactory) {
        if (threads < 1 || queueCapacity < 1) {
            throw new IllegalArgumentException("threads or queue capacity must be positive");
        }

        return new ThreadPoolExecutor(
                threads,
                threads,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Objects.requireNonNull(threadFactory, "threadFactory"),
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    /**
     * Pool co giãn từ {@code core} tới {@code max} thread. Hàng đợi có giới hạn; quá tải (đủ max thread và đầy
     * hàng đợi) thì ném {@code RejectedExecutionException}. Thread vượt quá core bị thu hồi sau khi rảnh
     * quá {@code keepAlive}.
     *
     * @throws NullPointerException     nếu keepAlive hoặc threadFactory null
     * @throws IllegalArgumentException nếu core < 1, max < core, queueCapacity < 1 hoặc keepAlive âm
     */
    public static ThreadPoolExecutor elastic(int core, int max, int queueCapacity, Duration keepAlive,
                                             ThreadFactory threadFactory) {
        if (
                core < 1 ||
                max < core ||
                queueCapacity < 1 ||
                Objects.requireNonNull(keepAlive, "keepAlive").isNegative()
        ) {
            throw new IllegalArgumentException("core or max or queue capacity must be positive");
        }

        return new ThreadPoolExecutor(
                core,
                max,
                keepAlive.toMillis(),
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Objects.requireNonNull(threadFactory, "threadFactory"),
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    /**
     * Không có hàng đợi: mỗi việc mới giao thẳng cho một thread (tạo mới nếu chưa đủ {@code max} thread);
     * nếu đủ {@code max} thread đều bận thì ném {@code RejectedExecutionException}. Thread rảnh bị thu hồi sau 1 giây.
     *
     * @param max số thread tối đa, tối thiểu 1
     */
    public static ThreadPoolExecutor directHandoff(int max, ThreadFactory threadFactory) {
        if (max < 1) {
            throw new IllegalArgumentException("max must be positive");
        }

        return new ThreadPoolExecutor(
                0,
                max,
                1L,
                TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                Objects.requireNonNull(threadFactory, "threadFactory"),
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    /**
     * Như {@link #boundedFixed} nhưng khi quá tải thì chính thread gọi {@code execute} chạy việc đó
     * (làm chậm bên gửi, không từ chối).
     */
    public static ThreadPoolExecutor callerRuns(int threads, int queueCapacity, ThreadFactory threadFactory) {
        if (threads < 1 || queueCapacity < 1) {
            throw new IllegalArgumentException("threads or queue capacity must be positive");
        }

        return new ThreadPoolExecutor(
                threads,
                threads,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(queueCapacity),
                Objects.requireNonNull(threadFactory, "threadFactory"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    /**
     * Mô tả trạng thái pool đúng dạng
     * {@code "poolSize=2 active=2 queued=2 largest=2 completed=0"}
     * (số thread hiện có, số thread đang chạy việc, số việc đang chờ trong hàng đợi, số thread nhiều nhất từng có,
     * số việc đã hoàn thành).
     */
    public static String describe(ThreadPoolExecutor pool) {
        return String.format("poolSize=%d active=%d queued=%d largest=%d completed=%d",
                pool.getPoolSize(),
                pool.getActiveCount(),
                pool.getQueue().size(),
                pool.getLargestPoolSize(),
                pool.getCompletedTaskCount());
    }
}

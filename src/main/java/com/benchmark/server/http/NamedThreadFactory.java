package com.benchmark.server.http;

import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tạo thread có tên đánh số: prefix1, prefix2, ...
 *
 * Task M2.1 bước 1: xem docs/lessons/M2-01-thread-pool.md.
 */
final class NamedThreadFactory implements ThreadFactory {

    private final String prefix;
    private final AtomicInteger counter = new AtomicInteger();

    NamedThreadFactory(String prefix) {
        if (prefix == null) {
            throw new NullPointerException("prefix is null");
        }
        this.prefix = prefix;
    }

    @Override
    public Thread newThread(Runnable task) {
        Thread newThread = new Thread(task, prefix + counter.incrementAndGet());
        return newThread;
    }
}

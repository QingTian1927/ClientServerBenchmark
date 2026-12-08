package com.benchmark.lab;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Thí nghiệm M3.2: bốn cách đếm chung một con số khi nhiều thread cùng tăng.
 *
 * Chạy: java -cp out/build/classes:out/build/test-classes com.benchmark.lab.CounterLab
 * In ra thời gian (ms) và giá trị cuối so với giá trị đúng, cho 1, 2, 4, 8 thread. Mỗi thread tăng 5.000.000 lần.
 * Kết quả đo được phụ thuộc máy; chỉ so sánh trong cùng một lần chạy.
 */
public final class CounterLab {

    private static final long PER_THREAD = 5_000_000L;

    interface Counter {
        void increment();

        long get();
    }

    static final class Plain implements Counter {
        private long value;

        public void increment() {
            value++;
        }

        public long get() {
            return value;
        }
    }

    static final class Synchronized implements Counter {
        private long value;

        public synchronized void increment() {
            value++;
        }

        public synchronized long get() {
            return value;
        }
    }

    static final class Locked implements Counter {
        private final ReentrantLock lock = new ReentrantLock();
        private long value;

        public void increment() {
            lock.lock();
            try {
                value++;
            } finally {
                lock.unlock();
            }
        }

        public long get() {
            lock.lock();
            try {
                return value;
            } finally {
                lock.unlock();
            }
        }
    }

    static final class Atomic implements Counter {
        private final AtomicLong value = new AtomicLong();

        public void increment() {
            value.incrementAndGet();
        }

        public long get() {
            return value.get();
        }
    }

    static final class Adder implements Counter {
        private final LongAdder value = new LongAdder();

        public void increment() {
            value.increment();
        }

        public long get() {
            return value.sum();
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("cpus=" + Runtime.getRuntime().availableProcessors() + " perThread=" + PER_THREAD);
        // khởi động JIT
        for (int i = 0; i < 2; i++) {
            run(Atomic::new, 2, false);
            run(Adder::new, 2, false);
            run(Synchronized::new, 2, false);
            run(Locked::new, 2, false);
        }
        System.out.printf("%-14s %8s %10s %16s %s%n", "cách đếm", "threads", "ms", "giá trị cuối", "đúng?");
        int[] threadCounts = {1, 2, 4, 8};
        for (int threads : threadCounts) {
            run(Plain::new, threads, true);
            run(Synchronized::new, threads, true);
            run(Locked::new, threads, true);
            run(Atomic::new, threads, true);
            run(Adder::new, threads, true);
            System.out.println();
        }
    }

    private static void run(Supplier<Counter> factory, int threads, boolean print) throws Exception {
        Counter counter = factory.get();
        CountDownLatch start = new CountDownLatch(1);
        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            workers[t] = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (long i = 0; i < PER_THREAD; i++) {
                    counter.increment();
                }
            });
            workers[t].start();
        }
        long t0 = System.nanoTime();
        start.countDown();
        for (Thread worker : workers) {
            worker.join();
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        long expected = PER_THREAD * threads;
        if (print) {
            System.out.printf("%-14s %8d %10d %16d %s%n", counter.getClass().getSimpleName(), threads, ms,
                    counter.get(), counter.get() == expected ? "đúng" : "SAI (mất " + (expected - counter.get()) + ")");
        }
    }
}

package com.benchmark.lab;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phòng thí nghiệm thread pool (M2.7). Chạy:
 *
 * <pre>
 *   java -cp out/build/classes:out/build/test-classes com.benchmark.lab.PoolLab A
 * </pre>
 *
 * Mỗi kịch bản A..E gửi 10 việc, mỗi việc ngủ 300 ms, gửi liên tục không chờ, rồi in kết quả.
 * Kịch bản F so sánh hai cách lên lịch. Tham số cuối dòng lệnh là một chữ cái; bỏ trống thì chạy tất cả.
 */
public final class PoolLab {

    private static final int TASKS = 10;
    private static final long TASK_MS = 300;

    private PoolLab() {
    }

    public static void main(String[] args) throws Exception {
        String which = args.length > 0 ? args[0].toUpperCase() : "ALL";
        for (String name : new String[]{"A", "B", "C", "D", "E"}) {
            if (which.equals("ALL") || which.equals(name)) {
                runBurst(name);
            }
        }
        if (which.equals("ALL") || which.equals("F")) {
            runScheduling();
        }
    }

    private static ThreadPoolExecutor poolFor(String name) {
        BlockingQueue<Runnable> queue;
        switch (name) {
            case "A": // giống Executors.newFixedThreadPool(2)
                return new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>());
            case "B": // giống Executors.newCachedThreadPool()
                return new ThreadPoolExecutor(0, Integer.MAX_VALUE, 60, TimeUnit.SECONDS, new SynchronousQueue<Runnable>());
            case "C":
                return new ThreadPoolExecutor(2, 4, 1, TimeUnit.SECONDS, new ArrayBlockingQueue<Runnable>(2));
            case "D":
                return new ThreadPoolExecutor(2, 4, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
            case "E":
                queue = new ArrayBlockingQueue<>(2);
                return new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, queue,
                        new ThreadPoolExecutor.CallerRunsPolicy());
            default:
                throw new IllegalArgumentException(name);
        }
    }

    private static String describeConfig(String name) {
        switch (name) {
            case "A": return "core=2 max=2 queue=LinkedBlockingQueue (không giới hạn)";
            case "B": return "core=0 max=Integer.MAX_VALUE queue=SynchronousQueue";
            case "C": return "core=2 max=4 queue=ArrayBlockingQueue(2) AbortPolicy";
            case "D": return "core=2 max=4 queue=LinkedBlockingQueue (không giới hạn)";
            case "E": return "core=2 max=2 queue=ArrayBlockingQueue(2) CallerRunsPolicy";
            default: return "?";
        }
    }

    private static void runBurst(String name) throws Exception {
        ThreadPoolExecutor pool = poolFor(name);
        final Map<String, Integer> ranOn = new ConcurrentHashMap<>();
        final AtomicInteger accepted = new AtomicInteger();
        final AtomicInteger rejected = new AtomicInteger();
        long start = System.nanoTime();
        for (int i = 0; i < TASKS; i++) {
            try {
                pool.execute(new Runnable() {
                    public void run() {
                        ranOn.merge(Thread.currentThread().getName(), 1, Integer::sum);
                        try {
                            Thread.sleep(TASK_MS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                });
                accepted.incrementAndGet();
            } catch (java.util.concurrent.RejectedExecutionException e) {
                rejected.incrementAndGet();
            }
        }
        long submitMs = (System.nanoTime() - start) / 1_000_000;
        int largest = pool.getLargestPoolSize();
        int queuedRightAfterSubmit = pool.getQueue().size();
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);
        long totalMs = (System.nanoTime() - start) / 1_000_000;

        Set<String> threads = new TreeSet<>(ranOn.keySet());
        System.out.println("== Kịch bản " + name + ": " + describeConfig(name));
        System.out.println("   gửi 10 việc, mỗi việc ngủ " + TASK_MS + " ms");
        System.out.println("   nhận (không bị từ chối)    : " + accepted.get());
        System.out.println("   bị từ chối                 : " + rejected.get());
        System.out.println("   số thread nhiều nhất       : " + largest);
        System.out.println("   việc nằm trong hàng đợi    : " + queuedRightAfterSubmit + " (ngay sau khi gửi xong)");
        System.out.println("   việc chạy trên mỗi thread  : " + new TreeMap<>(ranOn));
        System.out.println("   thời gian gửi xong 10 việc : ~" + submitMs + " ms");
        System.out.println("   tổng thời gian             : ~" + totalMs + " ms");
        System.out.println();
    }

    private static void runScheduling() throws Exception {
        System.out.println("== Kịch bản F: ScheduledThreadPoolExecutor 1 thread, việc mất 300 ms, chu kỳ 100 ms, quan sát 1500 ms");
        for (String mode : new String[]{"scheduleAtFixedRate", "scheduleWithFixedDelay"}) {
            ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1);
            final AtomicInteger started = new AtomicInteger();
            final long t0 = System.nanoTime();
            final StringBuilder starts = new StringBuilder();
            Runnable task = new Runnable() {
                public void run() {
                    started.incrementAndGet();
                    synchronized (starts) {
                        starts.append((System.nanoTime() - t0) / 1_000_000).append(' ');
                    }
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            };
            if (mode.equals("scheduleAtFixedRate")) {
                scheduler.scheduleAtFixedRate(task, 0, 100, TimeUnit.MILLISECONDS);
            } else {
                scheduler.scheduleWithFixedDelay(task, 0, 100, TimeUnit.MILLISECONDS);
            }
            Thread.sleep(1500);
            scheduler.shutdownNow();
            scheduler.awaitTermination(5, TimeUnit.SECONDS);
            System.out.println("   " + mode + ": số lần bắt đầu = " + started.get() + ", thời điểm bắt đầu (ms) = " + starts.toString().trim());
        }
        System.out.println();
    }
}

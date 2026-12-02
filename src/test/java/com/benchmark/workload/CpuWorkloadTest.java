package com.benchmark.workload;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2.2: workload phải tiêu thụ CPU time thật, đo bằng CPU time của chính thread gọi. */
@Timeout(30)
class CpuWorkloadTest {

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final double NANOS_PER_MS = 1_000_000.0;

    private final CpuWorkload workload = new CpuWorkload();

    // ---- Bước A ----

    @Test
    void negativeDuration_isRejected() {
        assertThrows(IllegalArgumentException.class, () -> workload.run(-1));
    }

    @Test
    void zeroDuration_returnsImmediately() {
        long start = System.nanoTime();

        workload.run(0);

        double wallMs = (System.nanoTime() - start) / NANOS_PER_MS;
        assertTrue(wallMs < 50, "wall ms = " + wallMs);
    }

    // ---- Bước B ----

    @Test
    void run_consumesRequestedCpuTime() {
        double cpuMs = cpuMsOf(() -> workload.run(30));

        assertTrue(cpuMs >= 30, "cpu ms = " + cpuMs + " (Thread.sleep sẽ cho gần 0)");
        assertTrue(cpuMs < 100, "cpu ms = " + cpuMs);
    }

    @Test
    void fiveMsCalls_eachConsumeAtLeastFiveMsCpu() {
        double totalCpuMs = 0;
        for (int i = 0; i < 50; i++) {
            double cpuMs = cpuMsOf(() -> workload.run(5));

            assertTrue(cpuMs >= 5, "call " + i + ": cpu ms = " + cpuMs);
            totalCpuMs += cpuMs;
        }
        assertTrue(totalCpuMs < 400, "total cpu ms = " + totalCpuMs);
    }

    /**
     * Nhiều thread tranh nhau CPU: mỗi lời gọi vẫn phải làm đủ phần việc của mình. Một cách làm chỉ
     * canh đồng hồ treo tường sẽ làm ít việc hơn khi thread bị hệ điều hành tạm dừng.
     */
    @Test
    void manyThreadsCompeting_eachCallStillConsumesRequestedCpuTime() throws Exception {
        int threads = Math.min(100, 5 * Runtime.getRuntime().availableProcessors());
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Double>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return cpuMsOf(() -> workload.run(30));
                }));
            }
            go.countDown();

            for (Future<Double> result : results) {
                double cpuMs = result.get();
                assertTrue(cpuMs >= 30, "cpu ms = " + cpuMs + " với " + threads + " thread");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static double cpuMsOf(Runnable task) {
        long before = THREADS.getCurrentThreadCpuTime();
        task.run();
        return (THREADS.getCurrentThreadCpuTime() - before) / NANOS_PER_MS;
    }
}

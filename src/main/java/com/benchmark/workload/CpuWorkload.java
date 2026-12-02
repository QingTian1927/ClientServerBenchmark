package com.benchmark.workload;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

/**
 * Mock workload tốn CPU thật cho endpoint /work.
 *
 * GIẢ ĐỊNH CHƯA ĐƯỢC MENTOR XÁC NHẬN (câu Q2): "5 ms" là CPU time thật, không phải sleep.
 * Nếu mentor trả lời khác, chỉ cần đổi class này.
 *
 * Task M2.2: xem docs/lessons/M2-02-cpu-workload.md.
 */
public final class CpuWorkload implements Workload {

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static volatile long accumulator;

    /**
     * Chiếm CPU của thread đang gọi trong durationMs mili giây CPU time.
     *
     * @param durationMs thời lượng CPU time cần tiêu thụ, không âm
     * @throws IllegalArgumentException nếu durationMs âm
     */
    public void run(int durationMs) {
        if (durationMs < 0) {
            throw new IllegalArgumentException("durationMs < 0");
        }

        if (durationMs == 0) {
            return;
        }

        long deadline = THREADS.getCurrentThreadCpuTime() + durationMs * 1_000_000L;
        long acc = 1L;

        while (THREADS.getCurrentThreadCpuTime() < deadline) {
            for (int i = 0; i < 1_000; i++) {
                acc = (acc * 31) + i;
            }
        }

        accumulator = acc;
    }
}

package com.benchmark.workload;

/**
 * Việc nặng mà /work phải làm trước khi trả lời.
 *
 * Handler chỉ biết interface này, không biết việc đó là đốt CPU hay chờ (sleep). Nhờ vậy test dùng được
 * workload giả, và đổi giả định Q2 chỉ cần đổi class cài đặt.
 *
 * Task M2.3: xem docs/lessons/M2-03-wire-workload.md.
 */
@FunctionalInterface
public interface Workload {

    /**
     * @param durationMs thời lượng việc cần làm, tính bằng mili giây
     */
    void run(int durationMs);
}

package com.benchmark.lab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Thí nghiệm M3.4: so sánh các cách tóm tắt độ trễ trên dữ liệu bịa sẵn (tính toán thuần, không đo máy).
 * Đoán trước khi chạy. Lab tự cài percentile riêng nên chạy được ngay cả khi bạn chưa làm bài.
 */
public final class PercentileLab {

    public static void main(String[] args) {
        List<Long> a = new ArrayList<>(Collections.nCopies(95, 10L));
        a.addAll(Collections.nCopies(4, 500L));
        a.add(3000L);
        System.out.println("A: 95 request 10 ms, 4 request 500 ms, 1 request 3000 ms");
        System.out.printf("   trung bình=%.1f  p50=%d  p95 nearest-rank=%d  p95 nội suy=%.1f  max=%d%n",
                average(a), nearestRank(a, 50), nearestRank(a, 95), interpolated(a, 95), nearestRank(a, 100));

        List<Long> first = new ArrayList<>(Collections.nCopies(900, 10L));
        List<Long> second = new ArrayList<>(Collections.nCopies(100, 1000L));
        List<Long> both = new ArrayList<>(first);
        both.addAll(second);
        System.out.println("B: cửa sổ 1 có 900 request 10 ms, cửa sổ 2 có 100 request 1000 ms");
        System.out.printf("   trung bình của hai p95=%.1f  p95 của toàn bộ=%d%n",
                (nearestRank(first, 95) + nearestRank(second, 95)) / 2.0, nearestRank(both, 95));

        List<Long> success = new ArrayList<>(Collections.nCopies(180, 20L));
        success.addAll(Collections.nCopies(20, 300L));
        List<Long> all = new ArrayList<>(Collections.nCopies(800, 5L));
        all.addAll(success);
        System.out.println("C: 800 lỗi 503 trong 5 ms; 200 thành công (180 mất 20 ms, 20 mất 300 ms)");
        System.out.printf("   mọi request: p50=%d p95=%d   chỉ thành công: p50=%d p95=%d%n",
                nearestRank(all, 50), nearestRank(all, 95), nearestRank(success, 50), nearestRank(success, 95));
    }

    private static double average(List<Long> values) {
        return values.stream().mapToLong(Long::longValue).average().orElse(0);
    }

    private static long nearestRank(List<Long> values, int percentile) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get((int) Math.ceil(percentile * sorted.size() / 100.0) - 1);
    }

    /** Nội suy tuyến tính giữa hai phần tử gần nhất (kiểu PERCENTILE.INC của bảng tính). */
    private static double interpolated(List<Long> values, int percentile) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        double position = percentile / 100.0 * (sorted.size() - 1);
        int low = (int) Math.floor(position);
        int high = (int) Math.ceil(position);
        return sorted.get(low) + (position - low) * (sorted.get(high) - sorted.get(low));
    }
}

package com.benchmark.client;

import java.util.concurrent.CompletableFuture;

/**
 * Thứ mà bộ phát tải cần ở một client: gửi một request công việc mà không chặn thread gọi.
 * HTTP ({@link WorkClient}) và gRPC ({@link GrpcWorkClient}) cùng cài đặt, nên {@link LoadGenerator} và phần báo cáo
 * dùng chung cho cả hai.
 */
public interface AsyncWorkClient {

    /**
     * Future không bao giờ hoàn tất bằng exception; độ trễ tính từ {@code intendedStartNanos}.
     *
     * @param durationMs         thời lượng công việc yêu cầu server làm
     * @param intendedStartNanos giờ dự định gửi, cùng đồng hồ với {@link System#nanoTime()}
     */
    CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos);
}

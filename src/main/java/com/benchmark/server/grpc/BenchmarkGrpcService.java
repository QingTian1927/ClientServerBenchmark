package com.benchmark.server.grpc;

import com.benchmark.server.grpc.proto.BenchmarkServiceGrpc;
import com.benchmark.server.grpc.proto.WorkRequest;
import com.benchmark.server.grpc.proto.WorkResponse;
import com.benchmark.workload.Workload;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.util.Objects;
import java.util.concurrent.Semaphore;

/**
 * Bản gRPC của GET /work. Khung do mentor viết, phần thân {@link #work} là của bạn.
 *
 * Task M6.2: xem docs/lessons/M6-02-grpc-service.md.
 */
public final class BenchmarkGrpcService extends BenchmarkServiceGrpc.BenchmarkServiceImplBase {

    static final int DEFAULT_DURATION_MS = 5;
    static final int MAX_DURATION_MS = 100;

    /** Mặc định của lớp, giống HTTP; server thật truyền số riêng (xem {@link GrpcServerMain}). */
    private static final int DEFAULT_MAX_CONCURRENT = 4;

    private final Workload workload;
    private final Semaphore permits;

    public BenchmarkGrpcService(Workload workload) {
        this(workload, DEFAULT_MAX_CONCURRENT);
    }

    /**
     * Task M6.3 (khung do mentor thêm): xem docs/lessons/M6-03-grpc-limit.md.
     *
     * @param maxConcurrent số request tối đa chạy workload cùng lúc, tối thiểu 1
     */
    public BenchmarkGrpcService(Workload workload, int maxConcurrent) {
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("maxConcurrent must be at least 1: " + maxConcurrent);
        }
        this.workload = Objects.requireNonNull(workload, "workload");
        this.permits = new Semaphore(maxConcurrent);
    }

    @Override
    public void work(WorkRequest request, StreamObserver<WorkResponse> responseObserver) {
        int durationMs = (request.hasDurationMs() ? request.getDurationMs() : DEFAULT_DURATION_MS);
        if (durationMs < 0 || durationMs > MAX_DURATION_MS) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("duration ms should be between 0 and 100 milliseconds")
                    .asRuntimeException());
            return;
        }

        // Lấy suất TRƯỚC try: đơn bị từ chối không giữ suất nào nên không được chạy vào finally.
        if (!permits.tryAcquire()) {
            responseObserver.onError(Status.RESOURCE_EXHAUSTED.asRuntimeException());
            return;
        }

        try {
            workload.run(durationMs);
        } finally {
            permits.release();
        }

        WorkResponse response = WorkResponse.newBuilder().setDurationMs(durationMs).build();
        responseObserver.onNext(response);
        responseObserver.onCompleted();
    }
}

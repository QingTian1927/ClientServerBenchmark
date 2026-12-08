package com.benchmark.server.grpc;

import com.benchmark.server.grpc.proto.BenchmarkServiceGrpc;
import com.benchmark.server.grpc.proto.WorkRequest;
import com.benchmark.server.grpc.proto.WorkResponse;
import com.benchmark.workload.Workload;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.util.Objects;

/**
 * Bản gRPC của GET /work. Khung do mentor viết, phần thân {@link #work} là của bạn.
 *
 * Task M6.2: xem docs/lessons/M6-02-grpc-service.md.
 */
public final class BenchmarkGrpcService extends BenchmarkServiceGrpc.BenchmarkServiceImplBase {

    static final int DEFAULT_DURATION_MS = 5;
    static final int MAX_DURATION_MS = 100;

    private final Workload workload;

    public BenchmarkGrpcService(Workload workload) {
        this.workload = Objects.requireNonNull(workload, "workload");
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

        workload.run(durationMs);
        WorkResponse response = WorkResponse.newBuilder().setDurationMs(durationMs).build();

        responseObserver.onNext(response);
        responseObserver.onCompleted();
    }
}

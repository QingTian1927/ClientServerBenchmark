package com.benchmark.client;

import com.benchmark.server.grpc.proto.BenchmarkServiceGrpc;
import com.benchmark.server.grpc.proto.WorkRequest;
import com.benchmark.server.grpc.proto.WorkResponse;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Client gRPC cho BenchmarkService. Một instance giữ một kết nối và dùng chung được cho nhiều thread.
 * Khung do mentor viết; {@link #classify} và {@link #getAsync} là của bạn.
 *
 * Task M6.4: xem docs/lessons/M6-04-grpc-client.md.
 */
public final class GrpcWorkClient implements AsyncWorkClient, AutoCloseable {

    private final ManagedChannel channel;
    private final BenchmarkServiceGrpc.BenchmarkServiceStub stub;
    private final Duration requestTimeout;

    public GrpcWorkClient(String host, int port, Duration requestTimeout) {
        Objects.requireNonNull(host, "host");
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
        if (requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("request timeout must be positive");
        }
        this.channel = ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
        this.stub = BenchmarkServiceGrpc.newStub(channel);
    }

    /** Bước A: đổi mã trạng thái gRPC thành loại kết quả của báo cáo. */
    static Outcome classify(Status.Code code) {
        switch (code) {
            case OK:
                return Outcome.SUCCESS;
            case DEADLINE_EXCEEDED:
                return Outcome.TIMEOUT;
            case UNAVAILABLE:
                return Outcome.CONNECTION_ERROR;
            default:
                return Outcome.HTTP_ERROR;
        }
    }

    /** Bước B: gửi một lời gọi Work, hoàn tất future khi có câu trả lời hoặc lỗi. */
    @Override
    public CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos) {
        CompletableFuture<RequestResult> future = new CompletableFuture<>();
        WorkRequest workRequest = WorkRequest.newBuilder().setDurationMs(durationMs).build();

        stub.withDeadlineAfter(requestTimeout.toMillis(), TimeUnit.MILLISECONDS).work(workRequest, new StreamObserver<WorkResponse>() {
            @Override
            public void onNext(WorkResponse value) {}

            @Override
            public void onError(Throwable t) {
                Status.Code code = Status.fromThrowable(t).getCode();
                future.complete(new RequestResult(classify(code), code.value(), System.nanoTime() - intendedStartNanos));
            }

            @Override
            public void onCompleted() {
                future.complete(new RequestResult(Outcome.SUCCESS, Status.OK.getCode().value(), System.nanoTime() - intendedStartNanos));
            }
        });

        return future;
    }

    @Override
    public void close() {
        channel.shutdownNow();
        try {
            channel.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

package com.benchmark.server.grpc;

import com.benchmark.server.grpc.proto.BenchmarkServiceGrpc;
import com.benchmark.server.grpc.proto.WorkRequest;
import com.benchmark.server.grpc.proto.WorkResponse;
import com.benchmark.workload.Workload;
import com.google.common.util.concurrent.ListenableFuture;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Giới hạn số request chạy cùng lúc. Workload giả cho phép "giữ máy pha" đúng lúc test cần. */
class BenchmarkGrpcLimitTest {

    private final AtomicInteger started = new AtomicInteger();
    private Server server;
    private ManagedChannel channel;

    private void start(Workload workload, int maxConcurrent) throws Exception {
        server = ServerBuilder.forPort(0)
                .addService(new BenchmarkGrpcService(workload, maxConcurrent))
                .build()
                .start();
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
    }

    @AfterEach
    void stop() throws Exception {
        if (channel != null) {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private WorkResponse call(WorkRequest request) {
        return BenchmarkServiceGrpc.newBlockingStub(channel).withDeadlineAfter(2, TimeUnit.SECONDS).work(request);
    }

    /** Suất có thể được trả trễ hơn câu trả lời một chút, nên thử lại trong 2 giây. Rò suất thì vẫn đỏ. */
    private WorkResponse callUntilAccepted() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (true) {
            try {
                return call(WorkRequest.getDefaultInstance());
            } catch (StatusRuntimeException e) {
                if (e.getStatus().getCode() != Status.Code.RESOURCE_EXHAUSTED || System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(10);
            }
        }
    }

    @Test
    void requestBeyondTheLimitIsRejectedImmediately() throws Exception {
        CountDownLatch bothInside = new CountDownLatch(2);
        CountDownLatch finish = new CountDownLatch(1);
        start(ms -> {
            started.incrementAndGet();
            bothInside.countDown();
            try {
                finish.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, 2);
        BenchmarkServiceGrpc.BenchmarkServiceFutureStub async = BenchmarkServiceGrpc.newFutureStub(channel);
        ListenableFuture<WorkResponse> first = async.work(WorkRequest.getDefaultInstance());
        ListenableFuture<WorkResponse> second = async.work(WorkRequest.getDefaultInstance());
        try {
            assertTrue(bothInside.await(2, TimeUnit.SECONDS), "hai request đầu phải cùng được chạy");

            StatusRuntimeException e = assertThrows(StatusRuntimeException.class,
                    () -> call(WorkRequest.getDefaultInstance()));

            assertEquals(Status.Code.RESOURCE_EXHAUSTED, e.getStatus().getCode());
            assertEquals(2, started.get(), "request bị từ chối không được chạy workload");

            // Đơn bị từ chối không lấy suất nào, nên cũng không được "trả" suất: đơn tiếp theo vẫn phải bị từ chối.
            StatusRuntimeException again = assertThrows(StatusRuntimeException.class,
                    () -> call(WorkRequest.getDefaultInstance()));
            assertEquals(Status.Code.RESOURCE_EXHAUSTED, again.getStatus().getCode());
            assertEquals(2, started.get());
        } finally {
            finish.countDown();
        }
        assertEquals(5, first.get(2, TimeUnit.SECONDS).getDurationMs());
        assertEquals(5, second.get(2, TimeUnit.SECONDS).getDurationMs());
    }

    @Test
    void permitComesBackAfterSuccess() throws Exception {
        start(ms -> started.incrementAndGet(), 1);

        callUntilAccepted();
        callUntilAccepted();
        callUntilAccepted();

        assertEquals(3, started.get());
    }

    @Test
    void permitComesBackWhenTheWorkloadFails() throws Exception {
        start(ms -> {
            if (started.incrementAndGet() == 1) {
                throw new IllegalStateException("máy pha hỏng (cố ý trong test)");
            }
        }, 1);
        assertThrows(StatusRuntimeException.class, () -> call(WorkRequest.getDefaultInstance()));

        callUntilAccepted();

        assertEquals(2, started.get());
    }

    @Test
    void invalidRequestDoesNotKeepAPermit() throws Exception {
        start(ms -> started.incrementAndGet(), 1);
        assertThrows(StatusRuntimeException.class,
                () -> call(WorkRequest.newBuilder().setDurationMs(-1).build()));

        callUntilAccepted();

        assertEquals(1, started.get());
    }

    @Test
    void limitBelowOneIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new BenchmarkGrpcService(ms -> { }, 0));
    }
}

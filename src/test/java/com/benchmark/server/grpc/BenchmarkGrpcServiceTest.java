package com.benchmark.server.grpc;

import com.benchmark.server.grpc.proto.BenchmarkServiceGrpc;
import com.benchmark.server.grpc.proto.WorkRequest;
import com.benchmark.server.grpc.proto.WorkResponse;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Gọi service qua gRPC thật trên một cổng ngẫu nhiên, với workload giả chỉ ghi lại số được yêu cầu. */
class BenchmarkGrpcServiceTest {

    private final List<Integer> ran = new CopyOnWriteArrayList<>();
    private Server server;
    private ManagedChannel channel;
    private BenchmarkServiceGrpc.BenchmarkServiceBlockingStub client;

    @BeforeEach
    void start() throws Exception {
        server = ServerBuilder.forPort(0).addService(new BenchmarkGrpcService(ran::add)).build().start();
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
        client = BenchmarkServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void stop() throws Exception {
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    private WorkResponse call(WorkRequest request) {
        // Có hạn chờ để service quên trả lời thì test đỏ thay vì treo.
        return client.withDeadlineAfter(2, TimeUnit.SECONDS).work(request);
    }

    private static WorkRequest duration(int ms) {
        return WorkRequest.newBuilder().setDurationMs(ms).build();
    }

    @Test
    void unsetDurationRunsTheDefaultOfFiveMillis() {
        WorkResponse response = call(WorkRequest.getDefaultInstance());

        assertEquals(5, response.getDurationMs());
        assertEquals(List.of(5), ran);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 20, 100})
    void runsTheRequestedDuration(int ms) {
        WorkResponse response = call(duration(ms));

        assertEquals(ms, response.getDurationMs());
        assertEquals(List.of(ms), ran);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 101, 10_000})
    void rejectsOutOfRangeDurationWithoutRunningAnything(int ms) {
        StatusRuntimeException e = assertThrows(StatusRuntimeException.class, () -> call(duration(ms)));

        assertEquals(Status.Code.INVALID_ARGUMENT, e.getStatus().getCode());
        assertEquals(List.of(), ran);
    }
}

package com.benchmark.client;

import com.benchmark.server.grpc.proto.BenchmarkServiceGrpc;
import com.benchmark.server.grpc.proto.WorkRequest;
import com.benchmark.server.grpc.proto.WorkResponse;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Bước B. Server giả trả lời đúng theo kịch bản của từng test. */
class GrpcWorkClientTest {

    private final List<WorkRequest> received = new CopyOnWriteArrayList<>();
    private Server server;
    private GrpcWorkClient client;

    private void start(BiConsumer<WorkRequest, StreamObserver<WorkResponse>> behaviour, Duration timeout)
            throws Exception {
        server = ServerBuilder.forPort(0).addService(new BenchmarkServiceGrpc.BenchmarkServiceImplBase() {
            @Override
            public void work(WorkRequest request, StreamObserver<WorkResponse> observer) {
                received.add(request);
                behaviour.accept(request, observer);
            }
        }).build().start();
        client = new GrpcWorkClient("127.0.0.1", server.getPort(), timeout);
    }

    private static void reply(WorkRequest request, StreamObserver<WorkResponse> observer) {
        observer.onNext(WorkResponse.newBuilder().setDurationMs(request.getDurationMs()).build());
        observer.onCompleted();
    }

    @AfterEach
    void stop() throws Exception {
        if (client != null) {
            client.close();
        }
        if (server != null) {
            server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private RequestResult call(int durationMs) throws Exception {
        return client.getAsync(durationMs, System.nanoTime()).get(3, TimeUnit.SECONDS);
    }

    @Test
    void successSendsTheRequestedDuration() throws Exception {
        start(GrpcWorkClientTest::reply, Duration.ofSeconds(2));

        RequestResult result = call(7);

        assertEquals(Outcome.SUCCESS, result.outcome());
        assertEquals(Status.Code.OK.value(), result.statusCode());
        assertEquals(7, received.get(0).getDurationMs());
    }

    @Test
    void zeroIsSentExplicitly() throws Exception {
        start(GrpcWorkClientTest::reply, Duration.ofSeconds(2));

        call(0);

        assertTrue(received.get(0).hasDurationMs(), "0 phải được gửi đi, không phải bỏ trống");
    }

    @Test
    void busyServerIsRecordedAsAnErrorResponse() throws Exception {
        start((request, observer) -> observer.onError(Status.RESOURCE_EXHAUSTED.asRuntimeException()),
                Duration.ofSeconds(2));

        RequestResult result = call(5);

        assertEquals(Outcome.HTTP_ERROR, result.outcome());
        assertEquals(Status.Code.RESOURCE_EXHAUSTED.value(), result.statusCode());
    }

    @Test
    void silentServerEndsAsTimeout() throws Exception {
        start((request, observer) -> { }, Duration.ofMillis(300));

        RequestResult result = call(5);

        assertEquals(Outcome.TIMEOUT, result.outcome());
        // Phải hết hạn theo timeout 300 ms truyền vào client, không phải một con số khác.
        assertTrue(result.latencyNanos() < TimeUnit.MILLISECONDS.toNanos(1500), result.toString());
    }

    @Test
    void nothingListeningIsAConnectionError() throws Exception {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        client = new GrpcWorkClient("127.0.0.1", freePort, Duration.ofSeconds(2));

        assertEquals(Outcome.CONNECTION_ERROR, call(5).outcome());
    }

    @Test
    void eachCallGetsItsOwnDeadline() throws Exception {
        start(GrpcWorkClientTest::reply, Duration.ofMillis(500));
        assertEquals(Outcome.SUCCESS, call(5).outcome());

        Thread.sleep(700); // lâu hơn timeout: hạn chờ phải tính lại cho lời gọi mới

        assertEquals(Outcome.SUCCESS, call(5).outcome());
    }

    @Test
    void latencyCountsFromTheIntendedStart() throws Exception {
        start(GrpcWorkClientTest::reply, Duration.ofSeconds(2));
        long intended = System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(200);

        RequestResult result = client.getAsync(5, intended).get(3, TimeUnit.SECONDS);

        assertTrue(result.latencyNanos() >= TimeUnit.MILLISECONDS.toNanos(200), result.toString());
    }

    @Test
    @Timeout(10) // future không bao giờ hoàn tất thì bộ phát chờ mãi: cho test đỏ thay vì treo
    void worksWithTheLoadGenerator() throws Exception {
        start(GrpcWorkClientTest::reply, Duration.ofSeconds(2));

        LoadGenerator.LoadResult result = new LoadGenerator(client).run(50, Duration.ofSeconds(1), 5, 100);

        assertEquals(50, result.sent());
        assertEquals(50, result.snapshot().total());
        assertEquals(50, result.snapshot().successLatenciesNanos().size());
    }
}

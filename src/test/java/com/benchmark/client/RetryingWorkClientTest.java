package com.benchmark.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Retry bước 1: gọi lại ngay, chỉ với lỗi có thể thử lại, có giới hạn số lần. */
// Chạy mỗi test trên thread riêng: join() không ngắt được, nên nếu lời giải chặn thread thì test phải fail chứ không treo.
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RetryingWorkClientTest {

    private static final RequestResult OK = new RequestResult(Outcome.SUCCESS, 200, 1);
    private static final RequestResult BUSY = new RequestResult(Outcome.HTTP_ERROR, 503, 1);
    private static final RequestResult BAD_REQUEST = new RequestResult(Outcome.HTTP_ERROR, 400, 1);
    private static final RequestResult SERVER_BUG = new RequestResult(Outcome.HTTP_ERROR, 500, 1);
    private static final RequestResult TIMEOUT = new RequestResult(Outcome.TIMEOUT, 0, 1);
    private static final RequestResult NO_CONNECTION = new RequestResult(Outcome.CONNECTION_ERROR, 0, 1);

    /** Client giả: trả lần lượt các kết quả đã hẹn, hết thì lặp lại kết quả cuối. */
    private static final class Scripted implements AsyncWorkClient {
        private final Deque<RequestResult> script;
        private final List<String> calls = new ArrayList<>();

        private Scripted(RequestResult... results) {
            this.script = new ArrayDeque<>(Arrays.asList(results));
        }

        @Override
        public CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos) {
            calls.add(durationMs + "@" + intendedStartNanos);
            RequestResult next = script.size() > 1 ? script.poll() : script.peek();
            return CompletableFuture.completedFuture(next);
        }
    }

    private static RequestResult send(AsyncWorkClient client) {
        return client.getAsync(5, 123L).join();
    }

    @Test
    void successIsNotRetried() {
        Scripted server = new Scripted(OK);

        assertSame(OK, send(new RetryingWorkClient(server, 3)));
        assertEquals(1, server.calls.size());
    }

    @Test
    void busyThenSuccessReturnsSuccess() {
        Scripted server = new Scripted(BUSY, OK);

        assertSame(OK, send(new RetryingWorkClient(server, 3)));
        assertEquals(2, server.calls.size());
    }

    @Test
    void givesUpAfterMaxRetriesAndReturnsLastResult() {
        RequestResult lastBusy = new RequestResult(Outcome.HTTP_ERROR, 503, 9);
        Scripted server = new Scripted(BUSY, BUSY, BUSY, lastBusy);

        assertSame(lastBusy, send(new RetryingWorkClient(server, 3)));
        assertEquals(4, server.calls.size(), "1 lần gọi đầu + 3 lần thử lại");
    }

    @Test
    void clientErrorIsNotRetried() {
        Scripted server = new Scripted(BAD_REQUEST, OK);

        assertSame(BAD_REQUEST, send(new RetryingWorkClient(server, 3)));
        assertEquals(1, server.calls.size());
    }

    @Test
    void serverBugIsNotRetried() {
        Scripted server = new Scripted(SERVER_BUG, OK);

        assertSame(SERVER_BUG, send(new RetryingWorkClient(server, 3)));
        assertEquals(1, server.calls.size());
    }

    @Test
    void timeoutAndConnectionErrorAreRetried() {
        Scripted server = new Scripted(TIMEOUT, NO_CONNECTION, OK);

        assertSame(OK, send(new RetryingWorkClient(server, 3)));
        assertEquals(3, server.calls.size());
    }

    @Test
    void zeroRetriesMeansOneCall() {
        Scripted server = new Scripted(BUSY, OK);

        assertSame(BUSY, send(new RetryingWorkClient(server, 0)));
        assertEquals(1, server.calls.size());
    }

    @Test
    void everyAttemptKeepsDurationAndIntendedStart() {
        Scripted server = new Scripted(BUSY, BUSY, OK);

        send(new RetryingWorkClient(server, 3));

        assertEquals(List.of("5@123", "5@123", "5@123"), server.calls);
    }

    @Test
    void retriesAreCountedPerRequestButAttemptsAccumulate() {
        Scripted server = new Scripted(BUSY);
        RetryingWorkClient client = new RetryingWorkClient(server, 2);

        send(client);
        send(client);

        assertEquals(6, server.calls.size(), "mỗi request có đủ 2 lượt thử lại của riêng nó");
        assertEquals(6, client.attempts());
    }

    @Test
    void doesNotBlockWhileWaitingForTheServer() {
        CompletableFuture<RequestResult> first = new CompletableFuture<>();
        CompletableFuture<RequestResult> second = new CompletableFuture<>();
        Deque<CompletableFuture<RequestResult>> pending = new ArrayDeque<>(List.of(first, second));
        RetryingWorkClient client = new RetryingWorkClient((durationMs, start) -> pending.poll(), 3);

        CompletableFuture<RequestResult> result = client.getAsync(5, 123L);
        assertFalse(result.isDone());

        first.complete(BUSY);
        assertFalse(result.isDone(), "đang chờ lần thử lại");

        second.complete(OK);
        assertSame(OK, result.join());
    }

    @Test
    void rejectsBadArguments() {
        assertThrows(NullPointerException.class, () -> new RetryingWorkClient(null, 1));
        assertThrows(IllegalArgumentException.class, () -> new RetryingWorkClient(new Scripted(OK), -1));
    }
}

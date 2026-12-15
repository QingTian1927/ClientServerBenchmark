package com.benchmark.client;

import java.util.concurrent.CompletableFuture;

/**
 * Client gửi được kèm mã request do phía gọi sinh. Mọi lần thử lại của cùng một request phải truyền cùng mã, để
 * server nhận ra và không xử lý trùng.
 *
 * <p>{@link AsyncWorkClient} gốc giữ nguyên; chỉ client nào gửi được mã mới cài interface này.
 */
public interface IdempotentAsyncWorkClient extends AsyncWorkClient {

    /**
     * Như {@link #getAsync(int, long)} nhưng gửi kèm {@code requestId} (header Idempotency-Key với HTTP).
     *
     * @param requestId mã request, không âm
     */
    CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos, long requestId);
}

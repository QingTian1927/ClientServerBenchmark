package com.benchmark.client;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Objects;

/**
 * Client gửi GET /work?durationMs=N tới server và đo độ trễ của từng request.
 * Một instance dùng chung được cho nhiều thread.
 *
 * Task M3.1: xem docs/lessons/M3-01-http-client.md.
 */
public final class WorkClient {
    private final HttpClient http;
    private final URI baseUri;
    private final Duration requestTimeout;

    /**
     * @param baseUri        địa chỉ server, ví dụ http://127.0.0.1:8080
     * @param connectTimeout thời gian tối đa để thiết lập kết nối
     * @param requestTimeout thời gian tối đa từ lúc gửi request tới lúc nhận xong response
     * @throws NullPointerException     nếu có tham số null
     * @throws IllegalArgumentException nếu một timeout không dương
     */
    public WorkClient(URI baseUri, Duration connectTimeout, Duration requestTimeout) {
        Objects.requireNonNull(baseUri, "baseUri");
        Objects.requireNonNull(requestTimeout, "requestTimeout");
        Objects.requireNonNull(connectTimeout, "connectTimeout");

        if (connectTimeout.compareTo(Duration.ZERO) <= 0 || requestTimeout.compareTo(Duration.ZERO) <= 0) {
            throw new IllegalArgumentException("connect timeout or request timeout must be positive");
        }

        this.http = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
        this.baseUri = baseUri;
        this.requestTimeout = requestTimeout;
    }

    /**
     * Gửi một request và chờ kết quả. Không ném exception cho lỗi mạng hay lỗi HTTP: chúng được trả về trong kết quả.
     *
     * @param durationMs giá trị gửi lên server, không kiểm tra ở client (server tự validate)
     * @throws InterruptedException nếu thread bị ngắt trong lúc chờ
     */
    public RequestResult get(int durationMs) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUri + "/work?durationMs=" + durationMs))
                .timeout(requestTimeout)
                .GET()
                .build();

        long start = System.nanoTime();
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            long latency = System.nanoTime() - start;

            int statusCode = response.statusCode();
            Outcome outcome = (statusCode < 200 || statusCode > 299) ? Outcome.HTTP_ERROR : Outcome.SUCCESS;
            return new RequestResult(outcome, statusCode, latency);
        } catch (HttpTimeoutException e) {
            return new RequestResult(Outcome.TIMEOUT, 0, System.nanoTime() - start);
        } catch (IOException e) {
            return new RequestResult(Outcome.CONNECTION_ERROR, 0, System.nanoTime() - start);
        }
    }
}

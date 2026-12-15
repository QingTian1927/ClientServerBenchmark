package com.benchmark.report;

import com.benchmark.client.AsyncWorkClient;
import com.benchmark.client.GrpcWorkClient;
import com.benchmark.client.WorkClient;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

/** Chọn client theo URL, và file CSV tương ứng để số HTTP và gRPC không trộn vào nhau. */
final class Clients {

    /** Mặc định 2 giây; {@code -Dclient.timeoutMillis=N} đổi (hạ thấp để mô phỏng mất phản hồi). */
    private static final Duration TIMEOUT = Duration.ofMillis(Long.getLong("client.timeoutMillis", 2000L));

    /** Client kèm việc đóng nó lại khi xong. */
    static final class Opened implements AutoCloseable {
        private final AsyncWorkClient client;
        private final Runnable onClose;

        private Opened(AsyncWorkClient client, Runnable onClose) {
            this.client = client;
            this.onClose = onClose;
        }

        AsyncWorkClient client() {
            return client;
        }

        @Override
        public void close() {
            onClose.run();
        }
    }

    private Clients() {
    }

    static Opened open(URI url) {
        if ("grpc".equals(url.getScheme())) {
            GrpcWorkClient grpc = new GrpcWorkClient(url.getHost(), url.getPort(), TIMEOUT);
            return new Opened(grpc, grpc::close);
        }
        return new Opened(new WorkClient(url, TIMEOUT, TIMEOUT), () -> { });
    }

    static Path csvFile(URI url) {
        return Path.of("results", "grpc".equals(url.getScheme()) ? "benchmark-grpc.csv" : "benchmark.csv");
    }
}

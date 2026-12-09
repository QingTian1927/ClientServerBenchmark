package com.benchmark.server.vertx;

import com.benchmark.workload.CpuWorkload;

/**
 * Entry point: VertxServerMain [port], mặc định 8082.
 * Tuỳ chọn: {@code -Dwork.maxConcurrent} (mặc định 2, như HTTP và gRPC), {@code -Dvertx.eventLoops} (mặc định 1).
 */
public final class VertxServerMain {

    private static final int DEFAULT_PORT = 8082;
    private static final int DEFAULT_MAX_CONCURRENT = 2;
    private static final int DEFAULT_EVENT_LOOPS = 1;

    private VertxServerMain() {
    }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        int maxConcurrent = Integer.getInteger("work.maxConcurrent", DEFAULT_MAX_CONCURRENT);
        int eventLoops = Integer.getInteger("vertx.eventLoops", DEFAULT_EVENT_LOOPS);

        VertxBenchmarkServer server = new VertxBenchmarkServer(new CpuWorkload(), maxConcurrent, eventLoops);
        server.start(port);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }));
        System.out.println("Vert.x server listening on port " + server.port()
                + ", work.maxConcurrent=" + maxConcurrent + ", eventLoops=" + eventLoops);
        // Thread của Vert.x giữ cho JVM sống, nên main không cần chờ.
    }
}

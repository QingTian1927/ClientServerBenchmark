package com.benchmark.server.http;

import java.io.IOException;

/** Entry point: ServerMain [port], mặc định 8080. */
public final class ServerMain {

    private static final int DEFAULT_PORT = 8080;

    private ServerMain() {
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;

        HttpBenchmarkServer server = new HttpBenchmarkServer(port);
        server.start();
        // Chạy khi JVM nhận tín hiệu tắt (Ctrl+C, SIGTERM).
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        System.out.println("HTTP server listening on port " + server.getPort());
    }
}

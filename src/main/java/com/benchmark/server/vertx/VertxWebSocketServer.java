package com.benchmark.server.vertx;

import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.http.HttpServer;

import java.util.concurrent.TimeUnit;

/**
 * Bản Vert.x của server echo WebSocket: chào khi nối ("welcome"), rồi nhắc lại mọi tin ("echo: ...").
 * Cùng giao thức với {@code EchoWebSocketServer}, nhưng vài event loop trông coi mọi kết nối.
 */
public final class VertxWebSocketServer implements AutoCloseable {

    private final Vertx vertx;
    private HttpServer server;

    public VertxWebSocketServer(int eventLoops) {
        this.vertx = Vertx.vertx(new VertxOptions().setEventLoopPoolSize(eventLoops));
    }

    public void start(int port) throws Exception {
        server = vertx.createHttpServer().webSocketHandler(ws -> {
            ws.textMessageHandler(text -> ws.writeTextMessage("echo: " + text));
            ws.writeTextMessage("welcome");
        });
        server.listen(port).toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    public int port() {
        return server.actualPort();
    }

    @Override
    public void close() throws Exception {
        vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    /** VertxWebSocketServer [port], mặc định 8090. {@code -Dvertx.eventLoops} (mặc định 1). */
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8090;
        VertxWebSocketServer server = new VertxWebSocketServer(Integer.getInteger("vertx.eventLoops", 1));
        server.start(port);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }));
        System.out.println("Vert.x WebSocket server: port " + server.port());
    }
}

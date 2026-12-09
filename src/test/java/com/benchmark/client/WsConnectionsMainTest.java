package com.benchmark.client;

import com.benchmark.server.vertx.VertxWebSocketServer;
import com.benchmark.server.ws.EchoWebSocketServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Công cụ đo kết nối phải chạy đúng trên cả hai server trước khi tin số đo của nó. */
@Timeout(60)
class WsConnectionsMainTest {

    private static void check(WsConnectionsMain.Result r, int n) {
        assertEquals(n, r.connected());
        assertEquals(n, r.spikeReplies(), "mọi kết nối phải nhận được câu trả lời của đợt gửi đồng loạt");
        assertTrue(r.probeP50Ms() > 0 && r.probeP50Ms() < 1000, "p50 = " + r.probeP50Ms());
        assertTrue(r.probeP50Ms() <= r.probeP95Ms() && r.probeP95Ms() <= r.probeP99Ms());
    }

    @Test
    void worksAgainstTheThreadPerConnectionServer() throws Exception {
        try (EchoWebSocketServer server = new EchoWebSocketServer(0)) {
            check(WsConnectionsMain.run(URI.create("ws://127.0.0.1:" + server.port()), 250, 20, 0), 250);
        }
    }

    @Test
    void worksAgainstTheVertxServer() throws Exception {
        try (VertxWebSocketServer server = new VertxWebSocketServer(1)) {
            server.start(0);
            check(WsConnectionsMain.run(URI.create("ws://127.0.0.1:" + server.port()), 250, 20, 0), 250);
        }
    }
}

package com.benchmark.server.ws;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Cả ba bước ghép lại, nói chuyện với client WebSocket thật của JDK. */
class EchoWebSocketServerTest {

    @Test
    @Timeout(10)
    void serverSpeaksFirstThenEchoes() throws Exception {
        BlockingQueue<String> inbox = new LinkedBlockingQueue<>();
        WebSocket.Listener listener = new WebSocket.Listener() {
            private final StringBuilder part = new StringBuilder();

            @Override
            public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                part.append(data);
                if (last) {
                    inbox.add(part.toString());
                    part.setLength(0);
                }
                ws.request(1);
                return null;
            }
        };
        try (EchoWebSocketServer server = new EchoWebSocketServer(0)) {
            WebSocket client = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://127.0.0.1:" + server.port()), listener)
                    .get(3, TimeUnit.SECONDS);

            assertEquals("welcome", inbox.poll(3, TimeUnit.SECONDS));

            client.sendText("cà phê", true).get(3, TimeUnit.SECONDS);
            assertEquals("echo: cà phê", inbox.poll(3, TimeUnit.SECONDS));

            client.sendClose(WebSocket.NORMAL_CLOSURE, "xong").get(3, TimeUnit.SECONDS);
        }
    }
}

package com.benchmark.server.http;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(15)
class ResponseCodeCounterTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void get(String path) throws Exception {
        HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path)).GET().build(),
                HttpResponse.BodyHandlers.discarding());
    }

    @Test
    void countsEachStatusCodeSeparately() throws Exception {
        ResponseCodeCounter counter = new ResponseCodeCounter();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", ex -> { ex.sendResponseHeaders(200, -1); ex.close(); }).getFilters().add(counter);
        server.createContext("/busy", ex -> { ex.sendResponseHeaders(503, -1); ex.close(); }).getFilters().add(counter);
        server.start();

        get("/ok");
        get("/ok");
        get("/busy");

        String text = counter.prometheusText();
        assertTrue(text.contains("http_responses_total{code=\"200\"} 2\n"), text);
        assertTrue(text.contains("http_responses_total{code=\"503\"} 1\n"), text);
    }

    @Test
    void aHandlerThatThrowsBeforeAnyResponseIsCountedAsNone() throws Exception {
        ResponseCodeCounter counter = new ResponseCodeCounter();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/boom", ex -> { throw new IOException("boom"); }).getFilters().add(counter);
        server.start();

        try {
            get("/boom");
        } catch (IOException expected) {
            // JDK đóng kết nối khi handler ném lỗi; client thấy lỗi kết nối
        }

        // Client thấy lỗi kết nối trước khi finally của bộ lọc kịp chạy ở server, nên chờ có giới hạn. HttpClient của JDK
        // tự gửi lại GET một lần khi kết nối bị đóng, nên số lần đếm có thể là 1 hoặc 2: chỉ cần mã "none" xuất hiện.
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (!counter.prometheusText().contains("http_responses_total{code=\"none\"} ") && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(counter.prometheusText().contains("http_responses_total{code=\"none\"} "), counter.prometheusText());
    }

    @Test
    void producesAnEmptyBodyWithOnlyTheTypeLineBeforeAnyRequest() {
        assertTrue(new ResponseCodeCounter().prometheusText().equals("# TYPE http_responses_total counter\n"));
    }
}

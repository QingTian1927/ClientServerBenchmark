package com.benchmark.client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Mở N kết nối WebSocket vào server echo rồi đo ba thứ:
 * (1) thời gian mở đủ N kết nối, (2) độ trễ một vòng khứ hồi khi N kết nối đang nằm im, (3) thời gian từ lúc cả N cùng
 * gửi một tin tới lúc nhận đủ N câu trả lời.
 *
 * Dùng: WsConnectionsMain ws://127.0.0.1:8090 [số kết nối] [số lần thăm dò] [giây giữ im lặng]
 * Trong lúc giữ im lặng, chương trình in dòng {@code HOLDING} để script bên ngoài đo thread và bộ nhớ của server.
 */
public final class WsConnectionsMain {

    private static final int BATCH = 200;

    public record Result(int connected, long connectMillis, double probeP50Ms, double probeP95Ms,
                         double probeP99Ms, int spikeReplies, long spikeMillis) {
    }

    private WsConnectionsMain() {
    }

    private static final class Conn implements WebSocket.Listener {
        final CountDownLatch welcomed = new CountDownLatch(1);
        volatile CompletableFuture<Void> reply = new CompletableFuture<>();
        final AtomicInteger echoes;
        WebSocket socket;

        Conn(AtomicInteger echoes) {
            this.echoes = echoes;
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            if (last) {
                if (data.toString().startsWith("welcome")) {
                    welcomed.countDown();
                } else {
                    echoes.incrementAndGet();
                    reply.complete(null);
                }
            }
            ws.request(1);
            return null;
        }
    }

    public static Result run(URI url, int n, int probes, int holdSeconds) throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        AtomicInteger echoes = new AtomicInteger();
        List<Conn> conns = new ArrayList<>(n);

        long t0 = System.nanoTime();
        for (int from = 0; from < n; from += BATCH) {
            List<CompletableFuture<WebSocket>> opening = new ArrayList<>();
            List<Conn> batch = new ArrayList<>();
            for (int i = from; i < Math.min(n, from + BATCH); i++) {
                Conn c = new Conn(echoes);
                batch.add(c);
                opening.add(http.newWebSocketBuilder().buildAsync(url, c));
            }
            for (int i = 0; i < batch.size(); i++) {
                batch.get(i).socket = get(opening.get(i), 30);
                if (!batch.get(i).welcomed.await(30, TimeUnit.SECONDS)) {
                    throw new TimeoutException("không nhận được lời chào");
                }
            }
            conns.addAll(batch);
        }
        long connectMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

        System.out.println("HOLDING connected=" + conns.size());
        System.out.flush();
        Thread.sleep(holdSeconds * 1000L);

        List<Double> rtts = new ArrayList<>();
        for (int i = 0; i < probes; i++) {
            Conn c = conns.get((int) ((i * 7919L) % conns.size()));
            c.reply = new CompletableFuture<>();
            long s = System.nanoTime();
            get(c.socket.sendText("ping", true), 10);
            c.reply.get(10, TimeUnit.SECONDS);
            rtts.add((System.nanoTime() - s) / 1e6);
        }
        Collections.sort(rtts);

        echoes.set(0);
        for (Conn c : conns) {
            c.reply = new CompletableFuture<>();
        }
        long s = System.nanoTime();
        for (Conn c : conns) {
            c.socket.sendText("spike", true);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (echoes.get() < conns.size() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        long spikeMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - s);
        int replies = echoes.get();

        for (Conn c : conns) {
            c.socket.abort();
        }
        return new Result(conns.size(), connectMillis, percentile(rtts, 50), percentile(rtts, 95),
                percentile(rtts, 99), replies, spikeMillis);
    }

    private static double percentile(List<Double> sorted, double p) {
        if (sorted.isEmpty()) {
            return Double.NaN;
        }
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(Math.max(0, rank - 1));
    }

    private static <T> T get(CompletableFuture<T> f, int seconds)
            throws InterruptedException, ExecutionException, TimeoutException {
        return f.get(seconds, TimeUnit.SECONDS);
    }

    public static void main(String[] args) throws Exception {
        URI url = URI.create(args.length > 0 ? args[0] : "ws://127.0.0.1:8090");
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 1000;
        int probes = args.length > 2 ? Integer.parseInt(args[2]) : 200;
        int hold = args.length > 3 ? Integer.parseInt(args[3]) : 5;
        Result r = run(url, n, probes, hold);
        System.out.printf("connected=%d connectMs=%d%n", r.connected(), r.connectMillis());
        System.out.printf("idle roundtrip: p50=%.2fms p95=%.2fms p99=%.2fms (%d probes)%n",
                r.probeP50Ms(), r.probeP95Ms(), r.probeP99Ms(), probes);
        System.out.printf("spike: %d/%d replies in %d ms%n", r.spikeReplies(), r.connected(), r.spikeMillis());
        System.exit(0);
    }
}

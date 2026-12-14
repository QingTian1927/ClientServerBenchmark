package com.benchmark.hbase;

import com.benchmark.report.Percentiles;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Ghi N row vào HBase từ một vài thread và đo độ trễ từng lệnh ghi (phía client, tính cả mạng).
 *
 * Dùng: HBaseWriteMain <master> <số row> [số thread=1] [số bucket=4] [byte data=256] [bảng=work]
 * 200 lần ghi đầu (khởi động, mở kết nối, nạp lớp) không tính vào số đo.
 */
public final class HBaseWriteMain {

    private static final int WARMUP = 200;

    private HBaseWriteMain() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("dùng: HBaseWriteMain <master> <số row> [thread] [bucket] [byte data] [bảng]");
            System.exit(2);
        }
        String master = args[0];
        int count = Integer.parseInt(args[1]);
        int threads = args.length > 2 ? Integer.parseInt(args[2]) : 1;
        int buckets = args.length > 3 ? Integer.parseInt(args[3]) : 4;
        int payload = args.length > 4 ? Integer.parseInt(args[4]) : 256;
        String table = args.length > 5 ? args[5] : "work";

        byte[] data = new byte[payload];
        Arrays.fill(data, (byte) 'x');
        AtomicLong rid = new AtomicLong();

        try (HBaseWriter writer = HBaseWriter.connect(master, table, buckets)) {
            for (int i = 0; i < WARMUP; i++) {
                writer.write(rid.getAndIncrement(), System.currentTimeMillis(), "warmup", data);
            }

            long[] latencyNanos = new long[count];
            AtomicInteger next = new AtomicInteger();
            AtomicInteger errors = new AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(threads, runnable -> {
                Thread t = new Thread(runnable);
                t.setName("hb-writer-" + t.getId());
                return t;
            });
            long start = System.nanoTime();
            for (int w = 0; w < threads; w++) {
                pool.execute(() -> {
                    int i;
                    while ((i = next.getAndIncrement()) < count) {
                        long t0 = System.nanoTime();
                        try {
                            writer.write(rid.getAndIncrement(), System.currentTimeMillis(),
                                    Thread.currentThread().getName(), data);
                            latencyNanos[i] = System.nanoTime() - t0;
                        } catch (IOException e) {
                            errors.incrementAndGet();
                            latencyNanos[i] = -1;
                        }
                    }
                });
            }
            pool.shutdown();
            pool.awaitTermination(30, TimeUnit.MINUTES);
            long elapsedNanos = System.nanoTime() - start;

            List<Long> ok = new ArrayList<>();
            for (long l : latencyNanos) {
                if (l >= 0) {
                    ok.add(l);
                }
            }
            double seconds = elapsedNanos / 1e9;
            System.out.printf("rows=%d threads=%d buckets=%d bytes=%d errors=%d seconds=%.2f rowsPerSec=%.1f%n",
                    count, threads, buckets, payload, errors.get(), seconds, ok.size() / seconds);
            if (!ok.isEmpty()) {
                System.out.printf("put latency ms: p50=%.2f p95=%.2f p99=%.2f max=%.2f%n",
                        Percentiles.nearestRank(ok, 50) / 1e6, Percentiles.nearestRank(ok, 95) / 1e6,
                        Percentiles.nearestRank(ok, 99) / 1e6, Percentiles.nearestRank(ok, 100) / 1e6);
            }
        }
    }
}

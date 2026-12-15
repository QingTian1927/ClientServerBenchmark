package com.benchmark.workload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.benchmark.hbase.HBaseWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.hadoop.hbase.Cell;
import org.apache.hadoop.hbase.CellUtil;
import org.apache.hadoop.hbase.client.Connection;
import org.apache.hadoop.hbase.client.Put;
import org.apache.hadoop.hbase.client.Table;
import org.junit.jupiter.api.Test;

/** Dùng Connection giả (không cần HBase) để xem HBaseWorkload ghi gì cho mỗi request. */
class HBaseWorkloadTest {

    private static final class Recorder {
        final List<Put> puts = Collections.synchronizedList(new ArrayList<>());
        int connectionsClosed;
        IOException failPutWith;
    }

    private static Connection fakeConnection(Recorder r) {
        Table table = (Table) Proxy.newProxyInstance(Table.class.getClassLoader(), new Class<?>[] {Table.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "put" -> {
                        if (r.failPutWith != null) {
                            throw r.failPutWith;
                        }
                        r.puts.add((Put) args[0]);
                        yield null;
                    }
                    case "close" -> null;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "fakeTable";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getTable" -> table;
                    case "close" -> {
                        r.connectionsClosed++;
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "fakeConnection";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static String column(Put put, String qualifier) {
        List<Cell> cells = put.get(HBaseResultStoreAccess.FAMILY, qualifier.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, cells.size(), "thiếu cột m:" + qualifier);
        return new String(CellUtil.cloneValue(cells.get(0)), StandardCharsets.UTF_8);
    }

    /** Lấy family qua lớp công khai của gói hbase, tránh phụ thuộc cách đặt tên ở test này. */
    private static final class HBaseResultStoreAccess {
        static final byte[] FAMILY = com.benchmark.hbase.HBaseResultStore.FAMILY;
    }

    private static HBaseWorkload workload(Recorder r, int payload, long fixedMillis) {
        return new HBaseWorkload(new HBaseWriter(fakeConnection(r), "work", 4), payload, () -> fixedMillis);
    }

    @Test
    void eachRunWritesExactlyOneRowWithTheRequestDetails() {
        Recorder r = new Recorder();
        HBaseWorkload w = workload(r, 10, 1796871600123L);

        w.run(5);

        assertEquals(1, r.puts.size());
        Put put = r.puts.get(0);
        assertEquals("0", column(put, "rid"));
        assertEquals("1796871600123", column(put, "ts"));
        assertEquals(Thread.currentThread().getName(), column(put, "thr"));
        assertEquals(10, column(put, "data").length());
    }

    @Test
    void clientRequestIdIsUsedInsteadOfTheCounter() {
        Recorder r = new Recorder();
        HBaseWorkload w = workload(r, 1, 1);

        w.run(5, 77);

        assertEquals(1, r.puts.size());
        assertEquals("77", column(r.puts.get(0), "rid"));
    }

    @Test
    void sameClientRequestIdTwiceTargetsTheSameRowEvenAtDifferentTimes() {
        Recorder r = new Recorder();
        long[] now = {1000};
        HBaseWorkload w = new HBaseWorkload(new HBaseWriter(fakeConnection(r), "work", 4), 1, () -> now[0]);

        w.run(5, 7);
        now[0] = 9000;
        w.run(5, 7);

        assertEquals(2, r.puts.size());
        assertTrue(java.util.Arrays.equals(r.puts.get(0).getRow(), r.puts.get(1).getRow()),
                "gọi lại cùng mã phải ra cùng row key");
        assertEquals("9000", column(r.puts.get(1), "ts"));
    }

    @Test
    void clientRequestIdDoesNotConsumeTheServerCounter() {
        Recorder r = new Recorder();
        HBaseWorkload w = workload(r, 1, 1);

        w.run(5, 77);
        w.run(5);

        assertEquals("0", column(r.puts.get(1), "rid"));
    }

    @Test
    void failureWithAClientRequestIdIsStillWrapped() {
        Recorder r = new Recorder();
        r.failPutWith = new IOException("hbase down");
        HBaseWorkload w = workload(r, 1, 1);

        assertThrows(UncheckedIOException.class, () -> w.run(5, 7));
    }

    @Test
    void requestIdsCountUpFromZero() {
        Recorder r = new Recorder();
        HBaseWorkload w = workload(r, 1, 1);

        w.run(5);
        w.run(5);
        w.run(5);

        assertEquals(List.of("0", "1", "2"), r.puts.stream().map(p -> column(p, "rid")).toList());
    }

    @Test
    void theRequestedDurationDoesNotChangeWhatIsWritten() {
        Recorder r = new Recorder();
        HBaseWorkload w = workload(r, 4, 1);

        w.run(0);
        w.run(100);

        assertEquals(2, r.puts.size());
        assertEquals(column(r.puts.get(0), "data"), column(r.puts.get(1), "data"));
    }

    @Test
    void payloadHasTheConfiguredNumberOfBytes() {
        Recorder r = new Recorder();
        workload(r, 256, 1).run(5);
        assertEquals(256, column(r.puts.get(0), "data").length());
    }

    @Test
    void ioFailureBecomesUncheckedAndKeepsTheCause() {
        Recorder r = new Recorder();
        r.failPutWith = new IOException("region server down");
        HBaseWorkload w = workload(r, 1, 1);

        UncheckedIOException e = assertThrows(UncheckedIOException.class, () -> w.run(5));

        assertInstanceOf(IOException.class, e.getCause());
        assertEquals("region server down", e.getCause().getMessage());
    }

    @Test
    void closeClosesTheUnderlyingConnection() throws IOException {
        Recorder r = new Recorder();
        workload(r, 1, 1).close();
        assertEquals(1, r.connectionsClosed);
    }

    @Test
    void rejectsBadConstructorArguments() {
        Recorder r = new Recorder();
        HBaseWriter writer = new HBaseWriter(fakeConnection(r), "work", 4);
        assertThrows(IllegalArgumentException.class, () -> new HBaseWorkload(writer, -1, () -> 1));
        assertThrows(NullPointerException.class, () -> new HBaseWorkload(null, 1, () -> 1));
        assertThrows(NullPointerException.class, () -> new HBaseWorkload(writer, 1, null));
    }

    @Test
    void manyThreadsGetDistinctRequestIds() throws Exception {
        Recorder r = new Recorder();
        HBaseWorkload w = workload(r, 1, 1);
        int threads = 8;
        int perThread = 200;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < threads; t++) {
            pool.execute(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < perThread; i++) {
                    w.run(5);
                }
            });
        }
        go.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

        Set<String> rids = new HashSet<>();
        for (Put p : new ArrayList<>(r.puts)) {
            rids.add(column(p, "rid"));
        }
        assertEquals(threads * perThread, rids.size(), "mỗi request phải có rid riêng");
    }
}

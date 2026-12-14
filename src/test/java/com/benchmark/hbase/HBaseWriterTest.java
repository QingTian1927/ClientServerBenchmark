package com.benchmark.hbase;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.apache.hadoop.hbase.Cell;
import org.apache.hadoop.hbase.CellUtil;
import org.apache.hadoop.hbase.TableName;
import org.apache.hadoop.hbase.client.Connection;
import org.apache.hadoop.hbase.client.Put;
import org.apache.hadoop.hbase.client.Table;
import org.junit.jupiter.api.Test;

/** Dùng Connection và Table giả (không cần HBase đang chạy) để kiểm cách HBaseWriter dùng chúng. */
class HBaseWriterTest {

    private static final byte[] DATA = "xyz".getBytes(StandardCharsets.UTF_8);

    private static final class Recorder {
        final List<Put> puts = new ArrayList<>();
        final List<TableName> tablesRequested = new ArrayList<>();
        int tablesClosed;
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
                    case "close" -> {
                        r.tablesClosed++;
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "fakeTable";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getTable" -> {
                        r.tablesRequested.add((TableName) args[0]);
                        yield table;
                    }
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

    @Test
    void writeSendsTheRowAndColumnsFromBuildPut() throws IOException {
        Recorder r = new Recorder();
        HBaseWriter writer = new HBaseWriter(fakeConnection(r), "work", 4);

        writer.write(42, 1796871600123L, "worker-1", DATA);

        assertEquals(1, r.puts.size());
        Put put = r.puts.get(0);
        assertArrayEquals("2-1796871600123-000000042".getBytes(StandardCharsets.UTF_8), put.getRow());
        List<Cell> thr = put.get(HBaseResultStore.FAMILY, "thr".getBytes(StandardCharsets.UTF_8));
        assertEquals("worker-1", new String(CellUtil.cloneValue(thr.get(0)), StandardCharsets.UTF_8));
        List<Cell> data = put.get(HBaseResultStore.FAMILY, "data".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals(DATA, CellUtil.cloneValue(data.get(0)));
    }

    @Test
    void writeUsesTheConfiguredTable() throws IOException {
        Recorder r = new Recorder();
        new HBaseWriter(fakeConnection(r), "work", 4).write(1, 1, "t", DATA);
        assertEquals(List.of(TableName.valueOf("work")), r.tablesRequested);
    }

    @Test
    void everyWriteTakesAndClosesItsOwnTableAndKeepsTheConnectionOpen() throws IOException {
        Recorder r = new Recorder();
        HBaseWriter writer = new HBaseWriter(fakeConnection(r), "work", 4);

        writer.write(1, 1, "t", DATA);
        writer.write(2, 2, "t", DATA);
        writer.write(3, 3, "t", DATA);

        assertEquals(3, r.tablesRequested.size(), "mỗi lần ghi lấy một Table mới từ connection dùng chung");
        assertEquals(3, r.tablesClosed, "mỗi Table phải được đóng");
        assertEquals(0, r.connectionsClosed, "ghi không được đóng connection dùng chung");
    }

    @Test
    void tableIsClosedAndErrorPropagatesWhenPutFails() {
        Recorder r = new Recorder();
        r.failPutWith = new IOException("region server down");
        HBaseWriter writer = new HBaseWriter(fakeConnection(r), "work", 4);

        IOException e = assertThrows(IOException.class, () -> writer.write(1, 1, "t", DATA));

        assertEquals("region server down", e.getMessage());
        assertEquals(1, r.tablesClosed, "Table vẫn phải đóng khi put lỗi");
        assertEquals(0, r.connectionsClosed);
    }

    @Test
    void closeClosesTheSharedConnectionOnce() throws IOException {
        Recorder r = new Recorder();
        HBaseWriter writer = new HBaseWriter(fakeConnection(r), "work", 4);
        assertFalse(r.connectionsClosed > 0);

        writer.close();

        assertEquals(1, r.connectionsClosed);
        assertTrue(r.puts.isEmpty());
    }
}

package com.benchmark.hbase;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.apache.hadoop.hbase.Cell;
import org.apache.hadoop.hbase.CellUtil;
import org.apache.hadoop.hbase.client.Put;
import org.junit.jupiter.api.Test;

class HBaseResultStoreTest {

    @Test
    void rowKeyHasBucketThen13DigitTimeThen9DigitRid() {
        assertEquals("2-1796871600123-000000042", HBaseResultStore.rowKey(42, 1796871600123L, 4));
    }

    @Test
    void bucketIsRidModuloBuckets() {
        assertEquals('0', HBaseResultStore.rowKey(8, 1796871600123L, 4).charAt(0));
        assertEquals('1', HBaseResultStore.rowKey(9, 1796871600123L, 4).charAt(0));
        assertEquals('3', HBaseResultStore.rowKey(7, 1796871600123L, 4).charAt(0));
    }

    @Test
    void smallTimeIsPaddedTo13Digits() {
        assertEquals("1-0000000000005-000000001", HBaseResultStore.rowKey(1, 5, 4));
    }

    @Test
    void sortingKeysAsTextFollowsNumericRid() {
        String two = HBaseResultStore.rowKey(2, 1796871600123L, 1);
        String ten = HBaseResultStore.rowKey(10, 1796871600123L, 1);
        assertTrue(two.compareTo(ten) < 0, "req 2 phải đứng trước req 10");
    }

    @Test
    void sameMillisecondDifferentRidGivesDifferentKeys() {
        assertNotEquals(HBaseResultStore.rowKey(1, 1796871600123L, 1), HBaseResultStore.rowKey(2, 1796871600123L, 1));
    }

    @Test
    void rejectsBadArguments() {
        assertThrows(IllegalArgumentException.class, () -> HBaseResultStore.rowKey(1, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> HBaseResultStore.rowKey(-1, 1, 4));
        assertThrows(IllegalArgumentException.class, () -> HBaseResultStore.rowKey(1, -1, 4));
    }

    @Test
    void putUsesTheRowKeyAndFourColumnsInFamilyM() {
        byte[] data = "xyz".getBytes(StandardCharsets.UTF_8);
        Put put = HBaseResultStore.buildPut(42, 1796871600123L, "worker-1", data, 4);

        assertArrayEquals("2-1796871600123-000000042".getBytes(StandardCharsets.UTF_8), put.getRow());
        assertEquals("42", value(put, "rid"));
        assertEquals("1796871600123", value(put, "ts"));
        assertEquals("worker-1", value(put, "thr"));
        assertEquals("xyz", value(put, "data"));
    }

    @Test
    void familyIsLiterallyM() {
        assertArrayEquals("m".getBytes(StandardCharsets.UTF_8), HBaseResultStore.FAMILY);
    }

    private static String value(Put put, String qualifier) {
        java.util.List<Cell> cells = put.get(HBaseResultStore.FAMILY, qualifier.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, cells.size(), "thiếu cột m:" + qualifier);
        return new String(CellUtil.cloneValue(cells.get(0)), StandardCharsets.UTF_8);
    }
}

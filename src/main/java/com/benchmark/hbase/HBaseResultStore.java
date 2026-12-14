package com.benchmark.hbase;

import org.apache.hadoop.hbase.client.Put;
import org.apache.hadoop.hbase.util.Bytes;

import java.nio.charset.StandardCharsets;

/**
 * Dựng dữ liệu một request sẽ ghi vào HBase. Chỉ có phần thuần (không cần HBase đang chạy).
 *
 * <p>Thiết kế (đã chốt trong buổi học):
 * <ul>
 *   <li>1 row mỗi request, family {@code m}.</li>
 *   <li>Khoá: {@code <bucket>-<epochMillis 13 số>-<rid 9 số>}, ví dụ {@code 2-1796871600123-000000042};
 *       {@code bucket = rid % buckets}.</li>
 *   <li>Cột: {@code rid}, {@code ts} (epochMillis), {@code thr} (tên thread) là chữ thập phân/UTF-8;
 *       {@code data} là byte thô.</li>
 * </ul>
 */
public final class HBaseResultStore {

    public static final byte[] FAMILY = "m".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    private HBaseResultStore() {
    }

    /**
     * Dựng row key. Ném {@link IllegalArgumentException} nếu {@code buckets <= 0},
     * {@code rid < 0} hoặc {@code epochMillis < 0}.
     */
    public static String rowKey(long rid, long epochMillis, int buckets) {
        if (buckets <= 0) {
            throw new IllegalArgumentException("buckets must be positive");
        }
        if (rid < 0) {
            throw new IllegalArgumentException("rid must not be negative");
        }
        if (epochMillis < 0) {
            throw new IllegalArgumentException("epochMillis must not be negative");
        }

        long bucket = rid % buckets;
        return String.format("%d-%013d-%09d", bucket, epochMillis, rid);
    }

    /** Dựng một {@link Put} đủ 4 cột cho request này, row là {@link #rowKey}. */
    public static Put buildPut(long rid, long epochMillis, String threadName, byte[] data, int buckets) {
        Put put = new Put(rowKey(rid, epochMillis, buckets).getBytes(StandardCharsets.UTF_8));

        put.addColumn(FAMILY, "rid".getBytes(StandardCharsets.UTF_8), Long.toString(rid).getBytes(StandardCharsets.UTF_8));
        put.addColumn(FAMILY, "ts".getBytes(StandardCharsets.UTF_8), Long.toString(epochMillis).getBytes(StandardCharsets.UTF_8));
        put.addColumn(FAMILY, "thr".getBytes(StandardCharsets.UTF_8), threadName.getBytes(StandardCharsets.UTF_8));
        put.addColumn(FAMILY, "data".getBytes(StandardCharsets.UTF_8), data);

        return put;
    }
}

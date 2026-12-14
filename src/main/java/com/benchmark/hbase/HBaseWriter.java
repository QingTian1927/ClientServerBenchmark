package com.benchmark.hbase;

import java.io.IOException;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.hbase.HBaseConfiguration;
import org.apache.hadoop.hbase.TableName;
import org.apache.hadoop.hbase.client.Connection;
import org.apache.hadoop.hbase.client.ConnectionFactory;
import org.apache.hadoop.hbase.client.Put;
import org.apache.hadoop.hbase.client.Table;

/**
 * Ghi kết quả từng request vào HBase. Giữ MỘT {@link Connection} dùng chung cho mọi lần ghi
 * (mở kết nối rất tốn kém, lại an toàn khi nhiều thread dùng chung).
 * {@link Table} thì nhẹ: lấy mới từ connection cho mỗi lần ghi và đóng ngay sau đó.
 */
public final class HBaseWriter implements AutoCloseable {

    private final Connection connection;
    private final TableName tableName;
    private final int buckets;

    public HBaseWriter(Connection connection, String tableName, int buckets) {
        this.connection = connection;
        this.tableName = TableName.valueOf(tableName);
        this.buckets = buckets;
    }

    /**
     * Mở kết nối thật tới HBase, hỏi thẳng master (ví dụ {@code "hbase"} hoặc {@code "hbase:16000"}).
     * Không đi qua ZooKeeper: ZooKeeper nhúng của HBase standalone chỉ nghe trên 127.0.0.1 trong container
     * nên client ở container khác không tới được.
     */
    public static HBaseWriter connect(String master, String tableName, int buckets) throws IOException {
        Configuration conf = HBaseConfiguration.create();
        conf.set("hbase.client.registry.impl", "org.apache.hadoop.hbase.client.RpcConnectionRegistry");
        conf.set("hbase.client.bootstrap.servers", master.contains(":") ? master : master + ":16000");
        return new HBaseWriter(ConnectionFactory.createConnection(conf), tableName, buckets);
    }

    /**
     * Ghi một row cho request này (dùng {@link HBaseResultStore#buildPut}). Ném {@link IOException} nếu HBase lỗi;
     * dù lỗi hay không, {@link Table} phải được đóng; {@link Connection} thì KHÔNG đóng ở đây.
     */
    public void write(long rid, long epochMillis, String threadName, byte[] data) throws IOException {
        Put put = HBaseResultStore.buildPut(rid, epochMillis, threadName, data, buckets);

        try (Table table = connection.getTable(tableName)) {
            table.put(put);
        }
    }

    /** Đóng kết nối dùng chung (gọi một lần khi tắt chương trình). */
    @Override
    public void close() throws IOException {
        connection.close();
    }
}

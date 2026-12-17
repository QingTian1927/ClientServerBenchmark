package com.benchmark.kafka;

import com.benchmark.hbase.HBaseWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;

/**
 * Lấy message từ Kafka ra và ghi vào HBase (phía "nhận" của hộp thư).
 *
 * <ul>
 *   <li>Key của message là mã request (chữ thập phân) và được dùng làm {@code rid}; giờ ghi là giờ của message
 *       ({@code ConsumerRecord.timestamp()}); value là dữ liệu của row.</li>
 *   <li>{@link #pollOnce} chỉ báo cho Kafka "đã xong" (commit offset) SAU KHI mọi message của lượt đó đã ghi xong
 *       vào HBase. Nếu ghi lỗi thì không commit, lần sau Kafka giao lại các message đó (ít nhất một lần).
 *       Giao lại không gây hại vì row key chỉ tính từ {@code rid}.</li>
 * </ul>
 */
public final class KafkaHBaseSink implements AutoCloseable {

    private final Consumer<String, String> consumer;
    private final HBaseWriter writer;
    /** Việc chạy trước khi ghi mỗi message; dùng để làm chậm sink có chủ đích khi đo. {@code null} = không có. */
    private final Runnable beforeEachWrite;
    private volatile long lastRecordTimestamp;

    public KafkaHBaseSink(Consumer<String, String> consumer, HBaseWriter writer) {
        this(consumer, writer, null);
    }

    /** Như trên, thêm việc phụ chạy trước khi ghi từng message (ví dụ đốt CPU vài mili giây). */
    public KafkaHBaseSink(Consumer<String, String> consumer, HBaseWriter writer, Runnable beforeEachWrite) {
        this.consumer = Objects.requireNonNull(consumer, "consumer");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.beforeEachWrite = beforeEachWrite;
    }

    /** Giờ (mili giây epoch) mà Kafka gán cho message cuối cùng đã ghi; 0 nếu chưa ghi message nào. */
    public long lastRecordTimestamp() {
        return lastRecordTimestamp;
    }

    /**
     * Lấy một lượt message (chờ tối đa {@code timeout}), ghi hết vào HBase, rồi commit.
     *
     * @return số message đã ghi (0 nếu không có message nào)
     * @throws IOException nếu ghi HBase lỗi; khi đó KHÔNG commit
     */
    public int pollOnce(Duration timeout) throws IOException {
        ConsumerRecords<String, String> records = consumer.poll(timeout);
        for (ConsumerRecord<String, String> record : records) {
            if (beforeEachWrite != null) {
                beforeEachWrite.run();
            }
            writer.write(
                    Long.parseLong(record.key()),
                    record.timestamp(),
                    Thread.currentThread().getName(),
                    record.value().getBytes(StandardCharsets.UTF_8)
            );
            lastRecordTimestamp = record.timestamp();
        }

        consumer.commitSync();
        return records.count();
    }

    @Override
    public void close() throws IOException {
        consumer.close();
        writer.close();
    }
}

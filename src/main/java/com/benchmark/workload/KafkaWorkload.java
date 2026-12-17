package com.benchmark.workload;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;

/**
 * Việc /work làm khi nối với Kafka: thay vì ghi HBase ngay trong request, bỏ một message vào topic rồi trả lời.
 * Một chương trình khác (consumer) lấy message ra và ghi vào HBase theo tốc độ của nó.
 *
 * <ul>
 *   <li>Key của message là mã request (chữ thập phân), value là {@code payloadBytes} ký tự {@code x}.</li>
 *   <li>Hàm {@code run} chờ Kafka xác nhận đã nhận message rồi mới trả về: trả lời thành công nghĩa là message đã nằm
 *       trong Kafka, chưa có nghĩa là đã ghi vào HBase.</li>
 *   <li>Lỗi gửi được bọc thành {@link UncheckedIOException} để server trả 500, giống {@link HBaseWorkload}.</li>
 * </ul>
 */
public final class KafkaWorkload implements IdempotentWorkload, AutoCloseable {

    private final Producer<String, String> producer;
    private final String topic;
    private final String payload;
    private final AtomicLong nextRid = new AtomicLong();

    /**
     * @param payloadBytes số ký tự của value trong mỗi message, không âm
     */
    public KafkaWorkload(Producer<String, String> producer, String topic, int payloadBytes) {
        this.producer = Objects.requireNonNull(producer, "producer");
        this.topic = Objects.requireNonNull(topic, "topic");
        if (payloadBytes < 0) {
            throw new IllegalArgumentException("payloadBytes < 0: " + payloadBytes);
        }
        char[] chars = new char[payloadBytes];
        Arrays.fill(chars, 'x');
        this.payload = new String(chars);
    }

    @Override
    public void run(int durationMs) {
        run(durationMs, nextRid.getAndIncrement());
    }

    /** Bỏ một message có key là {@code requestId} vào topic và chờ Kafka xác nhận. */
    @Override
    public void run(int durationMs, long requestId) {
        try {
            producer.send(new ProducerRecord<>(topic, Long.toString(requestId), payload)).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new IOException(e));
        } catch (ExecutionException e) {
            throw new UncheckedIOException(new IOException(e));
        }
    }

    /** Đóng producer. */
    @Override
    public void close() {
        producer.close();
    }
}

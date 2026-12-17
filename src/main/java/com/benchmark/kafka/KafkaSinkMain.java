package com.benchmark.kafka;

import com.benchmark.hbase.HBaseWriter;
import com.benchmark.workload.CpuWorkload;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;

/**
 * Chương trình nhận: lấy message từ Kafka và ghi vào HBase bằng {@link KafkaHBaseSink}, lặp cho tới khi bị tắt.
 *
 * <p>Cấu hình qua {@code -D}: {@code kafka.bootstrap} (mặc định kafka:9092), {@code kafka.topic} (work),
 * {@code kafka.group} (work-sink), {@code hbase.master} (hbase), {@code hbase.table} (work), {@code hbase.buckets} (4).
 * {@code sink.workMillis} (mặc định 0) đốt CPU từng ấy mili giây trước khi ghi mỗi message, để làm chậm sink có chủ đích.
 * Mỗi 5 giây in số message đã ghi và tuổi của message đang xử lý (giờ hiện tại trừ giờ Kafka gán cho nó).
 */
public final class KafkaSinkMain {

    private KafkaSinkMain() {
    }

    public static void main(String[] args) throws Exception {
        String bootstrap = System.getProperty("kafka.bootstrap", "kafka:9092");
        String topic = System.getProperty("kafka.topic", "work");
        String group = System.getProperty("kafka.group", "work-sink");
        String master = System.getProperty("hbase.master", "hbase");
        String table = System.getProperty("hbase.table", "work");
        int buckets = Integer.getInteger("hbase.buckets", 4);

        Properties props = new Properties();
        props.put("bootstrap.servers", bootstrap);
        props.put("group.id", group);
        props.put("key.deserializer", StringDeserializer.class.getName());
        props.put("value.deserializer", StringDeserializer.class.getName());
        // Tự commit tắt: chỉ commit sau khi ghi HBase xong (KafkaHBaseSink làm việc đó).
        props.put("enable.auto.commit", "false");
        props.put("auto.offset.reset", "earliest");

        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props);
        consumer.subscribe(List.of(topic));
        HBaseWriter writer = HBaseWriter.connect(master, table, buckets);
        int workMillis = Integer.getInteger("sink.workMillis", 0);
        CpuWorkload cpu = new CpuWorkload();
        KafkaHBaseSink sink = new KafkaHBaseSink(consumer, writer, workMillis > 0 ? () -> cpu.run(workMillis) : null);

        AtomicBoolean running = new AtomicBoolean(true);
        Thread main = Thread.currentThread();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            running.set(false);
            try {
                main.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));

        AtomicLong total = new AtomicLong();
        long lastReport = System.nanoTime();
        System.out.println("sink: topic=" + topic + " group=" + group + " bootstrap=" + bootstrap + " workMillis=" + workMillis);
        try {
            while (running.get()) {
                total.addAndGet(sink.pollOnce(Duration.ofMillis(500)));
                if (System.nanoTime() - lastReport > 5_000_000_000L) {
                    long last = sink.lastRecordTimestamp();
                    long ageMs = last == 0 ? -1 : System.currentTimeMillis() - last;
                    System.out.println("sink: written=" + total.get() + " ageMs=" + ageMs);
                    lastReport = System.nanoTime();
                }
            }
        } finally {
            System.out.println("sink: stopping, written=" + total.get());
            sink.close();
        }
    }
}

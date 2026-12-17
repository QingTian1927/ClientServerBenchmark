package com.benchmark.kafka;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.benchmark.hbase.HBaseResultStore;
import com.benchmark.hbase.HBaseWriter;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.hadoop.hbase.Cell;
import org.apache.hadoop.hbase.CellUtil;
import org.apache.hadoop.hbase.client.Connection;
import org.apache.hadoop.hbase.client.Put;
import org.apache.hadoop.hbase.client.Table;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** MockConsumer và Connection giả (không cần Kafka hay HBase chạy): xem sink ghi gì và commit lúc nào. */
@Timeout(10)
class KafkaHBaseSinkTest {

    private static final TopicPartition TP = new TopicPartition("work", 0);

    private static final class Recorder {
        final List<Put> puts = Collections.synchronizedList(new ArrayList<>());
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
                    case "close" -> null;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "fakeConnection";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static MockConsumer<String, String> consumerWith(String... keyValueTimestamp) {
        MockConsumer<String, String> consumer = new MockConsumer<>("earliest");
        consumer.assign(List.of(TP));
        consumer.updateBeginningOffsets(Map.of(TP, 0L));
        long offset = 0;
        for (String spec : keyValueTimestamp) {
            String[] p = spec.split(",");
            consumer.addRecord(new ConsumerRecord<>("work", 0, offset++, Long.parseLong(p[2]), TimestampType.CREATE_TIME,
                    0, 0, p[0], p[1], new RecordHeaders(), Optional.empty()));
        }
        return consumer;
    }

    private static String column(Put put, String qualifier) {
        List<Cell> cells = put.get(HBaseResultStore.FAMILY, qualifier.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, cells.size(), "thiếu cột m:" + qualifier);
        return new String(CellUtil.cloneValue(cells.get(0)), StandardCharsets.UTF_8);
    }

    private static Long committedOffset(MockConsumer<String, String> consumer) {
        OffsetAndMetadata committed = consumer.committed(Set.of(TP)).get(TP);
        return committed == null ? null : committed.offset();
    }

    @Test
    void writesEachMessageWithTheKeyAsRidAndTheMessageTimeAsTs() throws IOException {
        Recorder r = new Recorder();
        MockConsumer<String, String> consumer = consumerWith("42,xx,1796871600123");
        KafkaHBaseSink sink = new KafkaHBaseSink(consumer, new HBaseWriter(fakeConnection(r), "work", 4));

        int written = sink.pollOnce(Duration.ofMillis(10));

        assertEquals(1, written);
        Put put = r.puts.get(0);
        assertEquals("42", column(put, "rid"));
        assertEquals("1796871600123", column(put, "ts"));
        assertEquals("xx", column(put, "data"));
        assertArrayEquals(HBaseResultStore.rowKey(42, 4).getBytes(StandardCharsets.UTF_8), put.getRow());
    }

    @Test
    void commitsTheOffsetAfterEveryMessageIsWritten() throws IOException {
        Recorder r = new Recorder();
        MockConsumer<String, String> consumer = consumerWith("1,a,1000", "2,b,1001", "3,c,1002");
        KafkaHBaseSink sink = new KafkaHBaseSink(consumer, new HBaseWriter(fakeConnection(r), "work", 4));

        assertEquals(3, sink.pollOnce(Duration.ofMillis(10)));

        assertEquals(3, r.puts.size());
        assertEquals(3L, committedOffset(consumer), "đã ghi hết 3 message nên offset được commit phải là 3");
    }

    @Test
    void aFailedWriteIsThrownAndNothingIsCommitted() {
        Recorder r = new Recorder();
        r.failPutWith = new IOException("hbase down");
        MockConsumer<String, String> consumer = consumerWith("1,a,1000", "2,b,1001");
        KafkaHBaseSink sink = new KafkaHBaseSink(consumer, new HBaseWriter(fakeConnection(r), "work", 4));

        assertThrows(IOException.class, () -> sink.pollOnce(Duration.ofMillis(10)));

        assertNull(committedOffset(consumer), "ghi lỗi thì không được báo Kafka là đã xong");
    }

    @Test
    void aMessageDeliveredTwiceLandsOnTheSameRow() throws IOException {
        Recorder r = new Recorder();
        MockConsumer<String, String> consumer = consumerWith("7,a,1000", "7,a,1000");
        KafkaHBaseSink sink = new KafkaHBaseSink(consumer, new HBaseWriter(fakeConnection(r), "work", 4));

        sink.pollOnce(Duration.ofMillis(10));

        assertEquals(2, r.puts.size());
        assertArrayEquals(r.puts.get(0).getRow(), r.puts.get(1).getRow(), "giao lại phải ghi đè đúng row cũ");
    }

    @Test
    void anEmptyPollWritesNothingAndReturnsZero() throws IOException {
        Recorder r = new Recorder();
        MockConsumer<String, String> consumer = consumerWith();
        KafkaHBaseSink sink = new KafkaHBaseSink(consumer, new HBaseWriter(fakeConnection(r), "work", 4));

        assertEquals(0, sink.pollOnce(Duration.ofMillis(10)));
        assertEquals(0, r.puts.size());
    }

    @Test
    void theExtraWorkRunsOncePerMessageBeforeItsWrite() throws IOException {
        Recorder r = new Recorder();
        MockConsumer<String, String> consumer = consumerWith("1,a,1000", "2,b,1001", "3,c,1002");
        List<Integer> putsSeenByTheWork = new ArrayList<>();
        KafkaHBaseSink sink = new KafkaHBaseSink(consumer, new HBaseWriter(fakeConnection(r), "work", 4),
                () -> putsSeenByTheWork.add(r.puts.size()));

        sink.pollOnce(Duration.ofMillis(10));

        assertEquals(List.of(0, 1, 2), putsSeenByTheWork, "việc phụ chạy trước lần ghi của chính message đó");
    }

    @Test
    void remembersTheTimeOfTheLastWrittenMessage() throws IOException {
        Recorder r = new Recorder();
        MockConsumer<String, String> consumer = consumerWith("1,a,1000", "2,b,2500");
        KafkaHBaseSink sink = new KafkaHBaseSink(consumer, new HBaseWriter(fakeConnection(r), "work", 4));

        assertEquals(0, sink.lastRecordTimestamp());
        sink.pollOnce(Duration.ofMillis(10));

        assertEquals(2500, sink.lastRecordTimestamp());
    }
}

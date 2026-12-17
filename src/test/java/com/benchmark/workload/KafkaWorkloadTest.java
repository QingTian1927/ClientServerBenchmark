package com.benchmark.workload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.UncheckedIOException;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Dùng MockProducer (không cần Kafka chạy) để xem KafkaWorkload gửi gì. */
@Timeout(10)
class KafkaWorkloadTest {

    private static MockProducer<String, String> mock() {
        return new MockProducer<>(true, null, new StringSerializer(), new StringSerializer());
    }

    @Test
    void sendsOneMessageWithTheRequestIdAsKey() {
        MockProducer<String, String> producer = mock();
        KafkaWorkload w = new KafkaWorkload(producer, "work", 3);

        w.run(5, 77);

        assertEquals(1, producer.history().size());
        ProducerRecord<String, String> sent = producer.history().get(0);
        assertEquals("work", sent.topic());
        assertEquals("77", sent.key());
        assertEquals("xxx", sent.value());
    }

    @Test
    void sameRequestIdTwiceSendsTwoMessagesWithTheSameKey() {
        MockProducer<String, String> producer = mock();
        KafkaWorkload w = new KafkaWorkload(producer, "work", 1);

        w.run(5, 7);
        w.run(5, 7);

        assertEquals(List.of("7", "7"), producer.history().stream().map(ProducerRecord::key).toList());
    }

    @Test
    void withoutARequestIdTheServerCounterIsUsed() {
        MockProducer<String, String> producer = mock();
        KafkaWorkload w = new KafkaWorkload(producer, "work", 1);

        w.run(5);
        w.run(5);

        assertEquals(List.of("0", "1"), producer.history().stream().map(ProducerRecord::key).toList());
    }

    @Test
    void waitsForKafkaToConfirmBeforeReturning() {
        MockProducer<String, String> producer = new MockProducer<>(false, null, new StringSerializer(), new StringSerializer());
        KafkaWorkload w = new KafkaWorkload(producer, "work", 1);
        Thread caller = new Thread(() -> w.run(5, 1));

        caller.start();
        try {
            caller.join(300);
            assertTrue(caller.isAlive(), "chưa được xác nhận thì run chưa được trả về");
            producer.completeNext();
            caller.join(5_000);
            assertTrue(!caller.isAlive(), "được xác nhận rồi thì run phải trả về");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aFailedSendIsThrownAsUncheckedIOException() {
        MockProducer<String, String> producer = new MockProducer<>(true, null, new StringSerializer(), new StringSerializer()) {
            @Override
            public synchronized Future<RecordMetadata> send(ProducerRecord<String, String> record) {
                return CompletableFuture.failedFuture(new RuntimeException("broker down"));
            }
        };
        KafkaWorkload w = new KafkaWorkload(producer, "work", 1);

        assertThrows(UncheckedIOException.class, () -> w.run(5, 1));
    }

    @Test
    void closeClosesTheProducer() {
        MockProducer<String, String> producer = mock();
        new KafkaWorkload(producer, "work", 1).close();

        assertTrue(producer.closed());
    }

    @Test
    void rejectsNegativePayload() {
        assertThrows(IllegalArgumentException.class, () -> new KafkaWorkload(mock(), "work", -1));
    }
}

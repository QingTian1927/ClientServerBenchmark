package com.benchmark.server.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(15)
class QueueWaitExecutorTest {

    private static String value(String text, String metric) {
        for (String line : text.split("\n")) {
            if (line.startsWith(metric + " ")) {
                return line.substring(metric.length() + 1);
            }
        }
        throw new AssertionError("không thấy " + metric + " trong:\n" + text);
    }

    @Test
    void runsEveryTaskAndCountsThem() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        QueueWaitExecutor exec = new QueueWaitExecutor(pool);
        CountDownLatch done = new CountDownLatch(3);

        for (int i = 0; i < 3; i++) {
            exec.execute(done::countDown);
        }

        assertTrue(done.await(5, TimeUnit.SECONDS));
        pool.shutdown();
        pool.awaitTermination(5, TimeUnit.SECONDS);
        assertEquals("3", value(exec.prometheusText(), "worker_queue_wait_seconds_count"));
    }

    @Test
    void aTaskStuckBehindABusyThreadShowsALongWait() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        QueueWaitExecutor exec = new QueueWaitExecutor(pool);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch secondDone = new CountDownLatch(1);

        exec.execute(() -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        started.await();
        exec.execute(secondDone::countDown);
        Thread.sleep(150);
        release.countDown();

        assertTrue(secondDone.await(5, TimeUnit.SECONDS));
        pool.shutdown();
        pool.awaitTermination(5, TimeUnit.SECONDS);
        String text = exec.prometheusText();
        double totalSeconds = Double.parseDouble(value(text, "worker_queue_wait_seconds_sum"));
        assertTrue(totalSeconds >= 0.14, "tác vụ thứ hai chờ khoảng 150 ms nhưng tổng chờ chỉ " + totalSeconds + "\n" + text);
        // Tác vụ đầu không chờ, tác vụ thứ hai chờ hơn 50 ms nên nằm ở nấc tràn: bucket le=0.05 chỉ đếm tác vụ đầu.
        assertEquals("1", value(text, "worker_queue_wait_seconds_bucket{le=\"0.05\"}"));
        assertEquals("2", value(text, "worker_queue_wait_seconds_bucket{le=\"+Inf\"}"));
    }
}

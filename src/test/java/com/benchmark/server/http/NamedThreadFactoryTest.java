package com.benchmark.server.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Bước 1 của M2.1. */
@Timeout(10)
class NamedThreadFactoryTest {

    private static final Runnable NO_OP = () -> { };

    @Test
    void names_areNumberedFromOne() {
        NamedThreadFactory factory = new NamedThreadFactory("w-");

        assertEquals("w-1", factory.newThread(NO_OP).getName());
        assertEquals("w-2", factory.newThread(NO_OP).getName());
    }

    @Test
    void eachFactory_hasItsOwnCounter() {
        new NamedThreadFactory("a-").newThread(NO_OP);

        assertEquals("b-1", new NamedThreadFactory("b-").newThread(NO_OP).getName());
    }

    @Test
    void newThread_isNotStarted() {
        Thread thread = new NamedThreadFactory("w-").newThread(NO_OP);

        assertEquals(Thread.State.NEW, thread.getState());
    }

    @Test
    void startedThread_runsGivenTask() throws InterruptedException {
        AtomicBoolean ran = new AtomicBoolean();
        Thread thread = new NamedThreadFactory("w-").newThread(() -> ran.set(true));

        thread.start();
        thread.join(2_000);

        assertTrue(ran.get());
    }

    @Test
    void nullPrefix_isRejectedImmediately() {
        assertThrows(NullPointerException.class, () -> new NamedThreadFactory(null));
    }

    /** Có thể không bắt được race condition ở mọi lần chạy: pass chưa chứng minh code thread-safe. */
    @Test
    void concurrentCalls_produceUniqueNames() throws InterruptedException, ExecutionException {
        NamedThreadFactory factory = new NamedThreadFactory("w-");
        Callable<List<String>> job = () -> {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < 1_000; i++) {
                names.add(factory.newThread(NO_OP).getName());
            }
            return names;
        };
        ExecutorService callers = Executors.newFixedThreadPool(8);
        try {
            Set<String> allNames = new HashSet<>();
            for (Future<List<String>> result : callers.invokeAll(Collections.nCopies(8, job))) {
                allNames.addAll(result.get());
            }

            assertEquals(8_000, allNames.size());
        } finally {
            callers.shutdownNow();
        }
    }
}

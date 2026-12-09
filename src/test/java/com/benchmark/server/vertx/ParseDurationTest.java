package com.benchmark.server.vertx;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Bước A. */
class ParseDurationTest {

    @Test
    void missingParameterUsesTheDefault() {
        assertEquals(5, VertxBenchmarkServer.parseDurationMs(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1", "5", "100"})
    void acceptsNumbersFromZeroToOneHundred(String raw) {
        assertEquals(Integer.parseInt(raw), VertxBenchmarkServer.parseDurationMs(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "101", "99999", "abc", "", "5.5", " 5", "99999999999"})
    void rejectsEverythingElse(String raw) {
        assertThrows(IllegalArgumentException.class, () -> VertxBenchmarkServer.parseDurationMs(raw));
    }
}

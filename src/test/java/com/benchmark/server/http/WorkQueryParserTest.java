package com.benchmark.server.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Bước 1 của M1.3: unit test cho hàm parse, không cần mở server. */
class WorkQueryParserTest {

    @Test
    void nullQuery_returnsDefault() {
        assertEquals(5, WorkHandler.parseDurationMs(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "verbose=1", "xdurationMs=3", "durationms=3"})
    void parameterAbsent_returnsDefault(String query) {
        assertEquals(5, WorkHandler.parseDurationMs(query));
    }

    @ParameterizedTest
    @CsvSource({
            "durationMs=0, 0",
            "durationMs=10, 10",
            "durationMs=100, 100",
            "verbose=1&durationMs=7, 7",
            "durationMs=7&verbose=1, 7"
    })
    void validValue_isReturned(String query, int expected) {
        assertEquals(expected, WorkHandler.parseDurationMs(query));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "durationMs=-1",
            "durationMs=101",
            "durationMs=abc",
            "durationMs=1.5",
            "durationMs=99999999999",
            "durationMs=",
            "durationMs",
            "durationMs=1=2",
            "durationMs=1&durationMs=2"
    })
    void invalidValue_throwsIllegalArgument(String query) {
        assertThrows(IllegalArgumentException.class, () -> WorkHandler.parseDurationMs(query));
    }
}

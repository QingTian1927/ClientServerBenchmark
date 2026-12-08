package com.benchmark.report;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** M3.4: percentile theo nearest rank. */
class PercentilesTest {

    private static List<Long> oneTo(long n) {
        return LongStream.rangeClosed(1, n).boxed().collect(Collectors.toList());
    }

    @Test
    void picksTheValueAtTheCeiledRank() {
        List<Long> values = List.of(15L, 20L, 35L, 40L, 50L);

        assertEquals(15, Percentiles.nearestRank(values, 5));
        assertEquals(20, Percentiles.nearestRank(values, 30));
        assertEquals(20, Percentiles.nearestRank(values, 40));
        assertEquals(35, Percentiles.nearestRank(values, 50));
        assertEquals(50, Percentiles.nearestRank(values, 100));
    }

    @Test
    void singleValue_isEveryPercentile() {
        assertEquals(7, Percentiles.nearestRank(List.of(7L), 1));
        assertEquals(7, Percentiles.nearestRank(List.of(7L), 99));
    }

    /** Số thực làm tròn: 7 / 100 * 100 trong double lớn hơn 7 một chút, ceil sẽ ra 8. */
    @Test
    void exactRanks_areNotPushedUpByFloatingPoint() {
        for (int p = 1; p <= 100; p++) {
            assertEquals(p, Percentiles.nearestRank(oneTo(100), p), "p" + p);
        }
    }

    @Test
    void unsortedInput_isSortedWithoutBeingModified() {
        List<Long> values = new ArrayList<>(Arrays.asList(30L, 10L, 20L));

        assertEquals(20, Percentiles.nearestRank(values, 50));
        assertEquals(Arrays.asList(30L, 10L, 20L), values, "không được sắp xếp tại chỗ");
        assertEquals(20, Percentiles.nearestRank(List.of(30L, 10L, 20L), 50));
    }

    @Test
    void badArguments_areRejected() {
        assertThrows(NullPointerException.class, () -> Percentiles.nearestRank(null, 50));
        assertThrows(IllegalArgumentException.class, () -> Percentiles.nearestRank(List.of(), 50));
        assertThrows(IllegalArgumentException.class, () -> Percentiles.nearestRank(List.of(1L), 0));
        assertThrows(IllegalArgumentException.class, () -> Percentiles.nearestRank(List.of(1L), 100.1));
        assertThrows(IllegalArgumentException.class, () -> Percentiles.nearestRank(List.of(1L), -1));
    }
}

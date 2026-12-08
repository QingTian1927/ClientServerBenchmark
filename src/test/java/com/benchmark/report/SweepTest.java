package com.benchmark.report;

import com.benchmark.client.LoadGenerator;
import com.benchmark.client.Outcome;
import com.benchmark.client.RequestResult;
import com.benchmark.client.ResultCollector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M4.2: chạy nhiều mức tải. Dùng bộ chạy giả, không cần server. */
class SweepTest {

    private final List<String> calls = new ArrayList<>();

    private final Sweep.LevelRunner fake = (rps, duration) -> {
        calls.add(rps + "@" + duration.toSeconds());
        ResultCollector collector = new ResultCollector();
        collector.record(new RequestResult(Outcome.SUCCESS, 200, 1_000_000));
        return new LoadGenerator.LoadResult(1, 1, 0, 1_000_000_000L, collector.snapshot());
    };

    private static List<String> firstColumn(Path csv) throws IOException {
        List<String> values = new ArrayList<>();
        for (String line : Files.readAllLines(csv)) {
            values.add(line.split(",")[0]);
        }
        return values;
    }

    @Test
    void parseLevels_keepsOrder_andIgnoresSpaces() {
        assertEquals(List.of(100, 400, 1000), Sweep.parseLevels("100,400,1000"));
        assertEquals(List.of(1000, 100), Sweep.parseLevels(" 1000 , 100 "));
        assertEquals(List.of(5), Sweep.parseLevels("5"));
    }

    @Test
    void parseLevels_rejectsBadText() {
        for (String bad : new String[]{"", "   ", "abc", "100,,200", "0", "100,-1"}) {
            assertThrows(IllegalArgumentException.class, () -> Sweep.parseLevels(bad), "\"" + bad + "\"");
        }
    }

    @Test
    void run_warmsUpFirst_thenEveryLevel_andRecordsOnlyTheLevels(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("out").resolve("sweep.csv");

        Sweep.run(fake, List.of(100, 400), Duration.ofSeconds(5), Duration.ofSeconds(10), csv);

        assertEquals(List.of("100@5", "100@10", "400@10"), calls);
        assertEquals(List.of("target_rps", "100", "400"), firstColumn(csv));
    }

    @Test
    void run_zeroWarmup_isSkipped(@TempDir Path dir) throws Exception {
        Sweep.run(fake, List.of(7), Duration.ZERO, Duration.ofSeconds(2), dir.resolve("a").resolve("s.csv"));

        assertEquals(List.of("7@2"), calls);
    }

    @Test
    void run_keepsEarlierRows_whenALaterLevelFails(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("out").resolve("sweep.csv");
        Sweep.LevelRunner failsAt300 = (rps, duration) -> {
            if (rps == 300) {
                throw new IllegalStateException("server chết");
            }
            return fake.run(rps, duration);
        };

        assertThrows(IllegalStateException.class, () -> Sweep.run(
                failsAt300, List.of(100, 200, 300), Duration.ZERO, Duration.ofSeconds(1), csv));

        assertTrue(Files.exists(csv), "các mức đã chạy phải được ghi ngay");
        assertEquals(List.of("target_rps", "100", "200"), firstColumn(csv));
    }
}

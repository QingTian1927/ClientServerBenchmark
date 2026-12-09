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
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** M4.1: báo cáo CSV. */
class CsvReportTest {

    private static final long MS = 1_000_000L;

    private static void record(ResultCollector collector, Outcome outcome, long millis, int times) {
        for (int i = 0; i < times; i++) {
            collector.record(new RequestResult(outcome, 0, millis * MS));
        }
    }

    private static Summary overloaded() {
        ResultCollector collector = new ResultCollector();
        record(collector, Outcome.SUCCESS, 200, 20);
        record(collector, Outcome.HTTP_ERROR, 5, 50);
        record(collector, Outcome.TIMEOUT, 900, 6);
        record(collector, Outcome.CONNECTION_ERROR, 1, 4);
        return new Summary(new LoadGenerator.LoadResult(100, 80, 20, 2_000 * MS, collector.snapshot()));
    }

    private static final String EXPECTED =
            "50,100,80,20,20,50,6,4,0.7500,40.0,10.0,5.000,200.000,900.000,900.000,200.000,5.000,5.000";

    @Test
    void row_matchesHeaderOrder() {
        assertEquals(EXPECTED, CsvReport.row(50, overloaded()));
    }

    /** Máy đặt tiếng Việt in 0,75 thay vì 0.75, làm vỡ cột CSV. */
    @Test
    void row_usesDotDecimals_onAnyMachineLanguage() {
        Locale before = Locale.getDefault();
        Locale.setDefault(new Locale("vi", "VN"));
        try {
            assertEquals(EXPECTED, CsvReport.row(50, overloaded()));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void row_leavesMissingPercentilesEmpty() {
        Summary nothing = new Summary(
                new LoadGenerator.LoadResult(10, 0, 10, 1_000 * MS, new ResultCollector().snapshot()));

        assertEquals("10,10,0,10,0,0,0,0,0.0000,0.0,0.0,,,,,,,", CsvReport.row(10, nothing));
    }

    @Test
    void append_createsFolderAndHeaderOnce_andKeepsOldRows(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("results").resolve("benchmark.csv");

        CsvReport.append(file, "first");
        CsvReport.append(file, "second");

        assertEquals(List.of(CsvReport.HEADER, "first", "second"), Files.readAllLines(file));
        assertEquals(CsvReport.HEADER + "\nfirst\nsecond\n", Files.readString(file));
    }
}

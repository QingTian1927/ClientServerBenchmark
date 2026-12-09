package com.benchmark.report;

import com.benchmark.client.Outcome;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Ghi kết quả benchmark ra file CSV: dòng đầu là tên cột, mỗi lần chạy thêm một dòng.
 *
 * Task M4.1: xem docs/lessons/M4-01-csv-report.md.
 */
public final class CsvReport {

    /** Tên cột. Thứ tự các giá trị trong {@link #row} phải khớp đúng thứ tự này. */
    public static final String HEADER = "target_rps,offered,sent,dropped,"
            + "success,http_error,timeout,connection_error,"
            + "error_rate,sent_rps,success_rps,"
            + "p50_ms,p90_ms,p95_ms,p99_ms,success_p95_ms,error_p50_ms,error_p95_ms";

    private CsvReport() {
    }

    /**
     * Một dòng CSV (không có ký tự xuống dòng). Số nguyên in thẳng; error_rate 4 chữ số thập phân (0..1);
     * hai cột RPS 1 chữ số; các cột mili giây 3 chữ số. Percentile không có dữ liệu thì để TRỐNG (không ghi 0).
     * Dấu thập phân luôn là dấu chấm, bất kể ngôn ngữ của máy.
     */
    public static String row(int targetRps, Summary summary) {
        // Mỗi dòng đối số ứng với một nhóm cột trong HEADER, cùng thứ tự.
        return String.format(Locale.ROOT,
                "%d,%d,%d,%d," + "%d,%d,%d,%d," + "%.4f,%.1f,%.1f," + "%s,%s,%s,%s,%s,%s,%s",
                targetRps, summary.offered(), summary.sent(), summary.dropped(),
                summary.count(Outcome.SUCCESS), summary.count(Outcome.HTTP_ERROR),
                summary.count(Outcome.TIMEOUT), summary.count(Outcome.CONNECTION_ERROR),
                summary.errorRate(), summary.sentRps(), summary.successRps(),
                millis(summary.latencyNanos(50)), millis(summary.latencyNanos(90)),
                millis(summary.latencyNanos(95)), millis(summary.latencyNanos(99)),
                millis(summary.successLatencyNanos(95)),
                millis(summary.errorLatencyNanos(50)), millis(summary.errorLatencyNanos(95)));
    }

    /** Đổi nano giây sang chuỗi mili giây; không có dữ liệu thì để trống. */
    private static String millis(OptionalLong nanos) {
        return nanos.isPresent() ? String.format(Locale.ROOT, "%.3f", nanos.getAsLong() / 1_000_000.0) : "";
    }

    /**
     * Thêm một dòng vào cuối file. File chưa có thì tạo (kể cả thư mục cha) và ghi {@link #HEADER} trước.
     * Không được xóa các dòng đã có. Mỗi dòng kết thúc bằng '\n', mã hóa UTF-8.
     */
    public static void append(Path file, String row) throws IOException {
        Files.createDirectories(file.getParent());
        if (Files.notExists(file)) {
            Files.writeString(file, HEADER + '\n' + row + '\n');
        } else {
            Files.writeString(file, row + '\n', StandardOpenOption.APPEND);
        }
    }
}

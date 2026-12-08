package com.benchmark.report;

import com.benchmark.client.LoadGenerator;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Chạy lần lượt nhiều mức RPS, mỗi mức ghi một dòng vào CSV. Trước đó có một lần làm nóng, không ghi lại.
 *
 * Task M4.2: xem docs/lessons/M4-02-sweep.md.
 */
public final class Sweep {

    /** Một lần chạy tải. Tách thành interface để test không cần server thật. */
    public interface LevelRunner {
        LoadGenerator.LoadResult run(int rps, Duration duration) throws InterruptedException;
    }

    private Sweep() {
    }

    /**
     * Đổi chuỗi như {@code "100,400,1000"} thành danh sách số, giữ nguyên thứ tự; cho phép khoảng trắng quanh số.
     *
     * @throws IllegalArgumentException nếu chuỗi rỗng, có phần không phải số, hoặc có số nhỏ hơn 1
     */
    public static List<Integer> parseLevels(String text) {
        List<Integer> levels = new ArrayList<>();
        String[] textValues = text.split(",");

        for (String value : textValues) {
            try {
                int level = Integer.parseInt(value.trim());
                if (level < 1) {
                    throw new IllegalArgumentException("Invalid level: " + value);
                }

                levels.add(level);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid level: " + value);
            }
        }

        return levels;
    }

    /**
     * 1. Nếu {@code warmup} khác 0: chạy một lần ở mức ĐẦU TIÊN trong thời gian {@code warmup}, bỏ kết quả.
     * 2. Với từng mức theo thứ tự: chạy trong {@code measure}, rồi ghi ngay một dòng vào {@code csv}
     *    (ghi ngay để nếu mức sau lỗi thì các mức trước không mất).
     *
     * Các lần chạy nối tiếp nhau, không chạy song song.
     */
    public static void run(LevelRunner runner, List<Integer> levels, Duration warmup, Duration measure, Path csv)
            throws InterruptedException, IOException {

        if (!warmup.isZero()) {
            runner.run(levels.get(0), warmup);
        }

        for (Integer level : levels) {
            LoadGenerator.LoadResult result = runner.run(level, measure);
            Summary summary = new Summary(result);
            CsvReport.append(csv, CsvReport.row(level, summary));
        }
    }
}

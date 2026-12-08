package com.benchmark.report;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Tính percentile theo phương pháp "nearest rank".
 *
 * Task M3.4: xem docs/lessons/M3-03-summary.md.
 */
public final class Percentiles {

    private Percentiles() {
    }

    /**
     * Sắp tăng dần, lấy phần tử ở hạng {@code ceil(percentile * n / 100)} (hạng đếm từ 1).
     * Không được làm thay đổi danh sách đầu vào (nó có thể là danh sách bất biến).
     *
     * @param values     các giá trị, thứ tự tùy ý, không rỗng
     * @param percentile trong khoảng (0, 100]
     * @throws NullPointerException     nếu values null
     * @throws IllegalArgumentException nếu values rỗng hoặc percentile ngoài khoảng
     */
    public static long nearestRank(List<Long> values, double percentile) {
        if (percentile <= 0 || percentile > 100) {
            throw new IllegalArgumentException("percentile must be between 0 and 100");
        }

        Objects.requireNonNull(values, "values");
        if (values.isEmpty()) {
            throw new IllegalArgumentException("values must not be empty");
        };

        List<Long> sortedValues = new ArrayList<>(values);
        Collections.sort(sortedValues);

        int rank = (int) Math.ceil(percentile * values.size() / 100);
        return sortedValues.get(rank - 1);
    }
}

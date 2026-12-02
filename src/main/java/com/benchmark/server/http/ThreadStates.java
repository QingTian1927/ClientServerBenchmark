package com.benchmark.server.http;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Công cụ chẩn đoán: các thread (ví dụ http-worker-*) đang ở trạng thái nào.
 *
 * Task M2.6 bước 1: xem docs/lessons/M2-06-thread-states.md.
 */
final class ThreadStates {

    private ThreadStates() {
    }

    /**
     * Đếm các thread còn sống có tên bắt đầu bằng {@code namePrefix}, nhóm theo trạng thái.
     *
     * @return map chỉ chứa trạng thái có ít nhất một thread, sắp theo thứ tự khai báo của
     *         {@link Thread.State}; map rỗng nếu không có thread nào khớp
     * @throws NullPointerException nếu namePrefix null
     */
    static Map<Thread.State, Integer> countByState(String namePrefix) {
        Objects.requireNonNull(namePrefix, "namePrefix");
        EnumMap<Thread.State, Integer> map = new EnumMap<>(Thread.State.class);

        Thread.getAllStackTraces().keySet().forEach(thread -> {
            if (thread.getName().startsWith(namePrefix)) {
                Thread.State state = thread.getState();
                map.merge(state, 1, Integer::sum);
            }
        });

        return map;
    }

    /**
     * Mô tả ngắn để ghi log, ví dụ {@code "RUNNABLE=1, WAITING=2"} (theo thứ tự khai báo của
     * {@link Thread.State}). Map rỗng thì trả {@code "none"}.
     */
    static String describe(Map<Thread.State, Integer> counts) {
        if (counts.isEmpty()) {
            return "none";
        }
        StringBuilder sb = new StringBuilder();
        for (Thread.State state : Thread.State.values()) {
            Integer n = counts.get(state);
            if (n != null) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(state);
                sb.append("=");
                sb.append(n);
            }
        }
        return sb.toString();
    }
}

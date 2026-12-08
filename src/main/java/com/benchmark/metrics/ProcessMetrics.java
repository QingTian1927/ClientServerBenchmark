package com.benchmark.metrics;

import com.sun.management.OperatingSystemMXBean;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.HashMap;
import java.util.Map;

/**
 * Số đồng hồ của một tiến trình Java tại một thời điểm. Các số cpu và gc là số CỘNG DỒN từ lúc JVM khởi động,
 * muốn biết một khoảng thời gian tốn bao nhiêu thì lấy lần đọc sau trừ lần đọc trước.
 */
public final class ProcessMetrics {

    private final long wallNanos;
    private final long cpuNanos;
    private final long heapUsedBytes;
    private final long gcCount;
    private final long gcMillis;
    private final int processors;

    public ProcessMetrics(long wallNanos, long cpuNanos, long heapUsedBytes, long gcCount, long gcMillis,
                          int processors) {
        this.wallNanos = wallNanos;
        this.cpuNanos = cpuNanos;
        this.heapUsedBytes = heapUsedBytes;
        this.gcCount = gcCount;
        this.gcMillis = gcMillis;
        this.processors = processors;
    }

    /** Đọc số của chính tiến trình đang chạy, bằng các MXBean có sẵn trong JDK. */
    public static ProcessMetrics read() {
        long gcCount = 0;
        long gcMillis = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, gc.getCollectionCount()); // -1 nghĩa là không có số liệu
            gcMillis += Math.max(0, gc.getCollectionTime());
        }
        OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        return new ProcessMetrics(
                System.nanoTime(),
                os.getProcessCpuTime(),
                ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(),
                gcCount,
                gcMillis,
                Runtime.getRuntime().availableProcessors());
    }

    /** Mỗi dòng một cặp {@code tên=số}. */
    public String toText() {
        return "wall_nanos=" + wallNanos + "\ncpu_nanos=" + cpuNanos + "\nheap_used_bytes=" + heapUsedBytes
                + "\ngc_count=" + gcCount + "\ngc_millis=" + gcMillis + "\nprocessors=" + processors + "\n";
    }

    /** Ngược lại của {@link #toText}. */
    public static ProcessMetrics parse(String text) {
        Map<String, Long> values = new HashMap<>();
        for (String line : text.split("\n")) {
            String[] pair = line.split("=", 2);
            if (pair.length == 2) {
                values.put(pair[0].trim(), Long.parseLong(pair[1].trim()));
            }
        }
        return new ProcessMetrics(require(values, "wall_nanos"), require(values, "cpu_nanos"),
                require(values, "heap_used_bytes"), require(values, "gc_count"), require(values, "gc_millis"),
                (int) require(values, "processors"));
    }

    private static long require(Map<String, Long> values, String name) {
        Long value = values.get(name);
        if (value == null) {
            throw new IllegalArgumentException("thiếu " + name);
        }
        return value;
    }

    public long wallNanos() {
        return wallNanos;
    }

    public long cpuNanos() {
        return cpuNanos;
    }

    public long heapUsedBytes() {
        return heapUsedBytes;
    }

    public long gcCount() {
        return gcCount;
    }

    public long gcMillis() {
        return gcMillis;
    }

    public int processors() {
        return processors;
    }
}

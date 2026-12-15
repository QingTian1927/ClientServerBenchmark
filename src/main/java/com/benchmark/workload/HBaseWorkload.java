package com.benchmark.workload;

import com.benchmark.hbase.HBaseWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Việc /work làm khi nối với HBase: mỗi request ghi đúng một row, thay cho việc đốt CPU 5 ms.
 *
 * <ul>
 *   <li>{@code durationMs} của request bị bỏ qua (HBase mới là thứ quyết định thời gian xử lý).</li>
 *   <li>Mã request {@code rid}: số tăng dần từ 0, chia cho mọi thread bằng một bộ đếm dùng chung.</li>
 *   <li>Thời điểm lấy từ {@code clock} (mili-giây epoch), tên thread là thread đang gọi {@code run}.</li>
 *   <li>Lỗi HBase ({@link IOException}) được bọc thành {@link java.io.UncheckedIOException} vì
 *       {@link Workload#run} không khai báo lỗi kiểm tra; server sẽ trả 500.</li>
 * </ul>
 */
public final class HBaseWorkload implements IdempotentWorkload, AutoCloseable {

    private final HBaseWriter writer;
    private final byte[] data;
    private final LongSupplier clock;
    private final AtomicLong nextRid = new AtomicLong();

    /**
     * @param payloadBytes số byte của cột data trong mỗi row, không âm
     * @param clock        nguồn thời gian (mili-giây epoch); server thật dùng {@code System::currentTimeMillis}
     */
    public HBaseWorkload(HBaseWriter writer, int payloadBytes, LongSupplier clock) {
        this.writer = Objects.requireNonNull(writer, "writer");
        if (payloadBytes < 0) {
            throw new IllegalArgumentException("payloadBytes < 0: " + payloadBytes);
        }
        this.data = new byte[payloadBytes];
        Arrays.fill(this.data, (byte) 'x');
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void run(int durationMs) {
        long rid = nextRid.getAndIncrement();
        try {
            writer.write(rid, clock.getAsLong(), Thread.currentThread().getName(), data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Như {@link #run(int)} nhưng dùng {@code requestId} do client gửi thay cho bộ đếm của server, nên gọi lại cùng mã
     * thì ghi đè đúng row cũ.
     */
    @Override
    public void run(int durationMs, long requestId) {
        try {
            writer.write(requestId, clock.getAsLong(), Thread.currentThread().getName(), data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Đóng {@link HBaseWriter} (và kết nối dùng chung bên trong). */
    @Override
    public void close() throws IOException {
        writer.close();
    }
}

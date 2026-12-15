package com.benchmark.workload;

/**
 * Workload chạy được với mã request do client gửi lên. Cùng một mã chạy nhiều lần phải để lại cùng một kết quả
 * (ví dụ ghi đè đúng một row), nên client gọi lại khi không chắc lần trước đã thành công mà không gây ghi trùng.
 *
 * <p>{@link Workload} gốc giữ nguyên; chỉ nơi nào biết đọc mã request mới dùng interface này.
 */
public interface IdempotentWorkload extends Workload {

    /**
     * @param durationMs thời lượng việc cần làm, tính bằng mili giây
     * @param requestId  mã do client sinh; mọi lần gọi lại của cùng một request mang cùng mã
     */
    void run(int durationMs, long requestId);
}

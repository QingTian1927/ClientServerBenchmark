package com.benchmark.client;

/** Kết quả của một request, phân loại theo điều client quan sát được. */
public enum Outcome {
    /** Nhận được response trạng thái 2xx. */
    SUCCESS,
    /** Nhận được response nhưng không phải 2xx (ví dụ 400, 503, 500): server trả lời và từ chối hoặc lỗi. */
    HTTP_ERROR,
    /** Hết thời gian chờ (kết nối hoặc chờ response) mà không nhận được response đầy đủ. */
    TIMEOUT,
    /** Không kết nối được hoặc kết nối bị đứt (ví dụ connection refused): không có response nào. */
    CONNECTION_ERROR
}

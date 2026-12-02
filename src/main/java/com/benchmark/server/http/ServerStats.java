package com.benchmark.server.http;

/**
 * Bộ đếm số liệu của server, được nhiều thread ghi và đọc cùng lúc.
 *
 * Task M2.5 bước 1: xem docs/lessons/M2-05-synchronization.md.
 */
final class ServerStats {
    private long inFlight;
    private long peakInFlight;
    private long completed;
    private long rejected;

    /** Ảnh chụp các số liệu tại cùng một thời điểm. Bất biến, an toàn khi chia sẻ giữa các thread. */
    static final class Snapshot {
        final long inFlight;
        final long peakInFlight;
        final long completed;
        final long rejected;

        Snapshot(long inFlight, long peakInFlight, long completed, long rejected) {
            this.inFlight = inFlight;
            this.peakInFlight = peakInFlight;
            this.completed = completed;
            this.rejected = rejected;
        }
    }

    /** Một request bắt đầu chạy: inFlight tăng 1; peakInFlight được nâng lên nếu inFlight vượt nó. */
    synchronized void requestStarted() {
        inFlight++;
        if (inFlight > peakInFlight) {
            peakInFlight = inFlight;
        }
    }

    /**
     * Một request chạy xong (dù thành công hay lỗi): inFlight giảm 1, completed tăng 1.
     *
     * @throws IllegalStateException nếu không có request nào đang chạy
     */
    synchronized void requestFinished() {
        if (inFlight == 0) {
            throw new IllegalStateException("no request in flight");
        }
        inFlight--;
        completed++;
    }

    /** Một request bị từ chối vì quá tải: rejected tăng 1. */
    synchronized void requestRejected() {
        rejected++;
    }

    /** @return các số liệu tại cùng một thời điểm: luôn có 0 <= inFlight <= peakInFlight */
    synchronized Snapshot snapshot() {
        return new Snapshot(inFlight, peakInFlight, completed, rejected);
    }
}

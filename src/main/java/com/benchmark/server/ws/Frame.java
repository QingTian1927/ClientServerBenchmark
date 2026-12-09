package com.benchmark.server.ws;

import java.util.Objects;

/** Một khung tin WebSocket đã đọc xong: loại khung (opcode) và nội dung đã bỏ mặt nạ. */
public final class Frame {

    public static final int TEXT = 0x1;
    public static final int CLOSE = 0x8;

    private final int opcode;
    private final byte[] payload;

    public Frame(int opcode, byte[] payload) {
        this.opcode = opcode;
        this.payload = Objects.requireNonNull(payload, "payload");
    }

    public int opcode() {
        return opcode;
    }

    public byte[] payload() {
        return payload;
    }
}

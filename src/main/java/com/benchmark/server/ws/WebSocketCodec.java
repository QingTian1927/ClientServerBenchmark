package com.benchmark.server.ws;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * Ba mảnh của giao thức WebSocket (RFC 6455) mà server cần. Khung do mentor viết, thân method là của bạn.
 *
 * Chỉ làm bản tối thiểu để học: tin tối đa 65.535 byte, không chia khung. Không dùng cho hệ thống thật.
 *
 * Task WS-01: xem docs/lessons/WS-01-websocket.md.
 */
public final class WebSocketCodec {

    /** Chuỗi cố định do chuẩn quy định, dùng trong lúc bắt tay. */
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    static final int MAX_PAYLOAD = 65_535;

    private WebSocketCodec() {
    }

    /** Bước A: giá trị header Sec-WebSocket-Accept ứng với Sec-WebSocket-Key của client. */
    public static String acceptKey(String clientKey) {
        String message = (clientKey + GUID);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(message.getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Bước B: đóng một chuỗi thành khung text server gửi đi (không có mặt nạ). */
    public static byte[] encodeText(String message) {
        byte[] payload = message.getBytes(StandardCharsets.UTF_8);

        if (payload.length > MAX_PAYLOAD) {
            throw new IllegalArgumentException("payload length exceeds maximum of " + MAX_PAYLOAD);
        }

        ByteArrayOutputStream box = new ByteArrayOutputStream();
        box.write(0x81);

        if (payload.length <= 125) {
            box.write(payload.length);
        } else {
            box.write(126);
            box.write(payload.length >> 8);
            box.write(payload.length % 256);
        }
        box.writeBytes(payload);

        return box.toByteArray();
    }

    /**
     * Bước C: đọc đúng một khung client gửi tới (luôn có mặt nạ).
     *
     * @throws java.io.EOFException nếu kết nối đóng giữa chừng
     * @throws IOException          nếu khung không có mặt nạ hoặc dài quá {@link #MAX_PAYLOAD}
     */
    public static Frame readFrame(InputStream in) throws IOException {
        DataInputStream data = new DataInputStream(in);

        int first = data.readUnsignedByte();
        int second = data.readUnsignedByte();

        int opcode = first & 0x0F;

        if (second < 128) {
            throw new IOException("no mask detected");
        }

        int length = second - 128;

        if (length == 127) {
            throw new IOException("frame too long");
        }

        if (length == 126) {
            int high = data.readUnsignedByte();
            int low = data.readUnsignedByte();
            length = high * 256 + low;
        }

        byte[] mask = new byte[4];
        data.readFully(mask);

        byte[] payload = new byte[length];
        data.readFully(payload);

        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (payload[i] ^ mask[i % mask.length]);
        }

        return new Frame(opcode, payload);
    }
}

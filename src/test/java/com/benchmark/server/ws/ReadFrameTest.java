package com.benchmark.server.ws;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Bước C. */
class ReadFrameTest {

    private static final byte[] MASK = {0x12, 0x34, 0x56, 0x78};

    /** Tạo khung đúng như client gửi: có mặt nạ. */
    private static byte[] clientFrame(int opcode, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x80 | opcode);
        if (payload.length <= 125) {
            out.write(0x80 | payload.length);
        } else {
            out.write(0x80 | 126);
            out.write(payload.length >> 8);
            out.write(payload.length & 0xFF);
        }
        out.writeBytes(MASK);
        for (int i = 0; i < payload.length; i++) {
            out.write(payload[i] ^ MASK[i % 4]);
        }
        return out.toByteArray();
    }

    private static Frame read(byte[] bytes) throws IOException {
        return WebSocketCodec.readFrame(new ByteArrayInputStream(bytes));
    }

    private static String text(Frame frame) {
        return new String(frame.payload(), StandardCharsets.UTF_8);
    }

    @Test
    void unmasksAShortTextFrame() throws IOException {
        Frame frame = read(clientFrame(Frame.TEXT, "cà phê".getBytes(StandardCharsets.UTF_8)));

        assertEquals(Frame.TEXT, frame.opcode());
        assertEquals("cà phê", text(frame));
    }

    @Test
    void readsTheTwoByteLength() throws IOException {
        String message = "a".repeat(40_000); // byte độ dài thứ nhất lớn hơn 127

        assertEquals(message, text(read(clientFrame(Frame.TEXT, message.getBytes(StandardCharsets.UTF_8)))));
    }

    @Test
    void readsOnlyOneFrame() throws IOException {
        ByteArrayOutputStream two = new ByteArrayOutputStream();
        two.writeBytes(clientFrame(Frame.TEXT, "một".getBytes(StandardCharsets.UTF_8)));
        two.writeBytes(clientFrame(Frame.CLOSE, new byte[0]));
        InputStream in = new ByteArrayInputStream(two.toByteArray());

        assertEquals("một", text(WebSocketCodec.readFrame(in)));
        assertEquals(Frame.CLOSE, WebSocketCodec.readFrame(in).opcode());
    }

    @Test
    void closedConnectionIsEndOfFile() {
        assertThrows(EOFException.class, () -> read(new byte[0]));
        byte[] whole = clientFrame(Frame.TEXT, "hello".getBytes(StandardCharsets.UTF_8));
        byte[] cut = java.util.Arrays.copyOf(whole, whole.length - 2);
        assertThrows(EOFException.class, () -> read(cut));
    }

    @Test
    void unmaskedClientFrameIsRefused() {
        // Đủ byte phía sau, để một bộ đọc quên kiểm tra không tình cờ gặp lỗi vì thiếu dữ liệu.
        byte[] unmasked = {(byte) 0x81, 2, 'h', 'i', 0, 0, 0, 0};

        assertThrows(IOException.class, () -> read(unmasked));
    }

    @Test
    void eightByteLengthIsRefused() {
        byte[] huge = new byte[200]; // đủ byte để nếu hiểu nhầm 127 là độ dài thì vẫn "đọc được"
        huge[0] = (byte) 0x81;
        huge[1] = (byte) (0x80 | 127);

        assertThrows(IOException.class, () -> read(huge));
    }
}

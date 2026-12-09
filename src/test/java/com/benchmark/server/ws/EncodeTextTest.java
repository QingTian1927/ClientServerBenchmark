package com.benchmark.server.ws;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Bước B. */
class EncodeTextTest {

    @Test
    void shortMessageHasTwoByteHeader() {
        assertArrayEquals(new byte[]{(byte) 0x81, 2, 'h', 'i'}, WebSocketCodec.encodeText("hi"));
    }

    @Test
    void lengthCountsBytesNotCharacters() {
        byte[] utf8 = "cà phê".getBytes(StandardCharsets.UTF_8);

        byte[] frame = WebSocketCodec.encodeText("cà phê");

        assertEquals(utf8.length, frame[1]);
        assertArrayEquals(utf8, Arrays.copyOfRange(frame, 2, frame.length));
    }

    @Test
    void length125StillFitsInOneByte() {
        byte[] frame = WebSocketCodec.encodeText("a".repeat(125));

        assertEquals(125, frame[1]);
        assertEquals(127, frame.length);
    }

    @Test
    void longerMessageUsesTwoExtraLengthBytes() {
        byte[] frame = WebSocketCodec.encodeText("a".repeat(300));

        assertEquals(126, frame[1]);
        assertEquals(300, ((frame[2] & 0xFF) << 8) | (frame[3] & 0xFF));
        assertEquals(304, frame.length);
    }

    @Test
    void tooLongIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> WebSocketCodec.encodeText("a".repeat(65_536)));
    }
}

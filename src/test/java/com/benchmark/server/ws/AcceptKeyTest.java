package com.benchmark.server.ws;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Bước A. */
class AcceptKeyTest {

    @Test
    void matchesTheExampleInRfc6455() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WebSocketCodec.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="));
    }

    @Test
    void differentKeysGiveDifferentAnswers() {
        assertEquals("HSmrc0sMlYUkAGmm5OPpG2HaGWk=", WebSocketCodec.acceptKey("x3JJHMbDL1EzLkh9GBhXDw=="));
    }
}

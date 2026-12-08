package com.benchmark.client;

import io.grpc.Status;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Bước A. */
class GrpcOutcomeTest {

    @ParameterizedTest
    @CsvSource({
            "OK,                 SUCCESS",
            "RESOURCE_EXHAUSTED, HTTP_ERROR",
            "INVALID_ARGUMENT,   HTTP_ERROR",
            "UNKNOWN,            HTTP_ERROR",
            "INTERNAL,           HTTP_ERROR",
            "DEADLINE_EXCEEDED,  TIMEOUT",
            "UNAVAILABLE,        CONNECTION_ERROR"
    })
    void classifiesStatusCodes(Status.Code code, Outcome expected) {
        assertEquals(expected, GrpcWorkClient.classify(code));
    }
}

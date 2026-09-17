package com.feige.web.ws;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WsInputValidatorTest {

    @Test
    void requireTypeReturnsPresentTextType() {
        assertEquals("ping", WsInputValidator.requireType(Map.of("type", "ping")));
    }

    @Test
    void requireTypeRejectsMissingBlankAndNonTextTypes() {
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requireType(Map.of()));
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requireType(Map.of("type", "  ")));
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requireType(Map.of("type", 42)));
    }

    @Test
    void requireFieldConvertsNonBlankValuesAndRejectsMissingOrBlankValues() {
        assertEquals("42", WsInputValidator.requireField(Map.of("messageId", 42), "messageId"));
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requireField(Map.of(), "messageId"));
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requireField(Map.of("messageId", " \t"), "messageId"));
    }

    @Test
    void requireNonBlankReturnsTextAndRejectsNullOrBlankText() {
        assertEquals("message", WsInputValidator.requireNonBlank("message", "content"));
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requireNonBlank(null, "content"));
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requireNonBlank("\n", "content"));
    }

    @Test
    void requireContentLengthAllowsNullAndBoundaryButRejectsOverlongContent() {
        assertDoesNotThrow(() -> WsInputValidator.requireContentLength(null, 3));
        assertDoesNotThrow(() -> WsInputValidator.requireContentLength("abc", 3));
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requireContentLength("abcd", 3));
    }

    @Test
    void requirePayloadRejectsNullAndEmptyPayloads() {
        assertDoesNotThrow(() -> WsInputValidator.requirePayload(Map.of("type", "ping")));
        assertThrows(NullPointerException.class, () -> WsInputValidator.requirePayload(null));
        assertThrows(WsInputValidator.WsValidationException.class,
                () -> WsInputValidator.requirePayload(Map.of()));
    }
}

package com.feige.common.api.result;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ApiResultTest {

    @Test
    void ok_setsSuccessCodeMessageDataAndTimestamp() {
        long before = System.currentTimeMillis();

        ApiResult<String> result = ApiResult.ok("payload");

        long after = System.currentTimeMillis();
        assertEquals(200, result.getCode());
        assertEquals("success", result.getMessage());
        assertEquals("payload", result.getData());
        assertTrue(result.getTimestamp() >= before && result.getTimestamp() <= after);
        assertTrue(result.isSuccess());
    }

    @Test
    void fail_setsCodeMessageAndIsNotSuccess() {
        ApiResult<Void> result = ApiResult.fail(422, "invalid input");

        assertEquals(422, result.getCode());
        assertEquals("invalid input", result.getMessage());
        assertNull(result.getData());
        assertFalse(result.isSuccess());
        assertTrue(result.getTimestamp() > 0);
    }

    @Test
    void ok_acceptsNullData() {
        ApiResult<Object> result = ApiResult.ok(null);

        assertTrue(result.isSuccess());
        assertNull(result.getData());
    }
}

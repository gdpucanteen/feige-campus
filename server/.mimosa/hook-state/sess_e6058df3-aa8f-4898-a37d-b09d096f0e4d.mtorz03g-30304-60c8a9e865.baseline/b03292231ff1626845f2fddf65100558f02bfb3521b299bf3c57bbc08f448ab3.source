package com.feige.web.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RequestAttributesTest {

    @Test
    void parsesNumberAndStringSchoolIds() {
        assertEquals(1L, RequestAttributes.schoolId(1));
        assertEquals(2L, RequestAttributes.schoolId(2L));
        assertEquals(3L, RequestAttributes.schoolId(" 3 "));
        assertNull(RequestAttributes.schoolId("not-a-number"));
    }

    @Test
    void intConversionRejectsOverflow() {
        assertEquals(1, RequestAttributes.schoolIdInt("1"));
        assertNull(RequestAttributes.schoolIdInt("2147483648"));
        assertEquals(0, RequestAttributes.schoolIdOrZero("invalid"));
    }
}

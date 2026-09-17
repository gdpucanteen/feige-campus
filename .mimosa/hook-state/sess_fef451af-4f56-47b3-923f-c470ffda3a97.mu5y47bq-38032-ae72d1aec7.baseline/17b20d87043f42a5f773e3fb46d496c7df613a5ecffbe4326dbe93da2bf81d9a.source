package com.feige.common.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class RemainingUtilsCoverageTest {

    @AfterEach
    void clearMessageSource() {
        ReflectionTestUtils.setField(MessageUtils.class, "sharedMessageSource", null);
    }

    @Test
    void generateOrderedId_returnsParseableSnowflakeString() {
        String id = IdUtils.generateOrderedId();

        assertNotNull(id);
        assertTrue(Long.parseLong(id) > 0);
    }

    @Test
    void messageUtils_usesExplicitLocaleOverContext() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage("greeting", Locale.US, "hello");
        source.addMessage("greeting", Locale.CHINA, "你好");
        new MessageUtils(source).init();

        assertEquals("hello", MessageUtils.get("greeting", Locale.US));
        assertEquals("missing", MessageUtils.get("missing", Locale.US));
    }
}

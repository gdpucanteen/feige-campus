package com.feige.service;

import com.feige.service.mq.DeadLetterConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DeadLetterConsumer 私有方法 extractDeathReason / truncateMessage 全分支
 */
class DeadLetterConsumerCoverage2Test {

    private final DeadLetterConsumer consumer = new DeadLetterConsumer();

    private String extractDeathReason(Object header) {
        return (String) ReflectionTestUtils.invokeMethod(consumer, "extractDeathReason", header);
    }

    private String truncate(String body) {
        return (String) ReflectionTestUtils.invokeMethod(consumer, "truncateMessage", body);
    }

    @Test
    void extractDeathReason_allBranches() {
        assertEquals("unknown", extractDeathReason(null));
        assertEquals("message_ttl_expired", extractDeathReason("reason: expired"));
        assertEquals("queue_max_length_exceeded", extractDeathReason("maxlen reached"));
        assertEquals("consumer_rejected", extractDeathReason("rejected by consumer"));
        String shortStr = "just a normal death reason";
        assertEquals(shortStr, extractDeathReason(shortStr));
        String longStr = String.join("", Collections.nCopies(300, "x"));
        String result = extractDeathReason(longStr);
        assertTrue(result.endsWith("..."));
        assertEquals(203, result.length());
    }

    @Test
    void truncateMessage_allBranches() {
        assertEquals("null", truncate(null));
        assertEquals("abc", truncate("abc"));
        String longBody = String.join("", Collections.nCopies(600, "y"));
        String result = truncate(longBody);
        assertTrue(result.startsWith("yyyyy"));
        assertTrue(result.endsWith("...(truncated)"));
        assertEquals(500 + "...(truncated)".length(), result.length());
    }

    @Test
    void extractDeathReason_fromActualMapHeader() {
        // x-death header 实际是 Map/List 结构，toString 后走通用分支
        Map<String, Object> death = Map.of("reason", "rejected");
        assertNotNull(extractDeathReason(death));
    }
}

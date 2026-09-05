package com.feige.service;

import com.feige.service.domain.operation.service.NotificationTemplateService;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationTemplateServiceTest {

    @Test
    void rendersKnownTemplatesAndLeavesUnknownAsContent() {
        Map<String, String> params = Map.of("sender", "Alice", "title", "Campus", "content", "Hello");
        assertTrue(NotificationTemplateService.render(NotificationTemplateService.TYPE_LIKE, params).contains("Alice"));
        assertTrue(NotificationTemplateService.render(NotificationTemplateService.TYPE_COMMENT, params).contains("Hello"));
        assertTrue(NotificationTemplateService.render(NotificationTemplateService.TYPE_FOLLOW, params).contains("Alice"));
        assertEquals("Hello", NotificationTemplateService.render(NotificationTemplateService.TYPE_SYSTEM, params));
        assertTrue(NotificationTemplateService.render(NotificationTemplateService.TYPE_COLLECT, params).contains("Campus"));
        assertTrue(NotificationTemplateService.render(NotificationTemplateService.TYPE_REPLY, params).contains("Hello"));
        assertTrue(NotificationTemplateService.render(NotificationTemplateService.TYPE_MENTION, params).contains("Campus"));
        assertEquals("Hello", NotificationTemplateService.render(999, params));
    }

    @Test
    void resolvesIconsAndTypeNamesIncludingUnknown() {
        for (int type = NotificationTemplateService.TYPE_LIKE;
             type <= NotificationTemplateService.TYPE_MENTION; type++) {
            assertTrue(NotificationTemplateService.getIcon(type) != null);
            assertTrue(NotificationTemplateService.getTypeName(type) != null);
        }
        assertTrue(NotificationTemplateService.getIcon(999) != null);
        assertEquals("通知", NotificationTemplateService.getTypeName(999));
    }
}

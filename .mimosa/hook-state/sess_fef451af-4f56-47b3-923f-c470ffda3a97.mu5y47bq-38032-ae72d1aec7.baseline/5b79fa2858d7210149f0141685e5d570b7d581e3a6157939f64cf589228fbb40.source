package com.feige.service;

import com.feige.service.config.BusinessMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BusinessMetricsTest {

    @Test
    void registersAndUpdatesDomainMetrics() throws InterruptedException {
        MeterRegistry registry = new SimpleMeterRegistry();
        BusinessMetrics metrics = new BusinessMetrics(registry);
        metrics.init();

        metrics.incrementContentPublished("article");
        metrics.incrementContentPublished(null);
        metrics.incrementContentDeleted();
        metrics.incrementContentLiked();
        metrics.incrementContentSearch("es");
        metrics.incrementContentSearch(null);
        metrics.incrementContentViewed();
        var sample = metrics.startPublishTimer();
        Thread.sleep(1);
        metrics.stopPublishTimer(sample, "article");
        metrics.stopPublishTimer(null, null);

        metrics.incrementUserLogin("wechat", true);
        metrics.incrementUserLogin(null, false);
        metrics.updateActiveUsersCount(12);
        metrics.updateTotalUsersCount(48);

        metrics.incrementTradePublished();
        metrics.incrementTradeOrderCreated(true);
        metrics.incrementTradeOrderCreated(false);
        metrics.incrementTradeOrderCompleted();
        metrics.incrementTradeAmount(1234);

        metrics.incrementCommentPublished();
        metrics.incrementCommentLiked();
        metrics.incrementErrandOrderCreated();
        metrics.incrementActivitySignup();
        metrics.incrementEventPublished("PaymentCompleted");
        metrics.incrementEventPublished(null);
        metrics.incrementEventFailed("PaymentFailed");
        metrics.incrementEventFailed(null);

        assertEquals(1.0, counter(registry, "feige_content_published_total", "type", "article"));
        assertEquals(1.0, counter(registry, "feige_content_published_total", "type", "unknown"));
        assertEquals(1.0, registry.get("feige_content_deleted_total").counter().count());
        assertEquals(1.0, registry.get("feige_content_liked_total").counter().count());
        assertEquals(1.0, counter(registry, "feige_content_search_total", "source", "es"));
        assertEquals(1.0, counter(registry, "feige_content_search_total", "source", "mysql"));
        assertEquals(1.0, registry.get("feige_content_viewed_total").counter().count());
        assertTrue(registry.get("feige_content_publish_duration").tag("type", "article").timer().count() >= 1);
        assertEquals(1.0, counter(registry, "feige_user_login_total", "method", "wechat", "result", "success"));
        assertEquals(1.0, counter(registry, "feige_user_login_total", "method", "unknown", "result", "failure"));
        assertEquals(12.0, registry.get("feige_user_active_count").gauge().value());
        assertEquals(48.0, registry.get("feige_user_total_count").gauge().value());
        assertEquals(1.0, registry.get("feige_trade_published_total").counter().count());
        assertEquals(1.0, counter(registry, "feige_trade_order_created_total", "result", "success"));
        assertEquals(1.0, counter(registry, "feige_trade_order_created_total", "result", "failure"));
        assertEquals(1.0, registry.get("feige_trade_order_completed_total").counter().count());
        assertEquals(1234.0, registry.get("feige_trade_total_amount_cents").counter().count());
        assertEquals(1.0, registry.get("feige_comment_published_total").counter().count());
        assertEquals(1.0, registry.get("feige_comment_liked_total").counter().count());
        assertEquals(1.0, registry.get("feige_errand_order_created_total").counter().count());
        assertEquals(1.0, registry.get("feige_activity_signup_total").counter().count());
        assertEquals(1.0, counter(registry, "feige_event_published_total", "eventType", "PaymentCompleted"));
        assertEquals(1.0, counter(registry, "feige_event_published_total", "eventType", "unknown"));
        assertEquals(1.0, counter(registry, "feige_event_failed_total", "eventType", "PaymentFailed"));
        assertEquals(1.0, counter(registry, "feige_event_failed_total", "eventType", "unknown"));
        assertNotNull(registry.get("feige_content_publish_duration").timer());
    }

    @Test
    void helperMethodsAreSafeBeforeInitialization() {
        MeterRegistry registry = new SimpleMeterRegistry();
        BusinessMetrics metrics = new BusinessMetrics(registry);

        // BUG-3 修复后语义: 带维度标签的便捷方法不依赖 init()，可自注册；
        // 无标签指标仍走 null 保护分支（未 init 时不注册）。
        // 这里仅验证未初始化时调用所有便捷方法均不抛异常。
        metrics.incrementContentPublished("article");
        metrics.incrementContentDeleted();
        metrics.incrementContentLiked();
        metrics.incrementContentSearch("mysql");
        metrics.incrementContentViewed();
        metrics.incrementUserLogin("phone", true);
        metrics.incrementTradePublished();
        metrics.incrementTradeOrderCreated(true);
        metrics.incrementTradeOrderCompleted();
        metrics.incrementTradeAmount(1);
        metrics.incrementCommentPublished();
        metrics.incrementCommentLiked();
        metrics.incrementErrandOrderCreated();
        metrics.incrementActivitySignup();
        metrics.incrementEventPublished("event");
        metrics.incrementEventFailed("event");
        metrics.stopPublishTimer(null, "article");

        // 无标签指标未 init 时不注册；带维度指标自注册共 6 个序列
        assertEquals(6, registry.getMeters().size());
    }

    private static double counter(MeterRegistry registry, String name, String... tags) {
        return registry.get(name).tags(tags).counter().count();
    }
}

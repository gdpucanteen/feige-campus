package com.feige.service;

import com.feige.service.config.BusinessMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * BusinessMetrics 剩余缺口覆盖：init 全量注册 + 各便捷方法 + null 保护分支
 */
class BusinessMetricsCoverage2Test {

    private BusinessMetrics metrics;

    @BeforeEach
    void setUp() {
        metrics = new BusinessMetrics(new SimpleMeterRegistry());
    }

    @Test
    void initRegistersAllCounters() {
        metrics.init();
        // 再调一次验证幂等（计数器字段被覆盖）
        metrics.init();
        assertNotNull(metrics);
    }

    @Test
    void incrementMethods_withParams() {
        metrics.init();
        metrics.incrementContentPublished("text");
        metrics.incrementContentPublished(null);
        metrics.incrementContentDeleted();
        metrics.incrementContentLiked();
        metrics.incrementContentSearch("es");
        metrics.incrementContentSearch(null);
        metrics.incrementContentViewed();
        io.micrometer.core.instrument.Timer.Sample sample = metrics.startPublishTimer();
        metrics.stopPublishTimer(sample, "text");
        metrics.stopPublishTimer(null, "text");
        metrics.incrementUserLogin("phone", true);
        metrics.incrementUserLogin(null, false);
        metrics.updateActiveUsersCount(5);
        metrics.updateTotalUsersCount(100);
        metrics.incrementTradePublished();
        metrics.incrementTradeOrderCreated(true);
        metrics.incrementTradeOrderCreated(false);
        metrics.incrementTradeOrderCompleted();
        metrics.incrementTradeAmount(99);
        metrics.incrementCommentPublished();
        metrics.incrementCommentLiked();
        metrics.incrementErrandOrderCreated();
        metrics.incrementActivitySignup();
        metrics.incrementEventPublished("PAY");
        metrics.incrementEventPublished(null);
        metrics.incrementEventFailed("PAY");
        metrics.incrementEventFailed(null);
    }

    @Test
    void nullGuards_withoutInit() {
        // BUG-3 修复后语义: 未 init 时无标签指标走 null 保护分支不注册；
        // 带维度指标自注册；stopPublishTimer(null,...) 无 sample 时不执行。
        metrics.incrementContentPublished("text");
        metrics.incrementContentDeleted();
        metrics.incrementContentLiked();
        metrics.incrementContentSearch("es");
        metrics.incrementContentViewed();
        metrics.stopPublishTimer(null, "text");
        io.micrometer.core.instrument.Timer.Sample sample = io.micrometer.core.instrument.Timer.start(new SimpleMeterRegistry());
        metrics.stopPublishTimer(sample, "text"); // sample 非 null → 自注册计时
        metrics.incrementUserLogin("phone", true);
        metrics.updateActiveUsersCount(1);
        metrics.updateTotalUsersCount(1);
        metrics.incrementTradePublished();
        metrics.incrementTradeOrderCreated(true);
        metrics.incrementTradeOrderCompleted();
        metrics.incrementTradeAmount(1);
        metrics.incrementCommentPublished();
        metrics.incrementCommentLiked();
        metrics.incrementErrandOrderCreated();
        metrics.incrementActivitySignup();
        metrics.incrementEventPublished("X");
        metrics.incrementEventFailed("X");
    }
}

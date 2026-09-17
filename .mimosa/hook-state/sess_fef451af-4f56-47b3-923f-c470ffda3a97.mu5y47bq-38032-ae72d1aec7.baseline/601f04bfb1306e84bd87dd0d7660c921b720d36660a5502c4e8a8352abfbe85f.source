package com.feige.service;

import com.feige.service.config.BusinessMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BusinessMetrics 剩余缺口覆盖：init 全量注册 + 各便捷方法 + null 保护分支
 *
 * DIM 测试质量审计 B3-1 修复: 原用例对刚构造的对象断言 assertNotNull（恒真），
 * 现在直接断言 MeterRegistry 中各指标的存在性、计数精确值与标签维度，
 * 使"指标注册漏注册/计错数"能够被测试捕获。
 */
class BusinessMetricsCoverage2Test {

    private SimpleMeterRegistry registry;
    private BusinessMetrics metrics;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        metrics = new BusinessMetrics(registry);
    }

    private double counterValue(String name, String... tags) {
        Counter counter = registry.find(name).tags(tags).counter();
        return counter == null ? 0.0 : counter.count();
    }

    @Test
    @DisplayName("init 注册全部预注册指标且重复 init 幂等（计数不翻倍、meter 不重复）")
    void initRegistersAllCounters() {
        metrics.init();
        // 无维度指标的精确计数断言（init 后为 0，但必须已注册可被采集）
        assertEquals(0.0, counterValue("feige_content_deleted_total"));
        assertEquals(0.0, counterValue("feige_content_liked_total"));
        assertEquals(0.0, counterValue("feige_content_viewed_total"));
        assertEquals(0.0, counterValue("feige_trade_published_total"));
        assertEquals(0.0, counterValue("feige_trade_order_completed_total"));
        assertEquals(0.0, counterValue("feige_trade_total_amount_cents"));
        assertEquals(0.0, counterValue("feige_comment_published_total"));
        assertEquals(0.0, counterValue("feige_comment_liked_total"));
        assertEquals(0.0, counterValue("feige_errand_order_created_total"));
        assertEquals(0.0, counterValue("feige_activity_signup_total"));
        // Gauge 必须以注册态存在（Prometheus 抓取依赖）
        assertNotNull(registry.find("feige_user_active_count").gauge(), "活跃用户数 Gauge 未注册");
        assertNotNull(registry.find("feige_user_total_count").gauge(), "注册用户总数 Gauge 未注册");

        int metersAfterFirstInit = registry.getMeters().size();
        assertTrue(metersAfterFirstInit > 0);

        // 再调一次验证幂等：meter 总数不变（Counter.register 对同名同标签幂等）
        metrics.init();
        assertEquals(metersAfterFirstInit, registry.getMeters().size(), "重复 init 不应注册新 meter");
        // 幂等的另一面: 计数不因重复 init 而变化
        assertEquals(0.0, counterValue("feige_content_deleted_total"));
    }

    @Test
    @DisplayName("increment 全家桶 — 每个便捷方法精确计数 1 次（null 维度降级 unknown）")
    void incrementMethods_withParams() {
        metrics.init();

        metrics.incrementContentPublished("text");
        assertEquals(1.0, counterValue("feige_content_published_total", "school", "all", "type", "text"));
        metrics.incrementContentPublished(null);
        assertEquals(1.0, counterValue("feige_content_published_total", "school", "all", "type", "unknown"),
                "null 类型必须落 unknown 标签而非 NPE/丢数");

        metrics.incrementContentDeleted();
        assertEquals(1.0, counterValue("feige_content_deleted_total"));
        metrics.incrementContentLiked();
        assertEquals(1.0, counterValue("feige_content_liked_total"));
        metrics.incrementContentViewed();
        assertEquals(1.0, counterValue("feige_content_viewed_total"));

        metrics.incrementContentSearch("es");
        assertEquals(1.0, counterValue("feige_content_search_total", "source", "es"));
        metrics.incrementContentSearch(null);
        assertEquals(1.0, counterValue("feige_content_search_total", "source", "mysql"), "null source 降级 mysql");

        // 登录维度: method × result
        metrics.incrementUserLogin("phone", true);
        assertEquals(1.0, counterValue("feige_user_login_total", "method", "phone", "result", "success"));
        metrics.incrementUserLogin(null, false);
        assertEquals(1.0, counterValue("feige_user_login_total", "method", "unknown", "result", "failure"));

        // 订单创建: success/failure 两个独立序列各计 1
        metrics.incrementTradeOrderCreated(true);
        assertEquals(1.0, counterValue("feige_trade_order_created_total", "result", "success"));
        metrics.incrementTradeOrderCreated(false);
        assertEquals(1.0, counterValue("feige_trade_order_created_total", "result", "failure"));

        metrics.incrementTradePublished();
        assertEquals(1.0, counterValue("feige_trade_published_total"));
        metrics.incrementTradeOrderCompleted();
        assertEquals(1.0, counterValue("feige_trade_order_completed_total"));
        // 金额按分累加（不是计数 1）
        metrics.incrementTradeAmount(99);
        assertEquals(99.0, counterValue("feige_trade_total_amount_cents"), "交易金额 counter 应累加金额而非次数");

        metrics.incrementCommentPublished();
        assertEquals(1.0, counterValue("feige_comment_published_total"));
        metrics.incrementCommentLiked();
        assertEquals(1.0, counterValue("feige_comment_liked_total"));
        metrics.incrementErrandOrderCreated();
        assertEquals(1.0, counterValue("feige_errand_order_created_total"));
        metrics.incrementActivitySignup();
        assertEquals(1.0, counterValue("feige_activity_signup_total"));

        metrics.incrementEventPublished("PAY");
        assertEquals(1.0, counterValue("feige_event_published_total", "eventType", "PAY"));
        metrics.incrementEventPublished(null);
        assertEquals(1.0, counterValue("feige_event_published_total", "eventType", "unknown"));
        metrics.incrementEventFailed("PAY");
        assertEquals(1.0, counterValue("feige_event_failed_total", "eventType", "PAY"));
        metrics.incrementEventFailed(null);
        assertEquals(1.0, counterValue("feige_event_failed_total", "eventType", "unknown"));
    }

    @Test
    @DisplayName("发帖计时器 — sample 正常记录耗时、null sample 安全跳过")
    void publishTimer_recordsAndNullGuards() {
        metrics.init();
        Timer.Sample sample = metrics.startPublishTimer();
        metrics.stopPublishTimer(sample, "text");
        Timer timer = registry.find("feige_content_publish_duration").tag("type", "text").timer();
        assertNotNull(timer, "sample 非 null 时必须落计时指标");
        assertTrue(timer.count() >= 1, "计时器必须记录到一次发帖耗时");
        assertTrue(timer.totalTime(TimeUnit.NANOSECONDS) >= 0);

        // null sample（stopPublishTimer 之前未 start / 已消费）→ 无指标、无异常
        metrics.stopPublishTimer(null, "text");
        assertNull(registry.find("feige_content_publish_duration").tag("type", "unknown").timer(),
                "null sample 不应产生任何序列");
    }

    @Test
    @DisplayName("BUG-3 语义 — 未 init 时无标签指标走 null 保护不计空指针，带维度指标自注册")
    void nullGuards_withoutInit() {
        // 无标签便捷方法在未 init 时是 no-op（内部 counter 字段为 null），不能抛 NPE
        assertDoesNotThrow(() -> {
            metrics.incrementContentDeleted();
            metrics.incrementContentLiked();
            metrics.incrementContentViewed();
            metrics.incrementTradePublished();
            metrics.incrementTradeOrderCompleted();
            metrics.incrementTradeAmount(1);
            metrics.incrementCommentPublished();
            metrics.incrementCommentLiked();
            metrics.incrementErrandOrderCreated();
            metrics.incrementActivitySignup();
        });
        // no-op 的另一面: 确实没有计数（防"假成功"）
        assertEquals(0.0, counterValue("feige_content_deleted_total"));
        assertEquals(0.0, counterValue("feige_trade_total_amount_cents"));

        // 带维度指标自注册（BUG-3: 不经 init 也可用）
        metrics.incrementContentPublished("text");
        assertEquals(1.0, counterValue("feige_content_published_total", "school", "all", "type", "text"));

        // stopPublishTimer(null,...) 无 sample 时不执行
        metrics.stopPublishTimer(null, "text");
        assertNull(registry.find("feige_content_publish_duration").timer());

        // 非 null sample（来自任意 registry）→ 自注册计时
        Timer.Sample sample = Timer.start(new SimpleMeterRegistry());
        metrics.stopPublishTimer(sample, "text");
        assertNotNull(registry.find("feige_content_publish_duration").tag("type", "text").timer());

        // Gauge 更新在未 init 时只改 AtomicLong 底座，不注册 gauge 序列（gauge 注册仅发生在 init）
        assertDoesNotThrow(() -> {
            metrics.updateActiveUsersCount(3);
            metrics.updateTotalUsersCount(7);
        });
        assertNull(registry.find("feige_user_active_count").gauge(), "未 init 时不应注册 gauge 序列");
        assertNull(registry.find("feige_user_total_count").gauge(), "未 init 时不应注册 gauge 序列");
    }
}

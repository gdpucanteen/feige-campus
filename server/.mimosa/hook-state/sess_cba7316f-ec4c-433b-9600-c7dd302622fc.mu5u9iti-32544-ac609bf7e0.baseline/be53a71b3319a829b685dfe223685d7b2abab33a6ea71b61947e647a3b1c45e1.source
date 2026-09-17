package com.feige.service.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;
import java.util.concurrent.atomic.AtomicLong;

/**
 * P3: 业务自定义指标注册中心
 *
 * 统一管理所有业务层面的 Micrometer 指标，供 Prometheus 采集。
 * 指标命名规范: feige_<domain>_<action>_<type>
 *   - domain: content / user / trade / social
 *   - action: publish / login / order / comment / like / etc.
 *   - type: total / duration / gauge
 *
 * 标签 (tags) 设计:
 *   - school: 校区标识 (从 schoolId 映射或 "unknown")
 *   - result: success / failure
 *   - type: 业务子类型 (如帖子类型: text/image/video)
 *
 * 所有指标均以 feige_ 前缀开头，便于在 Grafana 中按 prefix 过滤。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
@ConditionalOnClass(MeterRegistry.class)
public class BusinessMetrics {

    private final MeterRegistry meterRegistry;

    // ===== Content 域指标 =====

    // BUG-3 修复: 带维度标签的指标（contentPublished/contentSearch/contentPublishTimer/
    // userLogin/tradeOrderCreated/eventPublished/eventFailed）不再在 init() 中预注册，
    // 统一由便捷方法按 (名称 + 标签keys) 首次调用时注册。
    // PrometheusMeterRegistry 要求同名指标 tag keys 完全一致，此前 init() 以另一组
    // tag keys 预注册会导致运行期注册新序列时抛 IllegalArgumentException（发帖/登录/搜索/下单崩溃回滚）。
    // Counter.builder().register() 本身幂等缓存，无需预注册。

    /** 帖子删除数 (Counter) */
    private Counter contentDeletedCounter;

    /** 帖子点赞数 (Counter) */
    private Counter contentLikedCounter;

    /** 帖子详情查看次数 (Counter) */
    private Counter contentViewedCounter;

    // ===== User 域指标 =====

    /** 活跃用户数 (Gauge) — 通过定时任务更新 */
    private final AtomicLong activeUsersGauge = new AtomicLong(0);

    /** 注册用户累计数 (Gauge) — 通过定时任务更新 */
    private final AtomicLong totalUsersGauge = new AtomicLong(0);

    // ===== Trade (二手交易) 域指标 =====

    /** 二手商品发布数 (Counter) */
    private Counter tradePublishedCounter;

    /** 二手订单完成数 (Counter) */
    private Counter tradeOrderCompletedCounter;

    /** 交易金额总计 (Counter, 单位: 分) */
    private Counter tradeTotalAmountCounter;

    // ===== Social (互动) 域指标 =====

    /** 评论发布数 (Counter) */
    private Counter commentPublishedCounter;

    /** 评论点赞数 (Counter) */
    private Counter commentLikedCounter;

    /** 跑腿订单创建数 (Counter) */
    private Counter errandOrderCreatedCounter;

    /** 社交活动报名数 (Counter) */
    private Counter activitySignupCounter;

    @PostConstruct
    public void init() {
        log.info("初始化业务指标注册中心 BusinessMetrics ...");

        // --- Content 指标 ---
        // BUG-3 修复: feige_content_published_total / feige_content_search_total /
        // feige_content_publish_duration 改由便捷方法按维度注册，此处不再预注册

        contentDeletedCounter = Counter.builder("feige_content_deleted_total")
                .description("帖子删除总数")
                .register(meterRegistry);

        contentLikedCounter = Counter.builder("feige_content_liked_total")
                .description("帖子点赞总数")
                .register(meterRegistry);

        contentViewedCounter = Counter.builder("feige_content_viewed_total")
                .description("帖子详情查看次数")
                .register(meterRegistry);

        // --- User 指标 ---
        // BUG-3 修复: feige_user_login_total 改由 incrementUserLogin(method,result) 注册

        Gauge.builder("feige_user_active_count", activeUsersGauge, AtomicLong::get)
                .description("当前活跃用户数 (近24小时)")
                .register(meterRegistry);

        Gauge.builder("feige_user_total_count", totalUsersGauge, AtomicLong::get)
                .description("注册用户累计数")
                .register(meterRegistry);

        // --- Trade 指标 ---
        // BUG-3 修复: feige_trade_order_created_total 改由 incrementTradeOrderCreated(result) 注册

        tradePublishedCounter = Counter.builder("feige_trade_published_total")
                .description("二手商品发布总数")
                .register(meterRegistry);

        tradeOrderCompletedCounter = Counter.builder("feige_trade_order_completed_total")
                .description("二手订单完成总数")
                .register(meterRegistry);

        tradeTotalAmountCounter = Counter.builder("feige_trade_total_amount_cents")
                .description("交易金额总计 (单位: 分)")
                .register(meterRegistry);

        // --- Social 指标 ---
        commentPublishedCounter = Counter.builder("feige_comment_published_total")
                .description("评论发布总数")
                .register(meterRegistry);

        commentLikedCounter = Counter.builder("feige_comment_liked_total")
                .description("评论点赞总数")
                .register(meterRegistry);

        errandOrderCreatedCounter = Counter.builder("feige_errand_order_created_total")
                .description("跑腿订单创建总数")
                .register(meterRegistry);

        activitySignupCounter = Counter.builder("feige_activity_signup_total")
                .description("社交活动报名总数")
                .register(meterRegistry);

        // --- 事件总线指标 ---
        // BUG-3 修复: feige_event_published_total / feige_event_failed_total
        // 改由便捷方法按 eventType 维度注册，此处不再预注册
        // （DomainEventMetricsListener 原以无 tags 版本注册后事件维度方法必然冲突）

        log.info("业务指标注册完成: 12 个基础指标已注册，7 个带维度指标按需注册");
    }

    // ===== Content 域便捷方法 =====

    public void incrementContentPublished(String contentType) {
        Counter.builder("feige_content_published_total")
                .description("帖子发布总数")
                .tags("school", "all", "type", contentType != null ? contentType : "unknown")
                .register(meterRegistry)
                .increment();
    }

    public void incrementContentDeleted() {
        if (contentDeletedCounter != null) {
            contentDeletedCounter.increment();
        }
    }

    public void incrementContentLiked() {
        if (contentLikedCounter != null) {
            contentLikedCounter.increment();
        }
    }

    public void incrementContentSearch(String source) {
        Counter.builder("feige_content_search_total")
                .description("帖子搜索次数")
                .tag("source", source != null ? source : "mysql")
                .register(meterRegistry)
                .increment();
    }

    public void incrementContentViewed() {
        if (contentViewedCounter != null) {
            contentViewedCounter.increment();
        }
    }

    public Timer.Sample startPublishTimer() {
        return Timer.start(meterRegistry);
    }

    public void stopPublishTimer(Timer.Sample sample, String contentType) {
        if (sample != null) {
            sample.stop(Timer.builder("feige_content_publish_duration")
                    .description("发帖耗时")
                    .tag("type", contentType != null ? contentType : "unknown")
                    .publishPercentiles(0.5, 0.95, 0.99)
                    .register(meterRegistry));
        }
    }

    // ===== User 域便捷方法 =====

    public void incrementUserLogin(String method, boolean success) {
        Counter.builder("feige_user_login_total")
                .description("用户登录次数")
                .tags("method", method != null ? method : "unknown", "result", success ? "success" : "failure")
                .register(meterRegistry)
                .increment();
    }

    public void updateActiveUsersCount(long count) {
        activeUsersGauge.set(count);
    }

    public void updateTotalUsersCount(long count) {
        totalUsersGauge.set(count);
    }

    // ===== Trade 域便捷方法 =====

    public void incrementTradePublished() {
        if (tradePublishedCounter != null) {
            tradePublishedCounter.increment();
        }
    }

    public void incrementTradeOrderCreated(boolean success) {
        Counter.builder("feige_trade_order_created_total")
                .description("二手订单创建总数")
                .tag("result", success ? "success" : "failure")
                .register(meterRegistry)
                .increment();
    }

    public void incrementTradeOrderCompleted() {
        if (tradeOrderCompletedCounter != null) {
            tradeOrderCompletedCounter.increment();
        }
    }

    public void incrementTradeAmount(long amountCents) {
        if (tradeTotalAmountCounter != null) {
            tradeTotalAmountCounter.increment(amountCents);
        }
    }

    // ===== Social 域便捷方法 =====

    public void incrementCommentPublished() {
        if (commentPublishedCounter != null) {
            commentPublishedCounter.increment();
        }
    }

    public void incrementCommentLiked() {
        if (commentLikedCounter != null) {
            commentLikedCounter.increment();
        }
    }

    public void incrementErrandOrderCreated() {
        if (errandOrderCreatedCounter != null) {
            errandOrderCreatedCounter.increment();
        }
    }

    public void incrementActivitySignup() {
        if (activitySignupCounter != null) {
            activitySignupCounter.increment();
        }
    }

    // ===== 事件总线便捷方法 =====

    public void incrementEventPublished(String eventType) {
        Counter.builder("feige_event_published_total")
                .description("领域事件发布次数")
                .tag("eventType", eventType != null ? eventType : "unknown")
                .register(meterRegistry)
                .increment();
    }

    public void incrementEventFailed(String eventType) {
        Counter.builder("feige_event_failed_total")
                .description("领域事件处理失败次数")
                .tag("eventType", eventType != null ? eventType : "unknown")
                .register(meterRegistry)
                .increment();
    }

    // ===== Payment 域便捷方法（可观测性审计 C2-1: 支付域最小指标集） =====

    /**
     * 支付回调处理计数 — feige_payment_callback_total{result=success|failure}。
     * success 在支付成功回调履约完成后计数；failure 在金额校验拒绝等回调失败分支计数。
     * 供 business-alerts.yml 的支付回调停滞/失败率告警使用。
     */
    public void incrementPaymentCallback(boolean success) {
        Counter.builder("feige_payment_callback_total")
                .description("支付回调处理计数")
                .tag("result", success ? "success" : "failure")
                .register(meterRegistry)
                .increment();
    }

    // ===== 限流域便捷方法（可观测性审计 C2-5） =====

    /**
     * 限流触发计数 — feige_ratelimit_rejected_total{name}。
     * 在 RateLimitAspect 拒绝请求处计数，供"限流高频触发"告警与撞库/爆破排查使用。
     */
    public void incrementRateLimitRejected(String name) {
        Counter.builder("feige_ratelimit_rejected_total")
                .description("分布式限流触发次数")
                .tag("name", name != null && !name.isBlank() ? name : "unknown")
                .register(meterRegistry)
                .increment();
    }
}

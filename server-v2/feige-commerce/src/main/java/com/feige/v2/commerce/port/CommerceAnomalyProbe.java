package com.feige.v2.commerce.port;

import java.util.Map;
import java.util.Objects;

/**
 * 交易/跑腿异常路径探针（P2-13）：OBSERVABILITY.md §3.8 那组 Gauge 的数据源。
 *
 * <p>立此端口的理由（P2-13 原文）：跑腿的**所有失败路径都没有任何监控能看见**——
 * 专属告警 0 条、{@code OBSERVABILITY.md} 零跑腿指标、发布观察窗口也无跑腿项。
 * 具体到本轮前的状态：P1-4 的超时任务永久失败重扫、P1-5 的退款失败终结、
 * 收货码被暴力尝试锁定，三件事在生产里全部只落日志，而日志不是告警面。
 *
 * <p>四个读数的口径纪律：
 * <ul>
 *   <li><b>整表聚合、不带租户谓词</b>：与 {@code EventBacklogProbe} / {@code ContentReviewSlaProbe}
 *       同口径——积压监控是平台全局视角，第 3 节的命名规则禁止 {@code tenantId} 进 label，
 *       租户维度走 SQL 对账；</li>
 *   <li><b>忠实读列，不做词表校验</b>：{@link TimeoutFailureLedger.State} 与
 *       {@link TimeoutFailureLedger.AggregateType} 是**写入侧**的口径，读数侧若对未知值抛异常或静默丢弃，
 *       一条脏数据就能让整条积压指标消失——那恰好是"看不见"这一族缺陷本身。所以这里照原样带出，
 *       未知组合也会出现在指标上；</li>
 *   <li>计数只喂 Gauge 与告警阈值，<b>不参与任何业务判定</b>。</li>
 * </ul>
 */
public interface CommerceAnomalyProbe {

    /**
     * 超时失败账的积压分布：{@code (超时类, 聚合类型, 状态) → 条数}。
     *
     * <p>"退款失败 / 结算失败"落在这里：两条路径都在 {@code SETTLEMENT_SUBMIT} 这一类下
     * （放款与退款共用同一失败窗口，见 {@link ErrandOrderRepository#findAwaitingSettlementBefore}），
     * 所以 {@code timeout_kind=SETTLEMENT_SUBMIT} 且 {@code aggregate_type=errand_order} 的
     * {@code RETRY} 条数就是"退款/结算正在反复失败"的可见面；{@code DEAD_LETTER} 条数是
     * "已经失败到上限、只剩低频重放"的那一部分，也是 P1-4 明确要求上报的死信读数。
     */
    Map<BacklogKey, Long> timeoutFailureBacklog();

    /**
     * 失败账里最早一条 {@code first_failed_at} 距今的秒数；空表返回 0。
     *
     * <p>为什么用 {@code first_failed_at} 而不是最近一次失败：它回答"这个单据已经坏了多久"。
     * 只看最近失败时刻的话，一张每轮都在失败的表和一个刚刚开始失败的单据读数一样新。
     */
    long oldestTimeoutFailureSeconds();

    /** 未裁决的异议订单条数（{@code DISPUTED} + {@code POST_COMPLETION_DISPUTE}）。 */
    long disputedErrandOrderCount();

    /** 收货码处于锁定窗口内（{@code locked_until} 已设且仍晚于当前时刻）的订单条数。 */
    long receiptLockedOrderCount();

    /** 积压读数的一格身份。{@code timeoutKind}/{@code aggregateType}/{@code state} 都是落库列值。 */
    record BacklogKey(String timeoutKind, String aggregateType, String state) {

        public BacklogKey {
            Objects.requireNonNull(timeoutKind, "timeoutKind");
            Objects.requireNonNull(aggregateType, "aggregateType");
            Objects.requireNonNull(state, "state");
        }

        /** Gauge 的分组键：与 Prometheus 三个 label 一一对应，改这里就要同步 §3.8 的 labels 列。 */
        public String label() {
            return timeoutKind + "|" + aggregateType + "|" + state;
        }
    }
}

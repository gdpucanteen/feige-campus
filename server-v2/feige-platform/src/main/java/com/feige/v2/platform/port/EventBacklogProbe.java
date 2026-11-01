package com.feige.v2.platform.port;

import java.util.Map;

/**
 * 事件总线积压探针（OBSERVABILITY.md §3 的 Gauge 契约的数据源）：
 * {@code durable_job} / {@code inbox_event} / {@code dead_letter_event} 三表 +
 * {@code outbox_event} 的未投递计数，按指标维度分组。
 *
 * <p>只读端口，实现按整表聚合 SQL 一次取回（每 15s 级别轮询一次的量级，不做逐行）。
 * 计数在监控语义下允许是近似值——它只喂 Gauge 与告警阈值，不参与任何业务判定。
 */
public interface EventBacklogProbe {

    /**
     * outbox 中<strong>未投递</strong>的条数，按事件类型分组（Gauge 再映射到 queue_name/priority 标签）。
     * 口径是"非终态"，即 {@code OutboxState.terminal()} 为 false 的那些状态——不是某几个状态名的清单：
     * FAILED 行也会被 worker 重新抢占，漏掉它等于把最可能卡住的一类事件排除在积压之外。
     */
    Map<String, Long> outboxPendingByEventType();

    /** outbox 最老未投递事件的年龄（秒）；空表返回 0。RPO 判据，"未投递"同上按非终态取。 */
    long outboxOldestPendingSeconds();

    /** inbox 中未收敛（state != PROCESSED）的条数。 */
    long inboxUnprocessed();

    /** state=OPEN 的死信数，按事件类型分组。必须人工归零的指标。 */
    Map<String, Long> deadLetterOpenByEventType();

    /**
     * durable_job 按 {@code job_type:state} 分组的条数，只数未收敛状态。
     * {@code SUCCEEDED} 是已经了结的历史（V5 保留 400 天、只增不减），把它算进来这条指标就
     * 从"现在有多少待办"变成"累计开过多少任务"；而 FAILED/BLOCKED 不会自愈，必须留在读数里。
     */
    Map<String, Long> durableJobsByTypeAndState();

    /**
     * durable_job 停滞总值（台账 O-02）：需要人工介入才会消失的行数——FAILED/BLOCKED（不会自愈）
     * 加上"持锁 worker 已死、租约已到期"的 RUNNING（分组读数里它长得和健康 RUNNING 一样）。
     * 口径单一真源是 {@link DurableJobRepository#countStalled}，实现只做委托、不复制谓词。
     * 这是跨类型合计值，不带 job_type 维度；按类型定位仍走 {@link #durableJobsByTypeAndState()}。
     */
    long durableJobsStalled();

    /** {@code compensation_case} 未关闭（OPEN/IN_REVIEW）条数，按 kind 分组；人工处置队列的长度。 */
    Map<String, Long> compensationCasesOpenByKind();

    /** {@code payment_callback_inbox} 未决（process_state=RECEIVED）条数，按 channel 分组。 */
    Map<String, Long> paymentCallbacksUnresolvedByChannel();
}

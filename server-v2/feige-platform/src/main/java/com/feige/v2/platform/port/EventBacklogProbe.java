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

    /** outbox 中 PENDING/PUBLISHING 的条数，按事件类型分组（Gauge 再映射到 queue_name/priority 标签）。 */
    Map<String, Long> outboxPendingByEventType();

    /** outbox 最老未投递事件的年龄（秒）；空表返回 0。RPO 判据。 */
    long outboxOldestPendingSeconds();

    /** inbox 中未收敛（state != PROCESSED）的条数。 */
    long inboxUnprocessed();

    /** state=OPEN 的死信数，按事件类型分组。必须人工归零的指标。 */
    Map<String, Long> deadLetterOpenByEventType();

    /** durable_job 按 {@code job_type:state} 分组的条数（READY/RUNNING/RETRY/BLOCKED/FAILED）。 */
    Map<String, Long> durableJobsByTypeAndState();
}

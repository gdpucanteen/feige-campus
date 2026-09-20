package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.StatsCounterGateway;

/**
 * {@code stats.counterIncremented}（feige.v2.stats.queue）→ {@code stats_counter} 读模型增量投影。
 *
 * <p>消费平台侧 {@link StatsCounterGateway#increment}——它是 append-only 事实的增量投影
 * （实现内部原子 SQL，无读改写窗口），与"计数由事实表异步对账派生，禁止读改写"的表规则一致：
 * 消费事件与对账任务（{@code recompute}）是同一读模型的两个收敛来源，重复消费由
 * Inbox（eventId）判重吸收，漏消费由对账任务兜底。
 *
 * <p>负载契约（stats 队列首个消费者的消费侧定义，生产者接入时以此为准）：
 * <ul>
 *   <li>信封必须携带 {@code tenantId}（计数按租户隔离，主键含 tenant_id）；</li>
 *   <li>{@code subjectType}（如 {@code content}/{@code account}/{@code secondhand_order}）、
 *       {@code subjectId}（PublicId）、{@code metric}（如 {@code views}/{@code likes}/{@code orders}）
 *       必填；</li>
 *   <li>{@code delta} 必填（可为负——撤销点赞等反向事实）；delta 为 0 按坏消息死信：
 *       零增量没有事实含义，出现即是生产者漂移。</li>
 * </ul>
 *
 * <p>幂等：Inbox（eventId）判重；{@code increment} 本身按 delta 叠加、不幂等，
 * 因此重投必须走 Inbox 命中（而非重放处理器）——这是"至少一次投递 + 恰好一次生效"
 * 在本处理器的唯一成立方式，重放历史事件时依赖对账任务修正。
 */
public final class StatsCounterEventHandler {

    private final StatsCounterGateway counters;

    public StatsCounterEventHandler(StatsCounterGateway counters) {
        this.counters = Objects.requireNonNull(counters, "counters");
    }

    public String onCounterIncremented(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        long tenantId = EventPayloads.requireTenant(envelope);
        String subjectType = EventPayloads.requireText(payload, "subjectType");
        PublicId subjectId = EventPayloads.requirePublicId(payload, "subjectId");
        String metric = EventPayloads.requireText(payload, "metric");
        long delta = EventPayloads.requireLong(payload, "delta");
        if (delta == 0) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("stats.counterIncremented 携带零增量，无事实含义: " + envelope.eventId());
        }
        counters.increment(tenantId, subjectType, subjectId, metric, delta);
        return "stats-increment:" + subjectType + ":" + subjectId.value() + ":" + metric + ":" + delta;
    }
}

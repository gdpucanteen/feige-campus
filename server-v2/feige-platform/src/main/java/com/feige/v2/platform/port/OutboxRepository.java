package com.feige.v2.platform.port;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.platform.event.OutboxEvent;

/**
 * Outbox 仓储端口。实现必须保证：
 * {@link #claimDue} 与后续 {@link #update} 在同一事务语义内使用版本号 CAS，
 * 否则多副本 worker 会重复投递。
 */
public interface OutboxRepository {

    void append(OutboxEvent event);

    /** 抢占式取批：按 priority + next_retry_at 排序，写租约后返回。 */
    List<OutboxEvent> claimDue(String workerId, Instant now, int limit, Duration lease);

    /** @return false 表示版本冲突（被其他 worker 抢走），调用方必须放弃本条 */
    boolean update(OutboxEvent event, long expectedVersion);

    Optional<OutboxEvent> findByEventId(String eventId);

    List<OutboxEvent> findForReplay(String aggregateType, String aggregateId, Instant from, Instant to, int limit);

    /** 每日对账指标：业务事实数与事件数、各状态积压量必须可比对。 */
    long countByState(com.feige.v2.platform.event.OutboxState state, Instant now);

    /**
     * 保留期回收：删除 {@code published_at < olderThan} 的已投递行（fullaudit-20261006 D-FA-034）。
     * 只动 PUBLISHED 终态——DEAD/FAILED 是死信重放与审计的事实行，一律不碰；
     * 分批由调用方循环，单批不超过 {@code limit}。
     *
     * @return 本批实际删除行数（小于 limit 即已清完，调用方停止循环）
     */
    int purgePublished(java.time.Instant olderThan, int limit);
}

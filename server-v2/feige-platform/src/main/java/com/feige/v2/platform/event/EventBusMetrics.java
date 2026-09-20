package com.feige.v2.platform.event;

/**
 * 事件总线指标出口（OBSERVABILITY.md §3 的 {@code feige_v2_*} 契约的写入钩子）。
 *
 * <p>platform 不依赖 Micrometer（依赖方向：platform 只暴露"发生了什么"，怎么进
 * Prometheus 由 bootstrap 的组装层决定——缺省 {@link #noop()} 让既有装配与测试零改动）。
 *
 * <p>钩子点与指标的对应：
 * <ul>
 *   <li>{@link #onDeadLetter} → {@code feige_v2_dead_letter_total{source_table,event_type}}
 *       （OutboxPublisher 与 InboxConsumerTemplate 落死信事实处各一次）；</li>
 *   <li>{@link #onOutboxBatch} → {@code feige_v2_outbox_batch_healthy}（healthy()=false 即
 *       批内有死信，告警规则挂在它上面）；</li>
 *   <li>{@link #onInboxDuplicate} → {@code feige_v2_inbox_duplicate_total}（幂等生效证据）；</li>
 *   <li>{@link #onInboxPayloadConflict} → {@code feige_v2_inbox_payload_conflict_total}
 *       （同 eventId 不同 payload_hash——重放被篡改，P0）。</li>
 * </ul>
 */
public interface EventBusMetrics {

    void onDeadLetter(String sourceTable, String eventType);

    /** @param dead 本批进入死信的条数（>0 即 OutboxPublisher.Outcome.healthy()==false） */
    void onOutboxBatch(int claimed, int dead);

    void onInboxDuplicate(String consumerGroup);

    void onInboxPayloadConflict(String consumerGroup);

    static EventBusMetrics noop() {
        return new EventBusMetrics() {
            @Override public void onDeadLetter(String sourceTable, String eventType) { }
            @Override public void onOutboxBatch(int claimed, int dead) { }
            @Override public void onInboxDuplicate(String consumerGroup) { }
            @Override public void onInboxPayloadConflict(String consumerGroup) { }
        };
    }
}

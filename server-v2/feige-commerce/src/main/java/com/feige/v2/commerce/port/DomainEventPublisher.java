package com.feige.v2.commerce.port;

import com.feige.v2.contracts.event.DomainEventEnvelope;

/**
 * 领域事件发布端口（Outbox 写入方）。
 *
 * <p>实现必须在聚合 CAS 更新的同一事务里落 outbox 记录，由 durable worker 投递；
 * 禁止用 {@code afterCommit} 或内存事件替代，否则"订单已完成但放款事件丢了"的窗口依旧存在。
 */
public interface DomainEventPublisher {

    void publish(DomainEventEnvelope<?> event);
}

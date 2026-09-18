package com.feige.v2.platform.port;

import com.feige.v2.contracts.event.DomainEventEnvelope;

/**
 * 事件投递端口：应用服务发布领域事件的唯一入口。
 *
 * <p>实现必须把事件写入 outbox（与调用方的业务事实同事务），由 OutboxPublisher 异步投递；
 * 应用服务不得直接操作 outbox 表，也不得用"进程内监听器"替代持久投递。
 *
 * <p>语义为 at-least-once：同一 {@code eventId} 可能被投递多次，消费侧由 Inbox 去重。
 */
public interface DomainEventPublisher {

    /** @return 事件的稳定 ID；重复发布同一 eventId 必须幂等而不是报错 */
    String publish(DomainEventEnvelope<?> envelope);
}

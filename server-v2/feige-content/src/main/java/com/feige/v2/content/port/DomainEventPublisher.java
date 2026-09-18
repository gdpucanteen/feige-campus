package com.feige.v2.content.port;

import com.feige.v2.contracts.event.DomainEventEnvelope;

/**
 * 领域事件发布端口。实现方必须与业务写入同事务写 Outbox，再由投递器异步发送
 * （主执行文档 §5.4：禁止用 afterCommit 承担唯一履约动作）。
 */
public interface DomainEventPublisher {

    void publish(DomainEventEnvelope<?> envelope);

    default void publishAll(Iterable<? extends DomainEventEnvelope<?>> envelopes) {
        envelopes.forEach(this::publish);
    }
}

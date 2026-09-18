package com.feige.v2.social.port;

import com.feige.v2.contracts.event.DomainEventEnvelope;

/**
 * 社交上下文的事件发布端口。
 *
 * <p>实现方必须与业务写入同事务写 Outbox；已登记的事件类型见 {@code EventKind}
 * （通知 {@code notification.issued}、私信路由 {@code chat.messageRouted}）。
 * 未登记的事件类型不得私自定义——需要新事件时必须先扩充事件目录。
 */
public interface DomainEventPublisher {

    void publish(DomainEventEnvelope<?> envelope);

    default void publishAll(Iterable<? extends DomainEventEnvelope<?>> envelopes) {
        envelopes.forEach(this::publish);
    }
}

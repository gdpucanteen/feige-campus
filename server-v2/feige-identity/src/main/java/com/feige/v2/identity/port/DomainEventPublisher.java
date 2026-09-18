package com.feige.v2.identity.port;

import com.feige.v2.contracts.event.DomainEventEnvelope;

/**
 * 领域事件发布端口。
 *
 * <p>实现方必须与业务写处于同一事务（Outbox 表），禁止"提交后回调里发 MQ"：
 * 进程在提交与发布之间崩溃就会永久丢掉这次状态变更，缓存与索引会长期不一致。
 */
public interface DomainEventPublisher {

    void publish(DomainEventEnvelope<?> event);
}

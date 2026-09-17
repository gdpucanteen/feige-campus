package com.feige.common.event;

/**
 * 领域事件处理器接口 — 每个限界上下文通过实现此接口来订阅跨域事件
 *
 * @param <E> 事件类型
 */
public interface DomainEventHandler<E extends DomainEvent> {

    /**
     * 处理领域事件
     *
     * @param event 领域事件
     */
    void handle(E event);
}

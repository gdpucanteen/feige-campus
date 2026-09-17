package com.feige.common.event;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 领域事件基类 — 所有跨限界上下文的事件都继承此类
 * <p>
 * 设计原则:
 * 1. 事件是不可变的（所有字段在构造时设置）
 * 2. 事件包含发生时间和唯一ID，便于追踪
 * 3. 事件实现 Serializable，支持 MQ 传输
 * </p>
 */
public abstract class DomainEvent implements Serializable {

    private final String eventId;
    private final LocalDateTime occurredOn;
    private final String eventType;

    protected DomainEvent() {
        this.eventId = UUID.randomUUID().toString();
        this.occurredOn = LocalDateTime.now();
        this.eventType = this.getClass().getSimpleName();
    }

    public String getEventId() {
        return eventId;
    }

    public LocalDateTime getOccurredOn() {
        return occurredOn;
    }

    public String getEventType() {
        return eventType;
    }

    @Override
    public String toString() {
        return "DomainEvent{" +
                "eventId='" + eventId + '\'' +
                ", occurredOn=" + occurredOn +
                ", eventType='" + eventType + '\'' +
                '}';
    }
}

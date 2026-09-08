package com.feige.common.event;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 领域事件发布器 — 封装 Spring ApplicationEventPublisher
 * <p>
 * 使用方式（在任意 Service 中注入）:
 * <pre>
 * {@code
 * @RequiredArgsConstructor
 * public class PaymentServiceImpl {
 *     private final DomainEventPublisher eventPublisher;
 *
 *     public void handlePaySuccess(String orderNum) {
 *         // ... 业务逻辑 ...
 *         eventPublisher.publish(new PaymentCompletedEvent(orderNum, userId, amount));
 *     }
 * }
 * }
 * </pre>
 *
 * 消费方式（在另一个限界上下文中）:
 * <pre>
 * {@code
 * @Component
 * public class ErrandOrderEventHandler implements DomainEventHandler<PaymentCompletedEvent> {
 *     @Override
 *     public void handle(PaymentCompletedEvent event) {
 *         // 处理支付完成事件，更新跑腿订单状态
 *     }
 * }
 * }
 * </pre>
 * </p>
 */
@Slf4j
@Component
public class DomainEventPublisher {

    private final ApplicationEventPublisher applicationEventPublisher;

    public DomainEventPublisher(ApplicationEventPublisher applicationEventPublisher) {
        this.applicationEventPublisher = applicationEventPublisher;
    }

    /**
     * 发布领域事件（同步，在当前事务中执行）
     *
     * @param event 领域事件
     */
    public void publish(DomainEvent event) {
        log.debug("发布领域事件: type={}, eventId={}", event.getEventType(), event.getEventId());
        applicationEventPublisher.publishEvent(event);
    }

    /**
     * 发布领域事件（指定源对象）
     *
     * @param source 事件源
     * @param event  领域事件
     */
    public void publish(Object source, DomainEvent event) {
        log.debug("发布领域事件: type={}, eventId={}, source={}",
                event.getEventType(), event.getEventId(), source.getClass().getSimpleName());
        applicationEventPublisher.publishEvent(event);
    }
}

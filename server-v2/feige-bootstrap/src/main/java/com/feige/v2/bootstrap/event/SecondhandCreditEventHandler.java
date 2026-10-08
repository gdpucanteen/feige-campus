package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandCreditApplicationService;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.id.PublicId;

/**
 * secondhand.completed（feige.v2.trade.queue）→ 二手信用分计分。
 *
 * <p>与通知处理器共享同一事件：负载自带 (orderId, buyerId, sellerId)，无需回查订单库。
 * 计分幂等由 {@code secondhand_credit_event.dedupe_key}（订单号派生）承担——Inbox 重放
 * 在事件表唯一键处被吸收，不重复计分。
 *
 * <p>注册方式：登记表一个 (queue, eventType) 只允许一个处理器，因此在
 * {@code V2EventBusinessHandlerConfiguration} 里与通知处理器串联（先通知后计分），
 * 任一侧抛错都按消费失败重试——两侧各自幂等，重试安全。
 */
public final class SecondhandCreditEventHandler {

    private final SecondhandCreditApplicationService credit;

    public SecondhandCreditEventHandler(SecondhandCreditApplicationService credit) {
        this.credit = Objects.requireNonNull(credit, "credit");
    }

    /** 订单完成 → 买卖双方各 +2（规则版本 1）。 */
    public void onSecondhandCompleted(DomainEventEnvelope<?> envelope) {
        var payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId buyerId = EventPayloads.requirePublicId(payload, "buyerId");
        PublicId sellerId = EventPayloads.requirePublicId(payload, "sellerId");
        credit.onTradeCompleted(EventPayloads.requireTenant(envelope), orderId, buyerId, sellerId,
                envelope.occurredAt());
    }
}

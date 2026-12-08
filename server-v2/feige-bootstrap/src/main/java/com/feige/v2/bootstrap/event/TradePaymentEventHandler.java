package com.feige.v2.bootstrap.event;

import java.util.Objects;

import tools.jackson.databind.JsonNode;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.PaymentBizType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;

/**
 * payment.succeeded（feige.v2.money.queue）→ 交易域支付消费：二手/跑腿订单推进到已付款。
 * refund.succeeded（同队列）→ 退款联动权益回收：会员费退款成功作废会员权益（台账 AC-08）。
 *
 * <p>在此之前 {@code PAYMENT_SUCCEEDED} 只有生产者（money 侧渠道回调落账后发 Outbox），
 * 没有任何消费者——渠道扣款成功后订单永远停在 AWAITING_PAYMENT，无法发货。
 *
 * <p>事实来源纪律（与 {@code TradeApplicationService#consumePaymentSucceeded} 的双层复核一致）：
 * <ul>
 *   <li>事件负载只携带<b>支付订单号</b>（{@code MoneyEventPayloads.PaymentSucceeded.paymentOrderId}），
 *       业务订单号不在负载里——路由必须回查 {@code payment_order.biz_type/biz_id}（V23 起），
 *       不得从负载猜；</li>
 *   <li>回查不到已到账事实：money 侧是同事务 Outbox，消费时行必然可见，查不到即登记表与
 *       生产者漂移——按坏负载进死信，不吞不无限重试；</li>
 *   <li>{@code bizType} 非 SECONDHAND/ERRAND/VIP/ACTIVITY（充值/AI 等资金域自有业务，以及历史 null）→
 *       与消费面无关，如实跳过，不制造死信；</li>
 *   <li>交易域内部再做一轮事实复核（金额/订单/租户），本类只做路由，不复制任何校验规则。</li>
 * </ul>
 *
 * <p>幂等：Inbox（eventId）+ 交易域 {@code secondhand.payment-consumed:<messageId>} 幂等占有，
 * 重放安全。依赖走 {@link SecondhandPaymentConsumer}/{@link ErrandPaymentConsumer} 两个窄端口，
 * 装配处用方法引用接线，编排可在纯单测里驱动。
 */
public final class TradePaymentEventHandler {

    private final PaymentQueryPort payments;
    private final SecondhandPaymentConsumer secondhand;
    private final ErrandPaymentConsumer errands;
    private final MembershipPaymentConsumer membership;
    private final MembershipRefundConsumer membershipRefunds;
    private final ActivityTicketPaymentConsumer activities;
    private final RefundApplicationService refunds;
    private final UnitOfWork unitOfWork;

    /** 二手侧消费入口的结构子集（签名与 {@code TradeApplicationService#consumePaymentSucceeded} 一致）。 */
    public interface SecondhandPaymentConsumer {

        SecondhandOrder consumePaymentSucceeded(TradeApplicationService.PaymentSucceededNotice notice);

        /** 生产事件处理器使用；测试 lambda 默认复用旧入口。 */
        default SecondhandOrder consumePaymentSucceededInTx(TradeApplicationService.PaymentSucceededNotice notice) {
            return consumePaymentSucceeded(notice);
        }
    }

    /** 跑腿侧消费入口的结构子集（签名与 {@code ErrandApplicationService#consumePaymentSucceeded} 一致）。 */
    public interface ErrandPaymentConsumer {

        ErrandOrder consumePaymentSucceeded(ErrandApplicationService.PaymentSucceededNotice notice);
    }

    /**
     * 会员侧消费入口（V41）：{@code bizType=VIP} 的支付回执激活二手会员权益。
     * 结构子集签名与 {@code SecondhandMembershipApplicationService#consumePaymentSucceeded} 一致。
     */
    public interface MembershipPaymentConsumer {

        Object consumePaymentSucceeded(
                com.feige.v2.commerce.application.SecondhandMembershipApplicationService.PaymentSucceededNotice notice);
    }

    /**
     * 会员侧退款回执消费入口（台账 AC-08）：{@code bizType=VIP} 的退款成功回执作废会员权益。
     * 结构子集签名与 {@code SecondhandMembershipApplicationService#consumeRefundSucceeded} 一致。
     */
    public interface MembershipRefundConsumer {

        com.feige.v2.commerce.application.SecondhandMembershipApplicationService.RefundConsumption
        consumeRefundSucceeded(
                com.feige.v2.commerce.application.SecondhandMembershipApplicationService.RefundSucceededNotice notice);
    }

    /**
     * 活动票款消费入口（V132）：{@code bizType=ACTIVITY} 的支付回执确认锁座报名。
     * 结构子集签名与 {@code ActivitySignupApplicationService#consumePaymentSucceeded} 一致。
     */
    public interface ActivityTicketPaymentConsumer {

        ActivitySignupApplicationService.PaymentConsumption consumePaymentSucceeded(
                ActivitySignupApplicationService.PaymentSucceededNotice notice);
    }

    public TradePaymentEventHandler(PaymentQueryPort payments, SecondhandPaymentConsumer secondhand,
                                    ErrandPaymentConsumer errands, MembershipPaymentConsumer membership,
                                    MembershipRefundConsumer membershipRefunds,
                                    ActivityTicketPaymentConsumer activities, RefundApplicationService refunds,
                                    UnitOfWork unitOfWork) {
        this.payments = Objects.requireNonNull(payments, "payments");
        this.secondhand = Objects.requireNonNull(secondhand, "secondhand");
        this.errands = Objects.requireNonNull(errands, "errands");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.membershipRefunds = Objects.requireNonNull(membershipRefunds, "membershipRefunds");
        this.activities = Objects.requireNonNull(activities, "activities");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 注册到 feige.v2.money.queue 的 payment.succeeded 处理器。 */
    public String onPaymentSucceeded(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId paymentOrderId = EventPayloads.requirePublicId(payload, "paymentOrderId");
        PaymentQueryPort.PaymentFacts facts = payments.findPayment(paymentOrderId)
                .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(
                        "支付成功事件没有对应的已到账支付事实: " + paymentOrderId + "@" + envelope.eventId()));
        PaymentBizType bizType = facts.bizType();
        if (bizType == PaymentBizType.SECONDHAND) {
            unitOfWork.inTransaction(() -> {
                SecondhandOrder order = secondhand.consumePaymentSucceededInTx(
                        new TradeApplicationService.PaymentSucceededNotice(
                                facts.tenantId(), facts.orderId(), facts.paymentId(), facts.paidAmount(),
                                envelope.eventId(), envelope.traceId()));
                if (order != null && order.terminal() && !order.paymentState().fundsArrived()) {
                    // 业务已取消/关闭但渠道已 capture：审计、退款单、reserve、durable job 与 Outbox
                    // 同事务落地。固定支付单幂等键，事件重投只生成一条可追踪退款。
                    refunds.initiateRefundInTx(new RefundApplicationService.InitiateRefundCommand(
                            facts.tenantId(), facts.paymentId(), facts.paymentId(), facts.holdingAccountId(),
                            facts.paidAmount(), "二手业务订单已终态，孤儿到账自动原路退款",
                            new IdempotencyKey("secondhand-orphan-refund-" + facts.paymentId().value()),
                            envelope.traceId()));
                }
                return order;
            });
            return "payment.succeeded:consumed:SECONDHAND:" + facts.orderId();
        }
        if (bizType == PaymentBizType.ERRAND) {
            errands.consumePaymentSucceeded(new ErrandApplicationService.PaymentSucceededNotice(
                    facts.tenantId(), facts.orderId(), facts.paymentId(), facts.paidAmount(),
                    envelope.eventId(), envelope.traceId()));
            return "payment.succeeded:consumed:ERRAND:" + facts.orderId();
        }
        if (bizType == PaymentBizType.VIP) {
            // 二手会员购买回执：bizId 是权益 ID，激活恰好一次（重复回调被权益 CAS 吸收）
            membership.consumePaymentSucceeded(
                    new com.feige.v2.commerce.application.SecondhandMembershipApplicationService.PaymentSucceededNotice(
                            facts.tenantId(), facts.orderId(), facts.paidAmount().minor(), facts.succeededAt()));
            return "payment.succeeded:consumed:VIP:" + facts.orderId();
        }
        if (bizType == PaymentBizType.ACTIVITY) {
            // 活动票款：锁座在报名时就已成立，这里确认交易；若锁座已取消/失效，
            // 在同一事务里登记原路退款（固定幂等键，事件重投只退一次）。
            unitOfWork.inTransaction(() -> {
                ActivitySignupApplicationService.PaymentConsumption consumption = activities.consumePaymentSucceeded(
                        new ActivitySignupApplicationService.PaymentSucceededNotice(facts.tenantId(),
                                facts.orderId(), facts.paymentId(), facts.paidAmount(), facts.succeededAt(),
                                envelope.traceId()));
                if (consumption.refundRequired()) {
                    refunds.initiateRefundInTx(new RefundApplicationService.InitiateRefundCommand(
                            facts.tenantId(), facts.paymentId(), consumption.payerAccountId(), null,
                            consumption.paidAmount(),
                            "活动报名锁座已失效，自动原路退款：" + consumption.reason(),
                            new IdempotencyKey("activity-auto-refund-" + facts.paymentId().value()),
                            envelope.traceId()));
                }
                return consumption;
            });
            return "payment.succeeded:consumed:ACTIVITY:" + facts.orderId();
        }
        return "payment.succeeded:skipped:" + (bizType == null ? "BIZ_TYPE_UNKNOWN" : bizType.name());
    }

    /**
     * refund.succeeded（feige.v2.money.queue）→ 退款联动权益回收（台账 AC-08）。
     *
     * <p>路由纪律与 {@link #onPaymentSucceeded} 一致：负载只带 {@code refundId/paymentOrderId}，
     * bizType 必须回查 {@code payment_order.biz_type}，不猜负载。回执是"钱已经退成功"的事实，
     * 业务侧的权益回收按至少一次投递 + 各自幂等设计：
     * <ul>
     *   <li>{@code VIP}：同事务作废会员权益（ACTIVE → CANCELLED 恰好一次；在此之前 CANCELLED
     *       注释自称"退款联动"却无生产写者）；</li>
     *   <li>{@code ACTIVITY}：票在取消受理时已同事务作废（CANCELLED，见
     *       {@code ActivitySignupApplicationService#cancel}），退款成功无事可做，如实跳过；</li>
     *   <li>{@code SECONDHAND/ERRAND}：担保户退款由交易状态机推进（secondhand.refundFinal），跳过；</li>
     *   <li>其余（钱包充值等无权益业务）：跳过；查不到支付事实按坏负载进死信。</li>
     * </ul>
     */
    public String onRefundSucceeded(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId paymentOrderId = EventPayloads.requirePublicId(payload, "paymentOrderId");
        PublicId refundId = EventPayloads.requirePublicId(payload, "refundId");
        PaymentQueryPort.PaymentFacts facts = payments.findPayment(paymentOrderId)
                .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(
                        "退款成功事件没有对应的支付事实: " + paymentOrderId + "@" + envelope.eventId()));
        PaymentBizType bizType = facts.bizType();
        if (bizType == PaymentBizType.VIP) {
            unitOfWork.inTransaction(() -> membershipRefunds.consumeRefundSucceeded(
                    new com.feige.v2.commerce.application.SecondhandMembershipApplicationService
                            .RefundSucceededNotice(facts.tenantId(), paymentOrderId, refundId)));
            return "refund.succeeded:consumed:VIP:" + facts.orderId();
        }
        return "refund.succeeded:skipped:" + (bizType == null ? "BIZ_TYPE_UNKNOWN" : bizType.name());
    }
}

package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.PaymentQueryPort.SettlementPurpose;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.money.PaymentBizType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * payment.succeeded → 交易域路由回归：负载只有支付订单号，路由必须回查支付事实的
 * {@code bizType/bizId}；非交易类支付如实跳过；查不到事实按坏负载死信。
 * 在此之前该事件只有生产者没有消费者——渠道扣款成功后订单永远停在待支付。
 * refund.succeeded → 退款联动回归（台账 AC-08）：VIP 退款回执路由到会员权益作废，
 * 无权益可回收的业务如实跳过。
 */
class TradePaymentEventHandlerTest {

    private static final long TENANT = 42L;
    private static final String EVENT_ID = "01991306-7c39-7000-8000-0000000000e1";
    private static final Instant PAID_AT = Instant.parse("2026-06-01T02:00:00Z");

    private FakePaymentQuery payments;
    private List<TradeApplicationService.PaymentSucceededNotice> secondhandNotices;
    private List<ErrandApplicationService.PaymentSucceededNotice> errandNotices;
    private List<com.feige.v2.platform.operation.ActivitySignupApplicationService.PaymentSucceededNotice>
            activityNotices;
    private List<com.feige.v2.commerce.application.SecondhandMembershipApplicationService.RefundSucceededNotice>
            membershipRefundNotices;
    private com.feige.v2.money.application.RefundApplicationService refunds;
    private SecondhandOrder nextSecondhandOrder;
    private TradePaymentEventHandler handler;

    @BeforeEach
    void setUp() {
        payments = new FakePaymentQuery();
        secondhandNotices = new ArrayList<>();
        errandNotices = new ArrayList<>();
        activityNotices = new ArrayList<>();
        membershipRefundNotices = new ArrayList<>();
        refunds = org.mockito.Mockito.mock(com.feige.v2.money.application.RefundApplicationService.class);
        handler = new TradePaymentEventHandler(payments,
                notice -> {
                    secondhandNotices.add(notice);
                    return nextSecondhandOrder;
                },
                notice -> {
                    errandNotices.add(notice);
                    return null;
                },
                notice -> null,
                notice -> {
                    membershipRefundNotices.add(notice);
                    return null;
                },
                notice -> {
                    activityNotices.add(notice);
                    return nextActivityConsumption;
                },
                refunds,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());
    }

    private com.feige.v2.platform.operation.ActivitySignupApplicationService.PaymentConsumption
            nextActivityConsumption;

    @Test
    @DisplayName("SECONDHAND：回查支付事实路由到二手消费，订单号/金额/租户/幂等键逐字段来自事实")
    void routesSecondhandPaymentWithFactsFromDatabase() {
        PublicId paymentOrderId = PublicId.random();
        PublicId tradeOrderId = PublicId.random();
        Money amount = Money.ofCnyMinor(19_900L);
        payments.record(paymentOrderId, tradeOrderId, TENANT, amount, PaymentBizType.SECONDHAND);

        String outcome = handler.onPaymentSucceeded(
                envelope(Map.of("paymentOrderId", paymentOrderId.value())));

        assertThat(outcome).startsWith("payment.succeeded:consumed:SECONDHAND");
        assertThat(secondhandNotices).hasSize(1);
        TradeApplicationService.PaymentSucceededNotice notice = secondhandNotices.get(0);
        assertThat(notice.tenantId()).isEqualTo(TENANT);
        assertThat(notice.orderId()).isEqualTo(tradeOrderId);
        assertThat(notice.paymentId()).isEqualTo(paymentOrderId);
        assertThat(notice.paidAmount()).isEqualTo(amount);
        assertThat(notice.messageId()).isEqualTo(EVENT_ID);
        assertThat(errandNotices).isEmpty();
    }

    @Test
    @DisplayName("SECONDHAND 孤儿到账：消费终态订单后同事务登记可追踪原路退款，不只留审计")
    void refundsOrphanedSecondhandPaymentAfterTerminalOrder() {
        PublicId paymentOrderId = PublicId.random();
        PublicId tradeOrderId = PublicId.random();
        Money amount = Money.ofCnyMinor(19_900L);
        payments.record(paymentOrderId, tradeOrderId, TENANT, amount, PaymentBizType.SECONDHAND);
        nextSecondhandOrder = org.mockito.Mockito.mock(SecondhandOrder.class);
        org.mockito.Mockito.when(nextSecondhandOrder.terminal()).thenReturn(true);
        org.mockito.Mockito.when(nextSecondhandOrder.paymentState())
                .thenReturn(com.feige.v2.commerce.domain.support.PaymentState.UNPAID);

        handler.onPaymentSucceeded(envelope(Map.of("paymentOrderId", paymentOrderId.value())));

        org.mockito.ArgumentCaptor<com.feige.v2.money.application.RefundApplicationService.InitiateRefundCommand>
                captor = org.mockito.ArgumentCaptor.forClass(
                        com.feige.v2.money.application.RefundApplicationService.InitiateRefundCommand.class);
        org.mockito.Mockito.verify(refunds).initiateRefundInTx(captor.capture());
        assertThat(captor.getValue().paymentOrderId()).isEqualTo(paymentOrderId);
        assertThat(captor.getValue().amount()).isEqualTo(amount);
        assertThat(captor.getValue().fundingAccountId()).isEqualTo(payments.findPayment(paymentOrderId)
                .orElseThrow().holdingAccountId());
        assertThat(captor.getValue().idempotencyKey().value())
                .isEqualTo("secondhand-orphan-refund-" + paymentOrderId.value());
    }

    @Test
    @DisplayName("ERRAND：同一条链路路由到跑腿消费")
    void routesErrandPayment() {
        PublicId paymentOrderId = PublicId.random();
        payments.record(paymentOrderId, PublicId.random(), TENANT, Money.ofCnyMinor(500L), PaymentBizType.ERRAND);

        handler.onPaymentSucceeded(envelope(Map.of("paymentOrderId", paymentOrderId.value())));

        assertThat(errandNotices).hasSize(1);
        assertThat(secondhandNotices).isEmpty();
    }

    @Test
    @DisplayName("非交易类（充值等）与历史空 bizType：如实跳过，不进交易域、不制造死信")
    void skipsNonTradeBusinessTypes() {
        PublicId topUp = PublicId.random();
        payments.record(topUp, PublicId.random(), TENANT, Money.ofCnyMinor(10_000L), PaymentBizType.WALLET_TOP_UP);
        PublicId legacy = PublicId.random();
        payments.record(legacy, PublicId.random(), TENANT, Money.ofCnyMinor(10_000L), null);

        assertThat(handler.onPaymentSucceeded(envelope(Map.of("paymentOrderId", topUp.value()))))
                .contains("skipped:WALLET_TOP_UP");
        assertThat(handler.onPaymentSucceeded(envelope(Map.of("paymentOrderId", legacy.value()))))
                .contains("skipped:BIZ_TYPE_UNKNOWN");
        assertThat(secondhandNotices).isEmpty();
        assertThat(errandNotices).isEmpty();
    }

    @Test
    @DisplayName("查不到已到账支付事实：VALIDATION_FAILED 进死信（登记表与生产者漂移，不吞不重试）")
    void deadLettersWhenPaidFactMissing() {
        PublicId unknownPayment = PublicId.random();

        Throwable thrown = catchThrowable(() ->
                handler.onPaymentSucceeded(envelope(Map.of("paymentOrderId", unknownPayment.value()))));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("负载缺 paymentOrderId：坏负载显式死信，不静默跳过")
    void deadLettersOnMalformedPayload() {
        Throwable thrown = catchThrowable(() -> handler.onPaymentSucceeded(envelope(Map.of())));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("ACTIVITY：回执确认锁座，不发起退款")
    void routesActivityPaymentConfirmation() {
        PublicId paymentOrderId = PublicId.random();
        PublicId signupId = PublicId.random();
        Money amount = Money.ofCnyMinor(2_000L);
        payments.record(paymentOrderId, signupId, TENANT, amount, PaymentBizType.ACTIVITY);
        PublicId payer = PublicId.random();
        nextActivityConsumption = new com.feige.v2.platform.operation.ActivitySignupApplicationService
                .PaymentConsumption(com.feige.v2.platform.operation.ActivitySignup.waitlisted(signupId, TENANT,
                        PublicId.random(), payer, PAID_AT), false, payer, amount, "CONFIRMED");

        String outcome = handler.onPaymentSucceeded(envelope(Map.of("paymentOrderId", paymentOrderId.value())));

        assertThat(outcome).startsWith("payment.succeeded:consumed:ACTIVITY");
        assertThat(activityNotices).hasSize(1);
        assertThat(activityNotices.get(0).signupId()).isEqualTo(signupId);
        assertThat(activityNotices.get(0).paymentId()).isEqualTo(paymentOrderId);
        assertThat(activityNotices.get(0).amount()).isEqualTo(amount);
        org.mockito.Mockito.verifyNoInteractions(refunds);
    }

    @Test
    @DisplayName("ACTIVITY：锁座已失效时在同一事务里登记原路退款（固定幂等键）")
    void refundsActivityPaymentWhenSeatGone() {
        PublicId paymentOrderId = PublicId.random();
        PublicId signupId = PublicId.random();
        Money amount = Money.ofCnyMinor(2_000L);
        payments.record(paymentOrderId, signupId, TENANT, amount, PaymentBizType.ACTIVITY);
        PublicId payer = PublicId.random();
        nextActivityConsumption = new com.feige.v2.platform.operation.ActivitySignupApplicationService
                .PaymentConsumption(com.feige.v2.platform.operation.ActivitySignup.waitlisted(signupId, TENANT,
                        PublicId.random(), payer, PAID_AT), true, payer, amount, "报名已取消");

        handler.onPaymentSucceeded(envelope(Map.of("paymentOrderId", paymentOrderId.value())));

        org.mockito.ArgumentCaptor<com.feige.v2.money.application.RefundApplicationService
                .InitiateRefundCommand> captor =
                org.mockito.ArgumentCaptor.forClass(com.feige.v2.money.application.RefundApplicationService
                        .InitiateRefundCommand.class);
        org.mockito.Mockito.verify(refunds).initiateRefundInTx(captor.capture());
        assertThat(captor.getValue().paymentOrderId()).isEqualTo(paymentOrderId);
        assertThat(captor.getValue().requestedBy()).isEqualTo(payer);
        assertThat(captor.getValue().amount()).isEqualTo(amount);
        assertThat(captor.getValue().idempotencyKey().value())
                .isEqualTo("activity-auto-refund-" + paymentOrderId.value());
    }

    // ------------------------------------------------------------------ 退款联动（台账 AC-08）

    @Test
    @DisplayName("refund.succeeded × VIP：回查支付事实路由到会员权益作废，租户/支付单/退款单逐字段来自事实")
    void routesVipRefundToMembershipRevocation() {
        PublicId paymentOrderId = PublicId.random();
        PublicId entitlementId = PublicId.random();
        payments.record(paymentOrderId, entitlementId, TENANT, Money.ofCnyMinor(800L), PaymentBizType.VIP);
        PublicId refundId = PublicId.random();

        String outcome = handler.onRefundSucceeded(
                refundEnvelope(Map.of("refundId", refundId.value(), "paymentOrderId", paymentOrderId.value())));

        assertThat(outcome).startsWith("refund.succeeded:consumed:VIP");
        assertThat(membershipRefundNotices).hasSize(1);
        com.feige.v2.commerce.application.SecondhandMembershipApplicationService.RefundSucceededNotice notice =
                membershipRefundNotices.get(0);
        assertThat(notice.tenantId()).isEqualTo(TENANT);
        assertThat(notice.paymentOrderId()).isEqualTo(paymentOrderId);
        assertThat(notice.refundId()).isEqualTo(refundId);
        assertThat(secondhandNotices).isEmpty();
        assertThat(activityNotices).isEmpty();
    }

    @Test
    @DisplayName("refund.succeeded × 非会员业务（活动票在取消受理时已同事务作废/充值无权益）：如实跳过")
    void skipsRefundsForBusinessTypesWithoutRevocableEntitlements() {
        PublicId activityPayment = PublicId.random();
        payments.record(activityPayment, PublicId.random(), TENANT, Money.ofCnyMinor(2000L), PaymentBizType.ACTIVITY);
        PublicId topUpPayment = PublicId.random();
        payments.record(topUpPayment, PublicId.random(), TENANT, Money.ofCnyMinor(10_000L),
                PaymentBizType.WALLET_TOP_UP);
        PublicId legacyPayment = PublicId.random();
        payments.record(legacyPayment, PublicId.random(), TENANT, Money.ofCnyMinor(10_000L), null);

        assertThat(handler.onRefundSucceeded(refundEnvelope(Map.of(
                "refundId", PublicId.random().value(), "paymentOrderId", activityPayment.value()))))
                .contains("refund.succeeded:skipped:ACTIVITY");
        assertThat(handler.onRefundSucceeded(refundEnvelope(Map.of(
                "refundId", PublicId.random().value(), "paymentOrderId", topUpPayment.value()))))
                .contains("refund.succeeded:skipped:WALLET_TOP_UP");
        assertThat(handler.onRefundSucceeded(refundEnvelope(Map.of(
                "refundId", PublicId.random().value(), "paymentOrderId", legacyPayment.value()))))
                .contains("refund.succeeded:skipped:BIZ_TYPE_UNKNOWN");
        assertThat(membershipRefundNotices).isEmpty();
    }

    @Test
    @DisplayName("refund.succeeded 查不到支付事实：VALIDATION_FAILED 进死信（登记表与生产者漂移）")
    void deadLettersRefundWhenPaymentFactMissing() {
        Throwable thrown = catchThrowable(() -> handler.onRefundSucceeded(refundEnvelope(Map.of(
                "refundId", PublicId.random().value(), "paymentOrderId", PublicId.random().value()))));

        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(membershipRefundNotices).isEmpty();
    }

    @Test
    @DisplayName("refund.succeeded 负载缺 refundId/paymentOrderId：坏负载显式死信")
    void deadLettersOnMalformedRefundPayload() {
        Throwable missingRefundId = catchThrowable(() -> handler.onRefundSucceeded(refundEnvelope(Map.of(
                "paymentOrderId", PublicId.random().value()))));
        Throwable missingPaymentId = catchThrowable(() -> handler.onRefundSucceeded(refundEnvelope(Map.of(
                "refundId", PublicId.random().value()))));

        assertThat(((V2Exception) missingRefundId).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(((V2Exception) missingPaymentId).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    // ------------------------------------------------------------------ 夹具

    private static DomainEventEnvelope<?> envelope(Map<String, Object> payload) {
        return DomainEventEnvelope.of(EventKind.PAYMENT_SUCCEEDED, EVENT_ID,
                PublicId.random().value(), TENANT, PAID_AT, "trace-payment", EventPayloadsTestSupport.json(payload));
    }

    private static DomainEventEnvelope<?> refundEnvelope(Map<String, Object> payload) {
        return DomainEventEnvelope.of(EventKind.REFUND_SUCCEEDED, EVENT_ID,
                PublicId.random().value(), TENANT, PAID_AT, "trace-refund", EventPayloadsTestSupport.json(payload));
    }

    static final class FakePaymentQuery implements PaymentQueryPort {

        private final Map<PublicId, PaymentFacts> facts = new java.util.concurrent.ConcurrentHashMap<>();

        void record(PublicId paymentId, PublicId orderId, long tenantId, Money amount, PaymentBizType bizType) {
            facts.put(paymentId, new PaymentFacts(paymentId, orderId, tenantId, amount,
                    PublicId.random(), PublicId.random(), PAID_AT, "wx-txn-" + paymentId.value(), bizType));
        }

        @Override
        public Optional<PaymentFacts> findPayment(PublicId paymentId) {
            return Optional.ofNullable(facts.get(paymentId));
        }

        @Override
        public boolean hasLiveSecondhandPayment(long tenantId, PublicId orderId) {
            throw new UnsupportedOperationException("支付事件路由不查询支付意图");
        }

        @Override
        public PublicId settlementAccountOf(long tenantId, PublicId userId) {
            throw new UnsupportedOperationException("支付路由不解析结算账户");
        }

        @Override
        public PublicId ensureSettlementAccount(long tenantId, PublicId userId, SettlementPurpose purpose,
                                                String currency) {
            throw new UnsupportedOperationException("支付路由不开结算账户");
        }
    }

    /** 仅本测试用：把负载 Map 转 JSON 树（与 EventConsumerTestSupport 的信封工厂同形）。 */
    private static final class EventPayloadsTestSupport {

        private static final tools.jackson.databind.json.JsonMapper MAPPER =
                new tools.jackson.databind.json.JsonMapper();

        private static tools.jackson.databind.JsonNode json(Map<String, Object> payload) {
            return MAPPER.valueToTree(payload);
        }
    }
}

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
 */
class TradePaymentEventHandlerTest {

    private static final long TENANT = 42L;
    private static final String EVENT_ID = "01991306-7c39-7000-8000-0000000000e1";
    private static final Instant PAID_AT = Instant.parse("2026-06-01T02:00:00Z");

    private FakePaymentQuery payments;
    private List<TradeApplicationService.PaymentSucceededNotice> secondhandNotices;
    private List<ErrandApplicationService.PaymentSucceededNotice> errandNotices;
    private TradePaymentEventHandler handler;

    @BeforeEach
    void setUp() {
        payments = new FakePaymentQuery();
        secondhandNotices = new ArrayList<>();
        errandNotices = new ArrayList<>();
        handler = new TradePaymentEventHandler(payments,
                notice -> {
                    secondhandNotices.add(notice);
                    return null;
                },
                notice -> {
                    errandNotices.add(notice);
                    return null;
                },
                notice -> null);
    }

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

    // ------------------------------------------------------------------ 夹具

    private static DomainEventEnvelope<?> envelope(Map<String, Object> payload) {
        return DomainEventEnvelope.of(EventKind.PAYMENT_SUCCEEDED, EVENT_ID,
                PublicId.random().value(), TENANT, PAID_AT, "trace-payment", EventPayloadsTestSupport.json(payload));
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

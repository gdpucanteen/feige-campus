package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.commerce.application.SecondhandCreditApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.FileArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.RuleArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 仲裁定责落信用分回归（审查 P1-S8，2026-11-06）。
 *
 * <p>修复前 {@code onArbitrationLoss} 全仓无调用点——"仲裁败诉 −10"是纯摆设，信用分只涨不跌。
 * 修复后：裁决与扣分同一事务；REFUND_FULL/REFUND_PARTIAL = 卖家担责，其余裁决 = 买家担责；
 * 事件按 (tenant, dedupeKey) 唯一，同单重复裁决不双计。
 */
class SecondhandArbitrationCreditTest {

    private static final long TENANT = 42L;
    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(10_000L);

    private final TimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
    private final CommerceFakes.Payments payments = new CommerceFakes.Payments();
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Events events = new CommerceFakes.Events();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CreditStore creditStore = new CreditStore();

    private final PublicId buyerId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
    private final PublicId adminId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();
    private final PublicId listingId = PublicId.random();

    private final CommercePolicy policy = new CommercePolicy(
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), Duration.ofHours(2),
            Duration.ofDays(10), Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4),
            200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10),
            PublicId.random());

    private final ActiveTenant buyer = new ActiveTenant(buyerId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    private final ActiveTenant seller = new ActiveTenant(sellerId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    private final ActiveTenant admin = new ActiveTenant(adminId, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, Set.of());

    private final TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements,
            payments, notifications, idempotency, events, audit, identifiers, time, policy,
            UnitOfWork.passthrough());

    @Test
    @DisplayName("复现旧缺陷：REFUND_FULL 裁决必须给卖家落 −10 信用事件，买家不动")
    void refundRulingChargesSeller() {
        service.setCreditService(new SecondhandCreditApplicationService(creditStore, time));
        SecondhandOrder shipped = ship(placed());
        PublicId caseId = service.fileArbitration(
                new FileArbitration(TENANT, shipped.orderId(), sellerId, "货不对板", "t"), buyer)
                .arbitrations().getLast().caseId();

        service.ruleArbitration(new RuleArbitration(TENANT, shipped.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_FULL, PRICE, "ARBITRATION-2026-0001", "支持全额退款", "t"), admin);

        assertThat(creditStore.recorded()).as("卖家必须有一条 ARBITRATION_LOSS 事件")
                .anySatisfy(event -> {
                    assertThat(event.userId()).isEqualTo(sellerId);
                    assertThat(event.delta()).isEqualTo(-10);
                    assertThat(event.reasonCode()).isEqualTo("ARBITRATION_LOSS");
                });
        assertThat(creditStore.recorded()).as("买家不得被误扣")
                .noneSatisfy(event -> assertThat(event.userId()).isEqualTo(buyerId));
        assertThat(creditStore.scoreOf(sellerId)).isEqualTo(90);
        assertThat(creditStore.scoreOf(buyerId)).isEqualTo(100);
    }

    @Test
    @DisplayName("RELEASE_ESCROW / DISMISS_CLAIM 裁决给买家落 −10；CONTINUE_PERFORMANCE 同口径")
    void sellerFriendlyRulingsChargeBuyer() {
        service.setCreditService(new SecondhandCreditApplicationService(creditStore, time));
        SecondhandOrder shipped = ship(placed());
        PublicId caseId = service.fileArbitration(
                new FileArbitration(TENANT, shipped.orderId(), sellerId, "无理由申诉", "t"), buyer)
                .arbitrations().getLast().caseId();

        service.ruleArbitration(new RuleArbitration(TENANT, shipped.orderId(), caseId,
                ArbitrationCase.Ruling.DISMISS_CLAIM, null, "ARBITRATION-2026-0002", "证据不足驳回", "t"), admin);

        assertThat(creditStore.recorded()).as("买家必须有一条 ARBITRATION_LOSS 事件")
                .anySatisfy(event -> {
                    assertThat(event.userId()).isEqualTo(buyerId);
                    assertThat(event.delta()).isEqualTo(-10);
                });
        assertThat(creditStore.scoreOf(buyerId)).isEqualTo(90);
    }

    @Test
    @DisplayName("MEDIATED 调解结案：和解不是败诉，双方都不扣信用分（2026-11-14）")
    void mediatedRulingChargesNobody() {
        service.setCreditService(new SecondhandCreditApplicationService(creditStore, time));
        SecondhandOrder shipped = ship(placed());
        PublicId caseId = service.fileArbitration(
                new FileArbitration(TENANT, shipped.orderId(), sellerId, "货不对板，协商解决", "t"), buyer)
                .arbitrations().getLast().caseId();

        service.ruleArbitration(new RuleArbitration(TENANT, shipped.orderId(), caseId,
                ArbitrationCase.Ruling.MEDIATED, null, "ARBITRATION-MEDIATED-0004", "卖家补偿 20 元，线下已转", "t"),
                admin);

        assertThat(creditStore.recorded()).as("调解结案不得产生任何 ARBITRATION_LOSS 事件").isEmpty();
        assertThat(creditStore.scoreOf(buyerId)).isEqualTo(100);
        assertThat(creditStore.scoreOf(sellerId)).isEqualTo(100);
    }

    @Test
    @DisplayName("同一订单重复裁决被状态机拒绝，信用事件不双计")
    void repeatedRulingDoesNotDoubleCharge() {
        service.setCreditService(new SecondhandCreditApplicationService(creditStore, time));
        SecondhandOrder shipped = ship(placed());
        PublicId caseId = service.fileArbitration(
                new FileArbitration(TENANT, shipped.orderId(), sellerId, "重复裁决防护", "t"), buyer)
                .arbitrations().getLast().caseId();
        service.ruleArbitration(new RuleArbitration(TENANT, shipped.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_FULL, PRICE, "ARBITRATION-2026-0003", "首次裁决", "t"), admin);

        ThrowingCallable again = () -> service.ruleArbitration(new RuleArbitration(TENANT, shipped.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(1_000L), "ARBITRATION-2026-0003",
                "重复裁决", "t"), admin);

        Throwable thrown = catchThrowable(again);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(creditStore.recorded()).as("只有首次裁决的一条扣分").hasSize(1);
    }

    // ------------------------------------------------------------------ 流程辅助

    private SecondhandOrder placed() {
        reservations.stock(listingId, 1);
        return service.placeOrder(new PlaceSecondhandOrder(TENANT, listingId, sellerId, buyerId, "九成新材料",
                PRICE, 1, "t", null, null), buyer,
                IdempotencyKey.of("place-" + System.nanoTime()));
    }

    private SecondhandOrder ship(SecondhandOrder order) {
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, order.orderId(), TENANT, order.price(), payerAccount, holdingAccount,
                time.now());
        SecondhandOrder paid = service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, order.orderId(),
                paymentId, order.price(), "payment-" + System.nanoTime(), "t"));
        return service.ship(new ShipOrder(TENANT, paid.orderId(), "SF", "SF-" + System.nanoTime(), null, null, "t"),
                seller);
    }

    private static final class CreditStore implements SecondhandCreditRepository {

        private final Map<String, Event> events = new HashMap<>();
        private final Map<String, Score> scores = new HashMap<>();

        List<Event> recorded() {
            return List.copyOf(events.values());
        }

        int scoreOf(PublicId userId) {
            return scores.getOrDefault(userId.value(), Score.initial(userId)).score();
        }

        @Override
        public Optional<Score> find(long tenantId, PublicId userId) {
            return Optional.ofNullable(scores.get(userId.value()));
        }

        @Override
        public long countEvents(long tenantId, PublicId userId) {
            return events.values().stream().filter(event -> event.userId().equals(userId)).count();
        }

        @Override
        public List<Event> findEvents(long tenantId, PublicId userId) {
            List<Event> rows = new ArrayList<>();
            for (Event event : events.values()) {
                if (event.userId().equals(userId)) {
                    rows.add(event);
                }
            }
            return rows;
        }

        @Override
        public boolean record(Event event) {
            return events.putIfAbsent(event.dedupeKey(), event) == null;
        }

        @Override
        public boolean updateScore(long tenantId, PublicId userId, long expectedVersion, int newScore, Instant at) {
            Score current = scores.get(userId.value());
            long version = current == null ? 1L : current.version();
            if (current != null && current.version() != expectedVersion) {
                return false;
            }
            scores.put(userId.value(), new Score(userId, newScore, version + 1, at));
            return true;
        }
    }
}

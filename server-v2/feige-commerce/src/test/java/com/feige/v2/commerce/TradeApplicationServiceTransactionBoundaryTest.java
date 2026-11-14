package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 写用例的事务边界回归：所有会落库的入口必须整体包在显式 {@link UnitOfWork} 里，
 * 让 CAS 更新、trade_order_move 审计、仲裁密文 upsert、Outbox 事件与通知同提交同回滚。
 *
 * <p>这里只断言"进入了事务边界恰好一次"，不重复状态机行为断言（那是
 * {@code SecondhandStateMachineTest} 的职责）：业务结果允许失败，但失败也必须发生在边界内，
 * 否则中途崩溃就会留下"状态已变、审计/事件缺失"的半条事实。
 */
class TradeApplicationServiceTransactionBoundaryTest {

    private static final long TENANT = 42L;
    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(10_000L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
    private final CommerceFakes.Payments payments = new CommerceFakes.Payments();
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Events events = new CommerceFakes.Events();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final RecordingUnitOfWork unitOfWork = new RecordingUnitOfWork();
    private final StudentVerificationSnapshotPort verifications = (accountId, tenantId) ->
            new StudentVerificationSnapshotPort.Snapshot(VerificationStatus.VERIFIED, tenantId, true);

    private final PublicId buyerId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
    private final PublicId adminId = PublicId.random();
    private final PublicId listingId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();

    private final CommercePolicy policy = new CommercePolicy(
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), Duration.ofHours(2),
            Duration.ofDays(10), Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4),
            200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10),
            PublicId.random());

    private final TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements,
            payments, notifications, idempotency, events, audit, identifiers, time, policy, unitOfWork, verifications);

    @Test
    @DisplayName("未认证买家下单被拒绝且不创建订单或预占库存")
    void unverifiedBuyerCannotPlaceOrder() {
        reservations.stock(listingId, 1);
        TradeApplicationService unverified = new TradeApplicationService(orders, reservations, settlements,
                payments, notifications, idempotency, events, audit, identifiers, time, policy, unitOfWork,
                (accountId, tenantId) -> new StudentVerificationSnapshotPort.Snapshot(
                        VerificationStatus.UNVERIFIED, null, true));

        Throwable thrown = catchThrowable(() -> unverified.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, sellerId, buyerId, "未认证商品", PRICE, 1, "t-unverified", null, null),
                tenant(buyerId, ActorRole.STUDENT), IdempotencyKey.of("tx-unverified")));

        assertThat(thrown).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(((com.feige.v2.kernel.error.V2Exception) thrown).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        assertThat(orders.findById(listingId)).isEmpty();
        assertThat(reservations.available(listingId)).isEqualTo(1);
        assertThat(unitOfWork.entered.get()).isZero();
    }
    @Test
    @DisplayName("全部写用例（下单/支付消费/履约/退款/仲裁/放款/取消/关闭/改价/超时）都在显式事务内执行")
    void everyWriteUseCaseRunsInsideExplicitTransaction() {
        // ---- 夹具：发布库存 + 真实下单到 PAID，供后续用例驱动 ----
        reservations.stock(listingId, 5);
        int before = unitOfWork.entered.get();
        SecondhandOrder placed = service.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, sellerId, buyerId, "事务边界夹具商品", PRICE, 1, "t", null, null),
                tenant(buyerId, ActorRole.STUDENT), IdempotencyKey.of("tx-place"));
        assertEnteredOnce("placeOrder", before);
        var facts = payments.recordPayment(PublicId.random(), placed.orderId(), TENANT, PRICE,
                payerAccount, holdingAccount, T0);

        inBoundary("consumePaymentSucceeded", () -> service.consumePaymentSucceeded(
                new TradeApplicationService.PaymentSucceededNotice(TENANT, placed.orderId(), facts.paymentId(),
                        PRICE, "tx-msg-1", "t")));
        inBoundary("ship", () -> service.ship(new TradeApplicationService.ShipOrder(TENANT, placed.orderId(),
                "SF", "SF-TX-1", null, null, "t"), tenant(sellerId, ActorRole.STUDENT)));
        inBoundary("requestRefund", () -> service.requestRefund(new TradeApplicationService.RequestRefund(
                TENANT, placed.orderId(), PublicId.random(), PRICE, "不想要了", null, "t"),
                tenant(buyerId, ActorRole.STUDENT)));
        inBoundary("approveRefund", () -> service.approveRefund(new TradeApplicationService.ApproveRefund(
                TENANT, placed.orderId(), PublicId.random(), PRICE, "approval-tx", "同意退款", "t"),
                tenant(sellerId, ActorRole.STUDENT)));
        inBoundary("confirmRefund", () -> service.confirmRefund(new TradeApplicationService.RefundReceipt(
                TENANT, placed.orderId(), PublicId.random(), PRICE, "tx-refund-msg", "t")));
        inBoundary("fileArbitration", () -> service.fileArbitration(new TradeApplicationService.FileArbitration(
                TENANT, placed.orderId(), sellerId, "申请仲裁", "t"), tenant(buyerId, ActorRole.STUDENT)));
        inBoundary("submitArbitrationEvidence", () -> service.submitArbitrationEvidence(
                new TradeApplicationService.SubmitArbitrationEvidence(TENANT, placed.orderId(), PublicId.random(),
                        "media-1", "证据描述", "t"), tenant(buyerId, ActorRole.STUDENT)));
        inBoundary("ruleArbitration", () -> service.ruleArbitration(new TradeApplicationService.RuleArbitration(
                TENANT, placed.orderId(), PublicId.random(),
                com.feige.v2.commerce.domain.support.ArbitrationCase.Ruling.CONTINUE_PERFORMANCE, null,
                "approval-tx", "裁决继续履行", "t"), tenant(adminId, ActorRole.SCHOOL_ADMIN)));
        inBoundary("executeArbitration", () -> service.executeArbitration(
                new TradeApplicationService.ExecuteArbitration(TENANT, placed.orderId(), PublicId.random(),
                        "执行", "t"), tenant(adminId, ActorRole.SCHOOL_ADMIN)));
        inBoundary("releaseEscrow", () -> service.releaseEscrow(new TradeApplicationService.ReleaseEscrow(
                TENANT, placed.orderId(), "approval-tx", "t"), tenant(buyerId, ActorRole.STUDENT)));
        inBoundary("recordSettlementResult", () -> service.recordSettlementResult(
                new TradeApplicationService.SettlementReceipt(TENANT, placed.orderId(),
                        placed.orderId() + ":ESCROW_RELEASE", true, null, "t")));
        inBoundary("cancel", () -> service.cancel(new TradeApplicationService.CancelOrder(TENANT,
                placed.orderId(), "approval-tx", "协商取消", "t"), tenant(adminId, ActorRole.SCHOOL_ADMIN)));
        inBoundary("close", () -> service.close(new TradeApplicationService.CloseOrder(TENANT,
                placed.orderId(), "approval-tx", "关闭", "t"), tenant(adminId, ActorRole.SCHOOL_ADMIN)));
        inBoundary("reprice", () -> service.reprice(new TradeApplicationService.Reprice(TENANT,
                placed.orderId(), Money.ofCnyMinor(8_000L), "t"), tenant(sellerId, ActorRole.STUDENT)));
        inBoundary("applyTimeout", () -> service.applyTimeout(new TradeApplicationService.TimeoutTask(
                placed.orderId(), TENANT, TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, T0), "t"));
    }

    @Test
    @DisplayName("任务截止时刻优先于启动快照：热设置把发货窗口改成 1h 后，执行侧必须真关单")
    void timeoutTaskDeadlineOverridesStaticPolicyWindow() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder paid = paidOrder(seller, buyer);
        orders.put(paid);
        time.advance(Duration.ofHours(2));

        var task = new TradeApplicationService.TimeoutTask(paid.orderId(), TENANT,
                TradeApplicationService.TimeoutKind.SHIPMENT_OVERDUE, T0.plus(Duration.ofHours(1)));

        assertThat(service.applyTimeout(task, "t-ship-1h"))
                .as("静态窗口是 3 天，但任务已带 1h 截止时刻：不能再按快照判一次把它丢掉")
                .isPresent();
        assertThat(orders.findById(paid.orderId()).orElseThrow().orderState())
                .isEqualTo(com.feige.v2.commerce.domain.trade.TradeOrderState.CANCELLED);
    }

    @Test
    @DisplayName("买家自动确认同样以任务截止时刻为准：静态 10 天不能压住热设置的 1h")
    void autoConfirmTaskDeadlineOverridesStaticPolicyWindow() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder shipped = shippedOrder(seller, buyer);
        orders.put(shipped);
        time.advance(Duration.ofHours(2));

        var task = new TradeApplicationService.TimeoutTask(shipped.orderId(), TENANT,
                TradeApplicationService.TimeoutKind.AUTO_CONFIRM, T0.plus(Duration.ofHours(1)));

        assertThat(service.applyTimeout(task, "t-auto-1h")).isPresent();
        assertThat(orders.findById(shipped.orderId()).orElseThrow().orderState())
                .isEqualTo(com.feige.v2.commerce.domain.trade.TradeOrderState.COMPLETED);
    }

    /** 已发货待确认的订单：发货事实与时间戳都按领域迁移写入。 */
    private SecondhandOrder shippedOrder(PublicId seller, PublicId buyer) {
        SecondhandOrder paid = paidOrder(seller, buyer);
        return paid.markShipped(new SecondhandOrder.ShipmentProof("SELF", null, "自送", T0),
                com.feige.v2.commerce.domain.support.Supervision.byParty(seller, ActorRole.STUDENT, "测试发货", T0),
                com.feige.v2.commerce.domain.trade.TradeOrderState.PAID, paid.version());
    }

    /** 已付款待发货的订单：领域状态按真实迁移序列推进，不伪造中间态。 */
    private SecondhandOrder paidOrder(PublicId seller, PublicId buyer) {
        SecondhandOrder open = SecondhandOrder.open(new SecondhandOrder.NewOrder(
                PublicId.random(), TENANT, "NO-TX-" + PublicId.random().value(), PublicId.random(), seller, buyer,
                "二手教材", Money.ofCnyMinor(10_000L), T0, null, null));
        SecondhandOrder reserved = open.reserve(
                com.feige.v2.commerce.domain.trade.TradeOrderState.CREATED, open.version(), T0);
        return reserved.confirmPayment(new SecondhandOrder.PaymentConfirmation(PublicId.random(),
                Money.ofCnyMinor(10_000L), PublicId.random(), PublicId.random(), T0),
                com.feige.v2.commerce.domain.support.Supervision.bySystem(PublicId.random(),
                        "test-payment", "AP-TEST", T0),
                com.feige.v2.commerce.domain.trade.TradeOrderState.RESERVED, reserved.version());
    }

    // ------------------------------------------------------------------ 夹具

    /** 在事务边界前后取增量：无论业务成功或抛错，边界内计数必须恰好 +1。 */
    private void inBoundary(String useCase, Runnable call) {
        int before = unitOfWork.entered.get();
        Throwable thrown = catchThrowable(call::run);
        assertThat(unitOfWork.entered.get())
                .as("用例 %s 必须进入显式事务（业务结果=%s）", useCase, thrown == null ? "成功" : thrown.getMessage())
                .isEqualTo(before + 1);
    }

    private void assertEnteredOnce(String useCase, int before) {
        assertThat(unitOfWork.entered.get()).as("用例 %s 必须进入显式事务", useCase).isEqualTo(before + 1);
    }

    private static ActiveTenant tenant(PublicId actorId, ActorRole role) {
        return new ActiveTenant(actorId, TENANT, TENANT, role, 1L, null);
    }

    /** 记录进入事务边界的次数；动作原样执行（与 kernel 的 Passthrough 同语义）。 */
    private static final class RecordingUnitOfWork implements UnitOfWork {

        private final AtomicInteger entered = new AtomicInteger();

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            entered.incrementAndGet();
            return action.get();
        }
    }
}

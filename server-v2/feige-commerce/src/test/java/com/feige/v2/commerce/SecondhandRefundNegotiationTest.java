package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.FileArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.application.TradeApplicationService.ScanQuery;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.application.TradeApplicationService.TimeoutKind;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 退款协商（M2-1）：卖家拒绝与买家撤销都把订单从"退款申请挂起"送回"已付款待发货"。
 *
 * <p>这条迁移的资金前提是"退款命令从未投出、钱仍在担保户"：一旦卖家已同意（工单在途）
 * 或申请已由仲裁接管，单方拒绝/撤销一律被拒——否则就是撤回一条已经在路上的退款。
 */
class SecondhandRefundNegotiationTest {

    private static final long TENANT = 88L;
    private static final Instant T0 = Instant.parse("2026-10-31T10:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(12_800L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
    private final CommerceFakes.Payments payments = new CommerceFakes.Payments();
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Events events = new CommerceFakes.Events();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();

    private final PublicId buyerId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();

    private final ActiveTenant buyer = tenant(buyerId);
    private final ActiveTenant seller = tenant(sellerId);

    private final CommercePolicy policy = new CommercePolicy(
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), Duration.ofHours(2),
            Duration.ofDays(10), Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4),
            200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10), PublicId.random());

    private final StudentVerificationSnapshotPort verifications = (accountId, tenantId) ->
            new StudentVerificationSnapshotPort.Snapshot(VerificationStatus.VERIFIED, tenantId, true);

    private final TradeApplicationService service = new TradeApplicationService(
            orders, reservations, settlements, payments, notifications, idempotency, events, audit,
            identifiers, time, policy, UnitOfWork.passthrough(), verifications, null, null, null, listings);

    @Test
    @DisplayName("卖家拒绝：订单回到待发货、否决理由落单，买家可改金额重新申请；之后的发货不被阻断")
    void sellerRejectReturnsOrderToPaidAndBuyerCanReapply() {
        SecondhandOrder paid = paidOrder();

        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-negotiate-reject"), buyer);
        SecondhandOrder rejected = service.rejectSellerRefund(seller, paid.orderId(), "商品已按描述发出，不退",
                "t-negotiate-reject");

        assertThat(rejected.orderState()).isEqualTo(TradeOrderState.PAID);
        assertThat(rejected.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(rejected.pendingRefundAmount()).isNull();
        assertThat(rejected.pendingRefundTicket()).isNull();
        assertThat(rejected.refundRejectedAt()).isEqualTo(T0);
        assertThat(rejected.refundRejectReason()).isEqualTo("商品已按描述发出，不退");
        assertThat(notifications.templates()).contains("secondhand.refund.rejected");

        // 拒绝不阻断履约：卖家仍可发货，随后买家确认收货。
        SecondhandOrder shipped = service.ship(new ShipOrder(TENANT, paid.orderId(), "CAMPUS_PICKUP", null,
                "宿舍楼下自取", null, "t-negotiate-reject"), seller);
        assertThat(shipped.orderState()).isEqualTo(TradeOrderState.SHIPPED);
        assertThat(shipped.refundRejectReason()).as("发货快照不应吞掉最近一次否决留痕").isEqualTo("商品已按描述发出，不退");

        // 另一条路径：买家改金额重新申请，旧否决事实被新申请清除。
        SecondhandOrder paidAgain = paidOrder();
        service.requestRefund(new RequestRefund(TENANT, paidAgain.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-negotiate-reapply"), buyer);
        SecondhandOrder rejectedAgain = service.rejectSellerRefund(seller, paidAgain.orderId(), "理由一",
                "t-negotiate-reapply");
        assertThat(rejectedAgain.cancelledAt())
                .as("申请被否决后订单不再处于已取消：旧取消时刻必须清空，否则下一次申请的倒计时立即到期")
                .isNull();

        time.advance(Duration.ofMinutes(20));
        SecondhandOrder reapplied = service.requestRefund(new RequestRefund(TENANT, paidAgain.orderId(),
                PublicId.random(), Money.ofCnyMinor(6_400L), "退一半", null, "t-negotiate-reapply"), buyer);
        assertThat(reapplied.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(reapplied.pendingRefundAmount()).isEqualTo(Money.ofCnyMinor(6_400L));
        assertThat(reapplied.refundRejectedAt()).isNull();
        assertThat(reapplied.refundRejectReason()).isNull();
        assertThat(reapplied.cancelledAt())
                .as("新申请的倒计时从本次申请时刻起算，而不是沿用被否决的旧时刻")
                .isEqualTo(T0.plus(Duration.ofMinutes(20)));
        assertThat(service.dueTimeouts(TimeoutKind.REFUND_AUTO_APPROVAL, new ScanQuery(null, 10)).items())
                .as("重新申请后 5 分钟不应立即触发自动审批")
                .extracting(TradeApplicationService.TimeoutTask::orderId)
                .doesNotContain(paidAgain.orderId());
        time.advance(Duration.ofMinutes(11));
        assertThat(service.dueTimeouts(TimeoutKind.REFUND_AUTO_APPROVAL, new ScanQuery(null, 10)).items())
                .extracting(TradeApplicationService.TimeoutTask::orderId)
                .contains(paidAgain.orderId());
    }

    @Test
    @DisplayName("买家撤销：回到待发货并通知卖家；卖家无权替买家撤销")
    void buyerCanWithdrawButSellerCannot() {
        SecondhandOrder paid = paidOrder();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-negotiate-withdraw"), buyer);

        assertThatThrownBy(() -> service.withdrawRefund(seller, paid.orderId(), "t-negotiate-withdraw"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("撤销退款申请");

        SecondhandOrder withdrawn = service.withdrawRefund(buyer, paid.orderId(), "t-negotiate-withdraw");
        assertThat(withdrawn.orderState()).isEqualTo(TradeOrderState.PAID);
        assertThat(withdrawn.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(withdrawn.pendingRefundAmount()).isNull();
        assertThat(notifications.templates()).contains("secondhand.refund.withdrawn");
    }

    @Test
    @DisplayName("退款命令已投出或仲裁接管后，拒绝/撤销一律 409（钱/裁决已不由单方意见决定）")
    void rejectAndWithdrawBlockedOnceRefundCommandInFlightOrArbitrationOpen() {
        SecondhandOrder approvedOrder = paidOrder();
        service.requestRefund(new RequestRefund(TENANT, approvedOrder.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-negotiate-guard"), buyer);
        service.approveSellerRefund(seller, approvedOrder.orderId(), "同意", "t-negotiate-guard");
        assertThatThrownBy(() -> service.rejectSellerRefund(seller, approvedOrder.orderId(), "反悔",
                "t-negotiate-guard"))
                .hasMessageContaining("退款命令已投出");
        assertThatThrownBy(() -> service.withdrawRefund(buyer, approvedOrder.orderId(), "t-negotiate-guard"))
                .hasMessageContaining("退款命令已投出");

        SecondhandOrder arbitratedOrder = paidOrder();
        service.requestRefund(new RequestRefund(TENANT, arbitratedOrder.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-negotiate-guard"), buyer);
        service.fileArbitration(new FileArbitration(TENANT, arbitratedOrder.orderId(), sellerId,
                "卖家拒绝沟通，申请平台介入", "t-negotiate-guard"), buyer);
        assertThatThrownBy(() -> service.rejectSellerRefund(seller, arbitratedOrder.orderId(), "拒绝",
                "t-negotiate-guard"))
                .hasMessageContaining("仲裁");
        assertThatThrownBy(() -> service.withdrawRefund(buyer, arbitratedOrder.orderId(), "t-negotiate-guard"))
                .hasMessageContaining("仲裁");
    }

    @Test
    @DisplayName("拒绝后超时自动审批不再命中该单；未拒绝的申请仍按时自动通过")
    void rejectedRequestNoLongerAutoApproves() {
        SecondhandOrder rejectedOrder = paidOrder();
        service.requestRefund(new RequestRefund(TENANT, rejectedOrder.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-negotiate-timeout"), buyer);
        service.rejectSellerRefund(seller, rejectedOrder.orderId(), "拒绝", "t-negotiate-timeout");

        SecondhandOrder pendingOrder = paidOrder();
        service.requestRefund(new RequestRefund(TENANT, pendingOrder.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-negotiate-timeout"), buyer);

        time.advance(Duration.ofMinutes(11));
        var due = service.dueTimeouts(TimeoutKind.REFUND_AUTO_APPROVAL, new ScanQuery(null, 20));
        assertThat(due.items()).extracting(TradeApplicationService.TimeoutTask::orderId)
                .containsExactly(pendingOrder.orderId());
        assertThat(service.findForActor(seller, rejectedOrder.orderId()).paymentState())
                .isEqualTo(PaymentState.PAID);
    }

    @Test
    @DisplayName("叫了跑腿但骑手还没取货：买家可以反悔退款，卖家同意也放行（未收货前可取消）")
    void refundAllowedWhileErrandNotYetPickedUp() {
        SecondhandOrder paidOrder = paidOrder();
        SecondhandOrder shipped = service.ship(new ShipOrder(TENANT, paidOrder.orderId(), "ERRAND", null,
                "跑腿配送", null, "t-pickup"), seller);
        service.setErrandPickup((tenantId, orderId) -> true);

        PublicId ticketId = PublicId.random();
        SecondhandOrder requested = service.requestRefund(new RequestRefund(TENANT, shipped.orderId(),
                ticketId, PRICE, "不想要了", null, "t-pickup"), buyer);
        assertThat(requested.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);

        var submission = service.approveRefund(
                new com.feige.v2.commerce.application.TradeApplicationService.ApproveRefund(TENANT,
                        shipped.orderId(), ticketId, PRICE, "APPROVAL-1",
                        "卖家同意取消", "t-pickup"), seller);
        assertThat(submission.outcome())
                .isEqualTo(com.feige.v2.commerce.port.SettlementCommandPort.Outcome.ACCEPTED);
    }

    @Test
    @DisplayName("骑手已取货：退款仍按已发货拒绝，只能等跑腿单结案或走仲裁")
    void refundDeniedOnceRiderPickedUp() {
        SecondhandOrder paidOrder = paidOrder();
        SecondhandOrder shipped = service.ship(new ShipOrder(TENANT, paidOrder.orderId(), "ERRAND", null,
                "跑腿配送", null, "t-picked"), seller);
        service.setErrandPickup((tenantId, orderId) -> false);

        assertThatThrownBy(() -> service.requestRefund(new RequestRefund(TENANT, shipped.orderId(),
                PublicId.random(), PRICE, "收到货了才反悔", null, "t-picked"), buyer))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.TRADE_ALREADY_SHIPPED));
    }

    @Test
    @DisplayName("拒绝不改变商品锁定：订单仍占用该商品，退款终态才归还")
    void rejectionKeepsListingLockedForThisOrder() {
        SecondhandOrder paid = paidOrder();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-negotiate-listing"), buyer);
        service.rejectSellerRefund(seller, paid.orderId(), "拒绝", "t-negotiate-listing");
        assertThat(listings.findById(paid.listingId()).orElseThrow().state())
                .as("拒绝退款不等于取消成交，商品仍应为本单保留")
                .isEqualTo(SecondhandListing.State.LOCKED);
    }

    @Test
    @DisplayName("部分退款后再次申请：协商窗口按本次申请重算，不再沿用首次申请的取消时刻被秒过")
    void refundWindowRestartsOnReapplyAfterPartialRefund() {
        SecondhandOrder paid = paidOrder();
        PublicId firstTicket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), firstTicket,
                Money.ofCnyMinor(6_400L), "退一半", null, "t-partial-reapply"), buyer);
        var submission = service.approveRefund(
                new com.feige.v2.commerce.application.TradeApplicationService.ApproveRefund(TENANT,
                        paid.orderId(), firstTicket, Money.ofCnyMinor(6_400L), "APPROVAL-PARTIAL",
                        "同意一半", "t-partial-reapply"), seller);
        assertThat(submission.outcome())
                .isEqualTo(com.feige.v2.commerce.port.SettlementCommandPort.Outcome.ACCEPTED);
        service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), firstTicket,
                Money.ofCnyMinor(6_400L), "receipt-partial-1", "t-partial-reapply"));

        time.advance(Duration.ofMinutes(20));
        PublicId secondTicket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), secondTicket,
                Money.ofCnyMinor(6_400L), "再退另一半", null, "t-partial-reapply"), buyer);

        // 修复点：再次申请必须把取消锚重置到本次申请时刻——旧实现沿用首次申请的 cancelledAt，
        // 扫描窗口早已过期，卖家对第二笔退款没有任何响应窗口就被自动通过。
        SecondhandOrder reapplied = service.findForActor(buyer, paid.orderId());
        assertThat(reapplied.cancelledAt())
                .as("再次申请的协商窗口从本次申请时刻起算")
                .isEqualTo(T0.plus(Duration.ofMinutes(20)));
        assertThat(reapplied.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(service.dueTimeouts(TradeApplicationService.TimeoutKind.REFUND_AUTO_APPROVAL,
                new ScanQuery(null, 10)).items())
                .extracting(TradeApplicationService.TimeoutTask::orderId)
                .as("刚重新申请不应立即触发自动审批")
                .doesNotContain(paid.orderId());
        time.advance(Duration.ofMinutes(11));
        assertThat(service.dueTimeouts(TradeApplicationService.TimeoutKind.REFUND_AUTO_APPROVAL,
                new ScanQuery(null, 10)).items())
                .extracting(TradeApplicationService.TimeoutTask::orderId)
                .contains(paid.orderId());
    }

    @Test
    @DisplayName("发货超时取消不越过取货线：骑手已取货的单不得被超时取消/全额退款")
    void shipmentTimeoutCancelSkippedOnceRiderPickedUp() {
        SecondhandOrder pickedUp = paidOrder();
        service.setErrandPickup(pickupPort(true));
        time.advance(Duration.ofDays(4));
        var due = service.dueTimeouts(TradeApplicationService.TimeoutKind.SHIPMENT_OVERDUE,
                new ScanQuery(null, 20));
        assertThat(due.items()).extracting(TradeApplicationService.TimeoutTask::orderId)
                .contains(pickedUp.orderId());
        var applied = service.applyTimeout(due.items().stream()
                .filter((task) -> task.orderId().equals(pickedUp.orderId())).findFirst().orElseThrow(), "t-picked-cancel");
        assertThat(applied).as("骑手已取货：发货超时取消必须干净跳过，交给跑腿结案或仲裁处置").isEmpty();
        assertThat(service.findForActor(buyer, pickedUp.orderId()).orderState())
                .isEqualTo(TradeOrderState.PAID);

        // 对照组：没叫过跑腿（端口缺省=未取货）的同类订单照常取消，证明守卫不是把整类任务一刀切。
        service.setErrandPickup(pickupPort(false));
        SecondhandOrder notPicked = paidOrder();
        time.advance(Duration.ofDays(4));
        var dueOthers = service.dueTimeouts(TradeApplicationService.TimeoutKind.SHIPMENT_OVERDUE,
                new ScanQuery(null, 20));
        var appliedOther = service.applyTimeout(dueOthers.items().stream()
                .filter((task) -> task.orderId().equals(notPicked.orderId())).findFirst().orElseThrow(), "t-picked-cancel");
        assertThat(appliedOther).as("未取货的订单超时取消照常执行").isPresent();
        assertThat(service.findForActor(buyer, notPicked.orderId()).orderState())
                .isEqualTo(TradeOrderState.CANCELLED);
    }

    @Test
    @DisplayName("退款超时自动审批不越过取货线：骑手已取货后不得自动放行取货前的全额退款主张")
    void refundAutoApprovalSkippedOnceRiderPickedUp() {
        SecondhandOrder paid = paidOrder();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(), PRICE,
                "不想要了", null, "t-picked-auto"), buyer);
        // 骑手在审批窗口内取了货（买家在取货前申请的全额退款主张还挂着）
        service.setErrandPickup(pickupPort(true));
        time.advance(Duration.ofMinutes(11));
        var due = service.dueTimeouts(TradeApplicationService.TimeoutKind.REFUND_AUTO_APPROVAL,
                new ScanQuery(null, 20));
        var task = due.items().stream().filter((item) -> item.orderId().equals(paid.orderId()))
                .findFirst().orElseThrow();
        assertThat(service.applyTimeout(task, "t-picked-auto"))
                .as("骑手已取货：超时自动审批必须跳过，与人工审批的 TRADE_ALREADY_SHIPPED 同源")
                .isEmpty();
        assertThat(service.findForActor(buyer, paid.orderId()).paymentState())
                .as("退款主张保持挂起，交给跑腿结案或仲裁处置")
                .isEqualTo(PaymentState.REFUND_REQUESTED);
    }

    // ------------------------------------------------------------------ 装配

    /** 全功能取货端口：notYetHandedOver = !handedOver，handedOverToRider 按测试开关给出真值。 */
    private static com.feige.v2.commerce.port.SecondhandErrandPickupPort pickupPort(boolean handedOver) {
        return new com.feige.v2.commerce.port.SecondhandErrandPickupPort() {
            @Override
            public boolean notYetHandedOver(long tenantId, PublicId secondhandOrderId) {
                return !handedOver;
            }

            @Override
            public boolean handedOverToRider(long tenantId, PublicId secondhandOrderId) {
                return handedOver;
            }
        };
    }

    private SecondhandOrder paidOrder() {
        PublicId newListingId = PublicId.random();
        listings.insert(SecondhandListing.publish(new SecondhandListing.NewListing(
                newListingId, TENANT, sellerId, "退款协商测试商品", "九成新", SecondhandListing.ConditionLevel.GOOD,
                PRICE, null, List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, false, time.now(),
                null, null, SecondhandListing.TradeMode.F2F)));
        reservations.stock(newListingId, 1);
        PublicId orderId = PublicId.random();
        SecondhandOrder placed = service.placeOrder(new PlaceSecondhandOrder(
                        TENANT, newListingId, sellerId, buyerId, "退款协商测试商品", PRICE, 1, "t-negotiate", null, null),
                buyer, IdempotencyKey.of("place-negotiate-" + orderId.value()));
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, placed.orderId(), TENANT, PRICE, payerAccount, holdingAccount, time.now());
        return service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, placed.orderId(), paymentId, PRICE,
                "pay-negotiate-" + orderId.value(), "t-negotiate"));
    }

    private static ActiveTenant tenant(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    }

}

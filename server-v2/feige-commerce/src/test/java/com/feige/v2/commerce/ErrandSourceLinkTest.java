package com.feige.v2.commerce;

import com.feige.v2.contracts.money.SettlementCommand.SettlementKind;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.feige.v2.commerce.application.ErrandApplicationService.AcceptErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.application.ErrandApplicationService.PlaceErrandOrder;
import com.feige.v2.commerce.application.ErrandApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.SecondhandErrandPricingService;
import com.feige.v2.commerce.application.SecondhandSellerAdvancePolicy;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository;
import com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.fakes.CommerceFakes;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * V154 二手订单 → 跑腿来源联动（PM 审查发现的跨业务断点）。
 *
 * <p>四条不变量在这里被钉住，任何一条回退都意味着"二手成交后叫跑腿"重新变成人工搬运：
 * <ol>
 *   <li><b>归属</b>：只有该笔二手交易的买卖双方能发起配送跑腿，第三方发起一律 ACCESS_DENIED；</li>
 *   <li><b>时机</b>：只认「已付款待发货」（PAID）——未付款交易未成立、已发货交付已发生；</li>
 *   <li><b>去重</b>：同一笔二手交易在途跑腿单最多一张，仅取货前取消可替换，历史取货/完成后不再建第二趟；</li>
 *   <li><b>反作弊</b>：来源交易的对手方不得承接本单（自买自送的第二形态）。</li>
 * </ol>
 *
 * <p>另有两条投影事实：来源进幂等指纹（同键换来源必须被识破），直接发单来源为空（历史单同形）。
 */
@DisplayName("V154 二手订单 → 跑腿来源联动：归属、时机、去重、对手方拦截")
class ErrandSourceLinkTest {

    private static final long TENANT = 91L;
    private static final Instant T0 = Instant.parse("2026-11-07T02:00:00Z");
    private static final Money FEE = Money.ofCnyMinor(1_500L);
    private static final Money PRICE = Money.ofCnyMinor(30_000L);
    /** 证据两阶段各 REQUIRED 1 张、收货码错误上限 5、自动完结 48h、售后期 7 天。 */
    private static final ErrandFulfillmentPolicy POLICY = new ErrandFulfillmentPolicy(1,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            30, 48, 5, 180, 7, false);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
    private final CommerceFakes.Payments payments = new CommerceFakes.Payments();
    private final CommerceFakes.Riders riders = new CommerceFakes.Riders(3, 5_000);
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Events events = new CommerceFakes.Events();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.ErrandEvidence evidence = new CommerceFakes.ErrandEvidence();
    private final CommerceFakes.EvidenceMedia media = new CommerceFakes.EvidenceMedia();
    private final CommerceFakes.ErrandLocations locations = new CommerceFakes.ErrandLocations();
    private final CommerceFakes.ErrandReceiptCodes receiptCodeStore = new CommerceFakes.ErrandReceiptCodes();
    private final CommerceFakes.ErrandDisputes disputes = new CommerceFakes.ErrandDisputes();
    private final CommerceFakes.ErrandPhoneWindows phoneWindows = new CommerceFakes.ErrandPhoneWindows();
    private final CommerceFakes.ReceiptCodes codec = new CommerceFakes.ReceiptCodes("4321");
    private final CommerceFakes.DisplayCipher displayCipher = new CommerceFakes.DisplayCipher();
    private final CommerceFakes.SecondhandOrders secondhandOrders = new CommerceFakes.SecondhandOrders();

    private final PublicId sellerId = PublicId.random();
    private final PublicId buyerId = PublicId.random();
    private final PublicId strangerId = PublicId.random();
    private final PublicId riderId = PublicId.random();
    private final PublicId campusId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();
    private final PublicId systemOperator = PublicId.random();
    private int sequence;

    private final ActiveTenant seller = tenant(sellerId);
    private final ActiveTenant buyer = tenant(buyerId);
    private final ActiveTenant stranger = tenant(strangerId);
    private final ActiveTenant rider = tenant(riderId);

    private final CommercePolicy policy = new CommercePolicy(Duration.ofMinutes(15), Duration.ofMinutes(30),
            Duration.ofDays(3), Duration.ofHours(2), Duration.ofDays(1), Duration.ofDays(2),
            Duration.ofHours(2), Duration.ofHours(4), 200, 300, 100,
            Duration.ofHours(6), Duration.ofMinutes(10), systemOperator);

    private final ErrandEvidenceService evidenceService = new ErrandEvidenceService(orders, evidence, media,
            idempotency, identifiers, time, UnitOfWork.passthrough());
    private final ErrandLocationService locationService = new ErrandLocationService(orders, locations,
            idempotency, time, UnitOfWork.passthrough(), ErrandLocationService.LocationThresholds.defaults());
    private final ErrandReceiptCodeService receiptCodeService = new ErrandReceiptCodeService(orders,
            receiptCodeStore, codec, idempotency, time, UnitOfWork.passthrough(), displayCipher);

    private final ErrandApplicationService service = new ErrandApplicationService(orders, settlements, payments,
            riders, notifications, idempotency, events, audit, identifiers, time, policy,
            UnitOfWork.passthrough(), evidenceService, locationService, receiptCodeService, disputes,
            phoneWindows, new CommerceFakes.RiderProfiles(), secondhandOrders);

    /** 指标读数（动态代理：只记被真正调用的方法名+实参，不替接口写 40 个空实现）。 */
    private final Map<String, Integer> metricCalls = new LinkedHashMap<>();

    {
        service.setMetrics(recording(metricCalls));
    }

    // ------------------------------------------------------------------ 归属

    @Test
    @DisplayName("买家叫跑腿：来源落到聚合，对手方由服务端读成卖家（不采信客户端自报）")
    void buyerInitiatesDeliveryErrand() {
        SecondhandOrder trade = paidTrade("SH-1");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), buyer, key("buyer"));

        assertThat(placed.source()).isNotNull();
        assertThat(placed.source().kind()).isEqualTo(ErrandOrder.ErrandSource.SECONDHAND_ORDER);
        assertThat(placed.source().sourceOrderId()).isEqualTo(trade.orderId());
        assertThat(placed.source().counterpartyId()).as("买家发单 → 对手方是卖家").isEqualTo(sellerId);
        assertThat(placed.orderState()).isEqualTo(ErrandOrderState.UNPAID);
    }

    @Test
    @DisplayName("卖家叫跑腿：对手方读成买家（同一笔交易两侧对称）")
    void sellerInitiatesDeliveryErrand() {
        SecondhandOrder trade = paidTrade("SH-2");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("seller"));

        assertThat(placed.source().counterpartyId()).as("卖家发单 → 对手方是买家").isEqualTo(buyerId);
    }

    @Test
    @DisplayName("第三方发起：ACCESS_DENIED —— 来源归属不靠表单，靠来源单事实")
    void strangerCannotInitiateForSomeoneElsesTrade() {
        SecondhandOrder trade = paidTrade("SH-3");
        assertDenied(() -> service.placeOrder(placeFor(trade.orderId()), stranger, key("stranger")),
                ErrorCode.ACCESS_DENIED);
        assertThat(orders.all()).isEmpty();
    }

    @Test
    @DisplayName("来源单不存在：RESOURCE_NOT_FOUND；只给一半（kind 或 id）→ VALIDATION_FAILED")
    void malformedSourceIsRejected() {
        assertDenied(() -> service.placeOrder(placeFor(PublicId.random()), buyer, key("missing")),
                ErrorCode.RESOURCE_NOT_FOUND);
        assertDenied(() -> service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", "二手 iPad", null, FEE, POLICY, "t", null, null, null,
                ErrandOrder.ErrandSource.SECONDHAND_ORDER, null), buyer, key("half-kind")),
                ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", "二手 iPad", null, FEE, POLICY, "t", null, null, null,
                null, PublicId.random()), buyer, key("half-id")), ErrorCode.VALIDATION_FAILED);
    }

    // ------------------------------------------------------------------ 时机

    @Test
    @DisplayName("未付款的二手单不能叫跑腿（交易未成立，没有可配送的标的）")
    void unpaidTradeCannotSpawnErrand() {
        SecondhandOrder created = openTrade("SH-4");
        secondhandOrders.put(created);
        assertDenied(() -> service.placeOrder(placeFor(created.orderId()), buyer, key("unpaid")),
                ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("已发货的二手单不能再叫跑腿（交付事实已发生，再来一单就是重复搬运）")
    void shippedTradeCannotSpawnErrand() {
        SecondhandOrder trade = paidTrade("SH-5");
        SecondhandOrder shipped = trade.markShipped(new SecondhandOrder.ShipmentProof("SELF", null, "自送", T0),
                Supervision.bySystem(systemOperator, "test-ship", "AP-TEST", T0),
                TradeOrderState.PAID, trade.version());
        secondhandOrders.put(shipped);
        assertDenied(() -> service.placeOrder(placeFor(shipped.orderId()), seller, key("shipped")),
                ErrorCode.VALIDATION_FAILED);
    }

    // ------------------------------------------------------------------ 去重

    @Test
    @DisplayName("同一笔二手交易在途只允许一张跑腿单：第二张 409 且指名单号与状态；取消后可再来一单")
    void oneActiveErrandPerTradeThenReusableAfterCancel() {
        SecondhandOrder trade = paidTrade("SH-6");
        ErrandOrder first = service.placeOrder(placeFor(trade.orderId()), buyer, key("dup-1"));
        Throwable blocked = catchThrowable(
                () -> service.placeOrder(placeFor(trade.orderId()), buyer, key("dup-2")));
        assertThat(blocked).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) blocked).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        // 拒绝文案必须点名"是哪一张、卡在哪一步"：只回一句"你已经有单了"，用户和客服都得再猜一遍
        assertThat(blocked.getMessage())
                .as("409 文案带挡住它的单号与状态")
                .contains(first.orderNo())
                .contains(ErrandOrderState.UNPAID.name());

        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, first.orderId(),
                ErrandCloseKind.USER_CANCEL, null, "改约快递", "t"), buyer);
        assertThat(cancelled.orderState()).isEqualTo(ErrandOrderState.CANCELLED);

        ErrandOrder again = service.placeOrder(placeFor(trade.orderId()), buyer, key("dup-3"));
        assertThat(again.source().sourceOrderId()).isEqualTo(trade.orderId());
        assertThat(again.orderId()).isNotEqualTo(first.orderId());
    }

    @Test
    @DisplayName("挡住的可能不是最早那张：取消后重发的单在途时，409 点名的是这一张新单")
    void blockerIsTheActiveOneNotTheHistoricalOne() {
        SecondhandOrder trade = paidTrade("SH-6b");
        ErrandOrder first = service.placeOrder(placeFor(trade.orderId()), buyer, key("blk-1"));
        service.cancel(new CancelErrand(TENANT, first.orderId(), ErrandCloseKind.USER_CANCEL, null, "改约", "t"),
                buyer);
        ErrandOrder second = service.placeOrder(placeFor(trade.orderId()), buyer, key("blk-2"));

        Throwable blocked = catchThrowable(
                () -> service.placeOrder(placeFor(trade.orderId()), buyer, key("blk-3")));
        assertThat(blocked.getMessage())
                .contains(second.orderNo())
                .doesNotContain(first.orderNo());
    }

    @Test
    @DisplayName("合票单已取货后被管理员终止：同键回放原单，新键不得再次使用来源运费建单")
    void pickedUpCancelledSourceCannotSpawnAnotherErrand() {
        SecondhandOrder trade = paidTrade("SH-picked-cancelled");
        freezeErrandFee(trade, FEE.minor());
        IdempotencyKey placementKey = key("picked-cancelled-place");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, placementKey);
        ErrandOrder picked = pickUpSourceErrand(placed);
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, picked.orderId(),
                ErrandCloseKind.ADMIN_CANCEL, "AP-PICKED-CANCEL", "已取货后终止", "t"), adminTenant());

        assertThat(cancelled.pickedUpAt()).isNotNull();
        assertThat(cancelled.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(secondhandOrders.findByIdInTenant(trade.orderId(), TENANT).orElseThrow().orderState())
                .isEqualTo(TradeOrderState.PAID);
        assertThat(service.placeOrder(placeFor(trade.orderId()), seller, placementKey).orderId())
                .isEqualTo(cancelled.orderId());
        assertDenied(() -> service.placeOrder(placeFor(trade.orderId()), seller, key("after-picked-cancel")),
                ErrorCode.CONFLICT);
        assertThat(orders.all()).hasSize(1);
        assertThat(settlements.submissions()).hasSize(1);
        assertThat(settlements.submissions().getFirst().businessEventId()).endsWith(":RIDER_COMPENSATION");
    }

    @Test
    @DisplayName("历史已取货的取消单不得被较新未取货取消单掩盖")
    void newerUnpickedCancellationCannotHideHistoricalPickup() {
        SecondhandOrder trade = paidTrade("SH-history-picked");
        freezeErrandFee(trade, FEE.minor());
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("history-picked"));
        ErrandOrder picked = pickUpSourceErrand(placed);
        service.cancel(new CancelErrand(TENANT, picked.orderId(), ErrandCloseKind.ADMIN_CANCEL,
                "AP-HISTORY-PICKED", "已取货后终止", "t"), adminTenant());

        // 模拟修复前已有的非法重发历史；创建防线必须检查全部来源历史，不能只看最新一张。
        ErrandOrder legacy = ErrandOrder.open(new ErrandOrder.NewErrandOrder(identifiers.nextPublicId(), TENANT,
                "ER-LEGACY-UNPICKED", sellerId, campusId, 1, 800, T0, T0.plusSeconds(3600),
                "东区宿舍", "西区宿舍", "DIGITAL", null, null, FEE, POLICY, time.now(), placed.source()));
        ErrandOrder latest = legacy.cancel(ErrandCloseKind.USER_CANCEL, null,
                Supervision.byParty(sellerId, ActorRole.STUDENT, "历史未取货取消", time.now()),
                legacy.orderState(), legacy.version());
        orders.put(latest);
        assertThat(orders.findLatestBySource(TENANT, placed.source().kind(), trade.orderId()).orElseThrow().orderId())
                .isEqualTo(latest.orderId());
        assertThat(latest.pickedUpAt()).isNull();

        assertDenied(() -> service.placeOrder(placeFor(trade.orderId()), seller, key("history-hidden-retry")),
                ErrorCode.CONFLICT);
        assertThat(orders.all()).hasSize(2);
    }

    @ParameterizedTest
    @EnumSource(value = ErrandOrderState.class,
            names = {"COMPLETED_MANUAL", "COMPLETED_AUTO", "COMPLETED_ADMIN", "POST_COMPLETION_DISPUTE"})
    @DisplayName("来源交易仍PAID也不得在跑腿完成或售后争议后再开第二趟")
    void completedOrPostSaleSourceCannotSpawnAnotherErrand(ErrandOrderState state) {
        SecondhandOrder trade = paidTrade("SH-completed-" + state);
        freezeErrandFee(trade, FEE.minor());
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("completed-place"));
        ErrandOrder picked = pickUpSourceErrand(placed);
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-source-delivery-" + mediaId.value());
        evidenceService.submit(new ErrandEvidenceService.EvidenceSubmission(TENANT, picked.orderId(),
                com.feige.v2.commerce.domain.errand.ErrandEvidenceStage.DELIVERY,
                List.of(mediaId), time.now(), "t"), rider, key("source-delivery-evidence"));
        ErrandOrder delivered = service.markDelivered(new ErrandApplicationService.RecordDelivery(TENANT,
                picked.orderId(), "oss://evidence/source-delivery.jpg", "已送达", "t"), rider);
        Supervision system = Supervision.bySystem(systemOperator, "历史完成事实", "AP-HISTORY-COMPLETED", time.now());
        Money earning = Money.ofCnyMinor(1455L);
        ErrandOrder completed = switch (state) {
            case COMPLETED_MANUAL -> delivered.completeByReceiptCode(
                    Supervision.byParty(riderId, ActorRole.STUDENT, "收货码完成", time.now()), true,
                    earning, "证据完整", delivered.orderState(), delivered.version());
            case COMPLETED_AUTO -> delivered.completeBySystem(system, "history-auto-complete", "通过",
                    earning, true, false, true, true, false, delivered.orderState(), delivered.version());
            default -> delivered.completeByAdmin(system, true, earning, "证据完整",
                    delivered.orderState(), delivered.version());
        };
        orders.put(completed);
        if (state == ErrandOrderState.POST_COMPLETION_DISPUTE) {
            service.openPostCompletionDispute(new ErrandApplicationService.OpenDispute(TENANT,
                    completed.orderId(), "DAMAGED", "售后损坏争议", "t"), seller);
        }
        assertThat(orders.findById(placed.orderId()).orElseThrow().orderState()).isEqualTo(state);

        assertDenied(() -> service.placeOrder(placeFor(trade.orderId()), seller, key("completed-retry")),
                ErrorCode.CONFLICT);
        assertThat(orders.all()).hasSize(1);
    }

    @Test
    @DisplayName("合票取货前取消且无需本单退款时，可复用冻结运费替换同项配送")
    void unpickedCoveredCancellationStillAllowsReplacement() {
        SecondhandOrder trade = paidTrade("SH-unpicked-replace");
        freezeErrandFee(trade, FEE.minor());
        ErrandOrder first = service.placeOrder(placeFor(trade.orderId()), seller, key("unpicked-first"));
        service.cancel(new CancelErrand(TENANT, first.orderId(), ErrandCloseKind.USER_CANCEL, null,
                "取货前重新约时间", "t"), seller);

        ErrandOrder replacement = service.placeOrder(placeFor(trade.orderId()), seller, key("unpicked-replace"));
        assertThat(replacement.orderId()).isNotEqualTo(first.orderId());
        assertThat(replacement.coveredBySource()).isTrue();
        assertThat(replacement.fee()).isEqualTo(FEE);
        assertThat(replacement.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(settlements.submissions()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "REJECTED", "PARTIAL"})
    @DisplayName("自付来源单取前取消退款未收敛时禁止新键替换，原键可回放，全额到账后才放行")
    void unresolvedSourceRefundBlocksReplacementUntilFullyRefunded(String outcome) {
        SecondhandOrder trade = paidTrade("SH-refund-" + outcome);
        IdempotencyKey originalKey = key("refund-original");
        ErrandOrder first = paid(service.placeOrder(placeFor(trade.orderId()), buyer, originalKey));
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, first.orderId(),
                ErrandCloseKind.USER_CANCEL, null, "取货前取消", "t"), buyer);
        PublicId ticket = cancelled.pendingRefundTicket();
        assertThat(cancelled.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        if (outcome.equals("REJECTED")) {
            service.refundRejected(new ErrandApplicationService.RefundRejection(TENANT, first.orderId(), ticket,
                    cancelled.refundEventId(ticket), "渠道拒绝，待重试", "t"));
        } else if (outcome.equals("PARTIAL")) {
            service.confirmRefund(new ErrandApplicationService.RefundReceipt(TENANT, first.orderId(), ticket,
                    Money.ofCnyMinor(500L), "partial-refund-" + outcome, "t"));
        }
        ErrandOrder unresolved = orders.findById(first.orderId()).orElseThrow();
        assertThat(service.placeOrder(placeFor(trade.orderId()), buyer, originalKey).orderId())
                .isEqualTo(first.orderId());
        assertDenied(() -> service.placeOrder(placeFor(trade.orderId()), buyer, key("refund-blocked")),
                ErrorCode.CONFLICT);
        assertThat(orders.all()).hasSize(1);

        // 部分回执只归还一部分资金，不能被视为整笔取消的处置完成。
        if (outcome.equals("PARTIAL")) {
            assertThat(unresolved.paymentState()).isEqualTo(PaymentState.REFUNDED_PARTIAL);
            return;
        }
        Money remaining = first.paidAmount().subtract(unresolved.refundedAmount());
        ErrandOrder refunded = service.confirmRefund(new ErrandApplicationService.RefundReceipt(TENANT,
                first.orderId(), ticket, remaining, "final-refund-" + outcome, "t"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        ErrandOrder replacement = service.placeOrder(placeFor(trade.orderId()), buyer, key("refund-complete-replace"));
        assertThat(replacement.orderId()).isNotEqualTo(first.orderId());
        assertThat(replacement.paymentState()).isEqualTo(PaymentState.UNPAID);
    }

    @Test
    @DisplayName("较新未付款取消不能掩盖同来源更早的在途退款")
    void newerCancellationCannotHideUnresolvedSourceRefund() {
        SecondhandOrder trade = paidTrade("SH-refund-hidden");
        ErrandOrder first = paid(service.placeOrder(placeFor(trade.orderId()), buyer, key("refund-hidden")));
        service.cancel(new CancelErrand(TENANT, first.orderId(), ErrandCloseKind.USER_CANCEL, null,
                "取前取消退款在途", "t"), buyer);
        ErrandOrder legacy = ErrandOrder.open(new ErrandOrder.NewErrandOrder(identifiers.nextPublicId(), TENANT,
                "ER-LEGACY-REFUND-UNPICKED", buyerId, campusId, 1, 800, T0, T0.plusSeconds(3600),
                "东区宿舍", "西区宿舍", "DIGITAL", null, null, FEE, POLICY, time.now(), first.source()));
        orders.put(legacy.cancel(ErrandCloseKind.USER_CANCEL, null,
                Supervision.byParty(buyerId, ActorRole.STUDENT, "历史未付款取消", time.now()),
                legacy.orderState(), legacy.version()));

        assertDenied(() -> service.placeOrder(placeFor(trade.orderId()), buyer, key("refund-hidden-retry")),
                ErrorCode.CONFLICT);
        assertThat(orders.all()).hasSize(2);
    }

    private ErrandOrder pickUpSourceErrand(ErrandOrder placed) {
        riders.decide(riderId, RiderEligibility.Decision.ELIGIBLE);
        ErrandOrder accepted = service.accept(new AcceptErrand(TENANT, placed.orderId(), consent(), "t"), rider);
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-source-history-" + mediaId.value());
        evidenceService.submit(new ErrandEvidenceService.EvidenceSubmission(TENANT, accepted.orderId(),
                com.feige.v2.commerce.domain.errand.ErrandEvidenceStage.PICKUP,
                List.of(mediaId), time.now(), "t"), rider, key("source-history-evidence"));
        return service.markPickedUp(new ErrandApplicationService.RecordPickup(TENANT, accepted.orderId(),
                "oss://evidence/source-history.jpg", "已取货", "t"), rider);
    }

    // ------------------------------------------------------------------ 对手方拦截

    @Test
    @DisplayName("对手方（卖家）不能承接买家发起的这单跑腿：领域拒绝并点名原因；第三方骑手可接")
    void counterpartyCannotAcceptTheErrand() {
        SecondhandOrder trade = paidTrade("SH-7");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), buyer, key("cp-place"));
        ErrandOrder paid = paid(placed);

        // 两名候选骑手资质都合格：拒绝必须来自"对手方"这条不变量，而不是资质闸
        riders.decide(sellerId, RiderEligibility.Decision.ELIGIBLE);
        riders.decide(riderId, RiderEligibility.Decision.ELIGIBLE);

        Throwable rejected = catchThrowable(() -> service.accept(
                new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), seller));
        assertThat(rejected).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) rejected).errorCode()).isEqualTo(ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertThat(rejected.getMessage()).contains("自己这笔交易");
        assertThat(orders.findById(paid.orderId()).orElseThrow().riderId()).isNull();

        ErrandOrder accepted = service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider);
        assertThat(accepted.orderState()).isEqualTo(ErrandOrderState.ACCEPTED);
        assertThat(accepted.riderId()).isEqualTo(riderId);
    }

    // ------------------------------------------------------------------ 指纹与直发兼容

    @Test
    @DisplayName("同一幂等键换来源单号重放 → IDEMPOTENT_KEY_REUSED（来源进指纹）")
    void sameIdempotencyKeyWithDifferentSourceIsRejected() {
        SecondhandOrder tradeA = paidTrade("SH-8");
        SecondhandOrder tradeB = paidTrade("SH-9");
        IdempotencyKey key = key("fp");
        service.placeOrder(placeFor(tradeA.orderId()), buyer, key);
        assertDenied(() -> service.placeOrder(placeFor(tradeB.orderId()), buyer, key),
                ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    @Test
    @DisplayName("直接发单（不带来源）：来源为空、不触发任何来源闸，历史行为不变")
    void plainErrandStillWorksWithoutSource() {
        ErrandOrder placed = service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, POLICY, "t"), buyer, key("plain"));
        assertThat(placed.source()).isNull();
        assertThat(placed.orderState()).isEqualTo(ErrandOrderState.UNPAID);
    }

    @Test
    @DisplayName("用户侧来源反查：取最新一张（取消后重发的单盖过旧单），只认租户+来源，直接发单不命中")
    void sourceLinkReadsLatestBySource() {
        SecondhandOrder trade = paidTrade("SH-10");
        ErrandOrder first = service.placeOrder(placeFor(trade.orderId()), buyer, key("read-1"));
        service.cancel(new CancelErrand(TENANT, first.orderId(), ErrandCloseKind.USER_CANCEL, null,
                "改约快递", "t"), buyer);
        ErrandOrder second = service.placeOrder(placeFor(trade.orderId()), buyer, key("read-2"));

        var link = service.sourceLink(TENANT, ErrandOrder.ErrandSource.SECONDHAND_ORDER, trade.orderId())
                .orElseThrow();
        assertThat(link.orderNo()).isEqualTo(second.orderNo());
        assertThat(link.state()).isEqualTo(ErrandOrderState.UNPAID.name());

        // 直接发单（无来源）：任何来源单号都反查不到它
        service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, POLICY, "t"), buyer, key("read-plain"));
        assertThat(service.sourceLink(TENANT, ErrandOrder.ErrandSource.SECONDHAND_ORDER, PublicId.random()))
                .isEmpty();

        // 跨租户：同一来源单 ID 在别校读不到（租户谓词在 WHERE 第一位）
        assertThat(service.sourceLink(TENANT + 1, ErrandOrder.ErrandSource.SECONDHAND_ORDER, trade.orderId()))
                .isEmpty();
    }

    // ------------------------------------------------------------------ 来源失效补偿（V155）

    @Test
    @DisplayName("来源交易退款：未支付的跑腿单被系统关成 SOURCE_INVALIDATED，一分钱不动")
    void refundedTradeClosesUnpaidErrandWithoutMoney() {
        SecondhandOrder trade = paidTrade("SH-11");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), buyer, key("inv-unpaid"));

        int closed = service.invalidateSource(TENANT, trade.orderId(), "refund-receipt");

        assertThat(closed).as("关掉一张单").isEqualTo(1);
        ErrandOrder after = orders.findById(placed.orderId()).orElseThrow();
        assertThat(after.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(after.fulfillment().closeKind()).isEqualTo(ErrandCloseKind.SOURCE_INVALIDATED);
        assertThat(after.pendingRefundTicket()).as("未支付：没有退款工单").isNull();
        assertThat(settlements.submissions()).as("未支付：不投任何资金命令").isEmpty();
    }

    @Test
    @DisplayName("来源交易退款：已付但没人接单的跑腿单被关掉，并沿既有咽喉全额退回跑腿费")
    void refundedTradeClosesPaidUnclaimedErrandAndRefunds() {
        SecondhandOrder trade = paidTrade("SH-12");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("inv-paid"));
        ErrandOrder paid = paid(placed);
        assertThat(paid.orderState()).isEqualTo(ErrandOrderState.PAID);

        int closed = service.invalidateSource(TENANT, trade.orderId(), "refund-receipt");

        assertThat(closed).isEqualTo(1);
        ErrandOrder after = orders.findById(paid.orderId()).orElseThrow();
        assertThat(after.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(after.fulfillment().closeKind()).isEqualTo(ErrandCloseKind.SOURCE_INVALIDATED);
        assertThat(after.pendingRefundTicket()).as("已支付：关单时生成退款工单").isNotNull();
        assertThat(settlements.submissions()).as("沿 submitRemainingRefund 同一咽喉投退款").hasSize(1);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.source-invalidated"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(placed.publisherId());
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(placed.orderId());
                });
    }

    @Test
    @DisplayName("来源交易退款：骑手已接单但还没取货，也关单退款（货没离开卖家，这一趟没发生、骑手不结算）")
    void refundedTradeClosesAcceptedButUnpickedErrand() {
        SecondhandOrder trade = paidTrade("SH-13");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), buyer, key("inv-accepted"));
        ErrandOrder paid = paid(placed);
        riders.decide(riderId, RiderEligibility.Decision.ELIGIBLE);
        ErrandOrder accepted = service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider);

        int closed = service.invalidateSource(TENANT, trade.orderId(), "refund-receipt");

        assertThat(closed).as("货还在卖家手上，可以关").isEqualTo(1);
        ErrandOrder after = orders.findById(accepted.orderId()).orElseThrow();
        assertThat(after.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(after.fulfillment().closeKind()).isEqualTo(ErrandCloseKind.SOURCE_INVALIDATED);
        assertThat(after.pendingRefundTicket()).as("已支付：关单时生成退款工单").isNotNull();
        assertThat(settlements.submissions()).as("沿同一咽喉投退款，骑手拿不到这一趟的钱").hasSize(1);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.source-invalidated"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .containsExactlyInAnyOrder(accepted.publisherId(), accepted.riderId());
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.source-invalidated"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::relatedId)
                .containsOnly(accepted.orderId());
    }

    @Test
    @DisplayName("来源交易退款：骑手已取货不自动关单，只广播提醒（货在骑手手上，必须人工处置）")
    void refundedTradeLeavesPickedUpErrandAlone() {
        SecondhandOrder trade = paidTrade("SH-13b");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), buyer, key("inv-picked"));
        ErrandOrder paid = paid(placed);
        riders.decide(riderId, RiderEligibility.Decision.ELIGIBLE);
        ErrandOrder accepted = service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider);
        // REQUIRED 取证策略：先登记一张取货证据，才能推进到 PICKED_UP
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-pickup-" + mediaId.value());
        evidenceService.submit(new com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission(
                TENANT, accepted.orderId(), com.feige.v2.commerce.domain.errand.ErrandEvidenceStage.PICKUP,
                List.of(mediaId), time.now(), "t"), rider, key("evidence-pickup"));
        ErrandOrder picked = service.markPickedUp(new com.feige.v2.commerce.application.ErrandApplicationService
                .RecordPickup(TENANT, accepted.orderId(), "oss://evidence/pickup.jpg", "已取货", "t"), rider);

        int closed = service.invalidateSource(TENANT, trade.orderId(), "refund-receipt");

        assertThat(closed).as("货已在骑手手上，一张都不关").isZero();
        ErrandOrder after = orders.findById(picked.orderId()).orElseThrow();
        assertThat(after.orderState()).isEqualTo(ErrandOrderState.PICKED_UP);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.source-refunded-pending"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .containsExactlyInAnyOrder(picked.publisherId(), picked.riderId());
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.source-refunded-pending"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::tenantId)
                .containsOnly(TENANT);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.source-refunded-pending"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::relatedId)
                .containsOnly(picked.orderId());
        assertThat(settlements.submissions()).isEmpty();
    }

    @Test
    @DisplayName("合票代收已取货后来源退款：自动终止，骑手按 50% 补 727 分（同账本、不从本单退款）")
    void coveredPickedUpErrandTerminatesWithRiderCompensation() {
        SecondhandOrder trade = paidTrade("SH-13c");
        freezeErrandFee(trade, FEE.minor());
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("inv-covered-picked"));
        riders.decide(riderId, RiderEligibility.Decision.ELIGIBLE);
        ErrandOrder accepted = service.accept(new AcceptErrand(TENANT, placed.orderId(), consent(), "t"), rider);
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-covered-pickup-" + mediaId.value());
        evidenceService.submit(new com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission(
                TENANT, accepted.orderId(), com.feige.v2.commerce.domain.errand.ErrandEvidenceStage.PICKUP,
                List.of(mediaId), time.now(), "t"), rider, key("evidence-covered-pickup"));
        ErrandOrder picked = service.markPickedUp(new com.feige.v2.commerce.application.ErrandApplicationService
                .RecordPickup(TENANT, accepted.orderId(), "oss://evidence/pickup.jpg", "已取货", "t"), rider);

        var quote = service.previewFunds(picked,
                com.feige.v2.commerce.application.ErrandFundsPreview.Action.ORDER_FORCE_CANCEL, null, adminTenant());
        int closed = service.invalidateSource(TENANT, trade.orderId(), "refund-receipt");

        assertThat(closed).as("钱不在本单收，已取货也能终止").isEqualTo(1);
        ErrandOrder after = orders.findById(picked.orderId()).orElseThrow();
        assertThat(after.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(after.fulfillment().closeKind()).isEqualTo(ErrandCloseKind.SOURCE_INVALIDATED);
        // 代收单不在本单退款：唯一一笔资金命令是骑手补偿
        assertThat(settlements.submissions()).hasSize(1);
        var compensation = settlements.submissions().get(0);
        assertThat(quote.legs()).hasSize(1);
        assertThat(quote.legs().getFirst().amount()).isEqualTo(compensation.amount());
        assertThat(quote.legs().getFirst().eventId()).isEqualTo(compensation.businessEventId());
        assertThat(compensation.kind()).isEqualTo(SettlementKind.RIDER_EARNING);
        assertThat(compensation.businessEventId()).endsWith(":RIDER_COMPENSATION");
        // 1500 分运费、抽成 300 bps → 应得 1455；补 50% = 727（下限 200、上限 1500 都不触发）
        assertThat(compensation.amount()).isEqualTo(Money.ofCnyMinor(727L));
        assertThat(notifications.templates()).contains("errand.source-invalidated");
    }

    @Test
    @DisplayName("重复通知幂等：第二次退款回执不会再关一次，也不会重复投退款")
    void invalidateIsIdempotentOnRepeatedReceipts() {
        SecondhandOrder trade = paidTrade("SH-14");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("inv-idem"));
        paid(placed);

        assertThat(service.invalidateSource(TENANT, trade.orderId(), "receipt-1")).isEqualTo(1);
        assertThat(service.invalidateSource(TENANT, trade.orderId(), "receipt-2")).isZero();
        assertThat(settlements.submissions()).hasSize(1);
    }

    @Test
    @DisplayName("用户不能自己声称『来源失效』：只有系统/管理员能关这张单")
    void userCannotClaimSourceInvalidation() {
        SecondhandOrder trade = paidTrade("SH-15");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), buyer, key("inv-forge"));
        assertDenied(() -> service.cancel(new CancelErrand(TENANT, placed.orderId(),
                ErrandCloseKind.SOURCE_INVALIDATED, null, "我交易退了", "t"), buyer), ErrorCode.ACCESS_DENIED);
        assertThat(orders.findById(placed.orderId()).orElseThrow().orderState())
                .isEqualTo(ErrandOrderState.UNPAID);
    }

    // ------------------------------------------------------------------ 观测面（第六轮）

    @Test
    @DisplayName("来源指标：渗透率分子分母都发（直发记 NONE）、同源去重命中计数、对手方拦截计数")
    void sourceMetricsCoverPenetrationDedupAndCounterparty() {
        // 分母：直接发单也必须记一次 NONE，否则渗透率算不出来
        service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, POLICY, "t"), buyer, key("m-plain"));
        assertThat(metricCalls).as("直发单：来源类型记 NONE").containsEntry("errandSourceOrder:NONE", 1);

        // 分子：二手来源成功发单记来源类型本身
        SecondhandOrder trade = paidTrade("SH-M1");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), buyer, key("m-src"));
        assertThat(metricCalls).containsEntry("errandSourceOrder:SECONDHAND_ORDER", 1);

        // 同源去重命中：被 409 拦下的这一次也必须计数（拦截是事实，不能随事务回滚消失）
        assertDenied(() -> service.placeOrder(placeFor(trade.orderId()), buyer, key("m-dup")),
                ErrorCode.CONFLICT);
        assertThat(metricCalls).containsEntry("errandSourceDuplicateBlocked", 1);

        // 对手方接单拦截：卖家去接买家发起的这单 → 记一次
        ErrandOrder paid = paid(placed);
        riders.decide(sellerId, RiderEligibility.Decision.ELIGIBLE);
        assertDenied(() -> service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), seller),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertThat(metricCalls).containsEntry("errandSourceCounterpartyRejected", 1);

        // 合法骑手接单不计"拦截"——否则这条读数会退化成"接单量"
        riders.decide(riderId, RiderEligibility.Decision.ELIGIBLE);
        service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider);
        assertThat(metricCalls).containsEntry("errandSourceCounterpartyRejected", 1);
    }

    // ------------------------------------------------------------------ 夹具

    /**
     * 记录型 {@link com.feige.v2.kernel.observability.V2Metrics}：
     * 动态代理把"方法名:实参"累加到 map，避免为 40+ 个方法逐个写空实现。
     */
    private static com.feige.v2.kernel.observability.V2Metrics recording(Map<String, Integer> calls) {
        return (com.feige.v2.kernel.observability.V2Metrics) java.lang.reflect.Proxy.newProxyInstance(
                ErrandSourceLinkTest.class.getClassLoader(),
                new Class<?>[]{com.feige.v2.kernel.observability.V2Metrics.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("toString".equals(name)) {
                        return "recording-metrics";
                    }
                    if ("hashCode".equals(name)) {
                        return System.identityHashCode(proxy);
                    }
                    if ("equals".equals(name)) {
                        return proxy == args[0];
                    }
                    StringBuilder key = new StringBuilder(name);
                    if (args != null) {
                        for (Object arg : args) {
                            key.append(':').append(arg);
                        }
                    }
                    calls.merge(key.toString(), 1, Integer::sum);
                    return null;
                });
    }

    /** 已付款待发货的二手订单（买家视角的交易事实）：CREATED → RESERVED → PAID。 */
    private SecondhandOrder paidTrade(String orderNo) {
        SecondhandOrder open = openTrade(orderNo);
        SecondhandOrder reserved = open.reserve(TradeOrderState.CREATED, open.version(), time.now());
        SecondhandOrder paid = reserved.confirmPayment(new SecondhandOrder.PaymentConfirmation(PublicId.random(),
                PRICE, payerAccount, holdingAccount, time.now()),
                Supervision.bySystem(systemOperator, "test-payment", "AP-TEST", time.now()),
                TradeOrderState.RESERVED, reserved.version());
        secondhandOrders.put(paid);
        return paid;
    }

    private SecondhandOrder openTrade(String orderNo) {
        return SecondhandOrder.open(new SecondhandOrder.NewOrder(PublicId.random(), TENANT, orderNo,
                PublicId.random(), sellerId, buyerId, "二手 iPad Air", PRICE, T0, "东区宿舍 12 栋", "当面验货"));
    }

    private PlaceErrandOrder placeFor(PublicId sourceOrderId) {
        return placeFor(sourceOrderId, FEE, null, null);
    }

    private PlaceErrandOrder placeFor(PublicId sourceOrderId, Money fee, Long minFeeMinor, Long maxFeeMinor) {
        return new PlaceErrandOrder(TENANT, campusId, 1, 800, T0.minus(Duration.ofHours(1)),
                T0.plus(Duration.ofHours(6)), "东区宿舍 12 栋", "西区宿舍 5 栋", "DIGITAL", "二手 iPad Air",
                null, fee, POLICY, "t", minFeeMinor, maxFeeMinor, null,
                ErrandOrder.ErrandSource.SECONDHAND_ORDER, sourceOrderId);
    }

    private ErrandOrder paid(ErrandOrder order) {
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, order.orderId(), TENANT, order.fee(), payerAccount, holdingAccount,
                time.now());
        return service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, order.orderId(), paymentId,
                order.fee(), "payment-" + (++sequence), "t"));
    }

    private ErrandOrder.LocationConsent consent() {
        Instant at = time.now();
        return new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", at, 30.6586D, 104.0634D, 20, at);
    }

    private IdempotencyKey key(String scope) {
        return IdempotencyKey.of(String.format("%s-%06d", scope, ++sequence));
    }

    private ActiveTenant tenant(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    }

    private ActiveTenant adminTenant() {
        return new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }

    // ------------------------------------------------------------------ V171 合票代收

    private final Map<PublicId, SecondhandFeeSnapshot> snapshots = new LinkedHashMap<>();
    private final SecondhandFeeSnapshotRepository snapshotRepo = new SecondhandFeeSnapshotRepository() {
        @Override
        public boolean insert(SecondhandFeeSnapshot snapshot) {
            return snapshots.put(snapshot.orderId(), snapshot) == null;
        }

        @Override
        public java.util.Optional<SecondhandFeeSnapshot> find(long tenantId, PublicId orderId) {
            return java.util.Optional.ofNullable(snapshots.get(orderId));
        }

        @Override
        public boolean update(SecondhandFeeSnapshot snapshot) {
            snapshots.put(snapshot.orderId(), snapshot);
            return true;
        }

        @Override
        public CursorPage<SecondhandFeeSnapshot> listForAdmin(long tenantId, PublicId cursor, int limit) {
            throw new UnsupportedOperationException("对账列表不在本用例范围");
        }

        @Override
        public long sumPlatformRevenueMinor(long tenantId) {
            return 0L;
        }
    };

    {
        service.setSecondhandFeeSnapshots(snapshotRepo);
    }

    /** 买家承担：冻结的运费进快照（货款 300 + 佣金 3 + 运费 15 = 买家实付 318）。 */
    private void freezeErrandFee(SecondhandOrder trade, long errandFeeMinor) {
        freezeErrandFee(trade, errandFeeMinor, null);
    }

    private void freezeErrandFee(SecondhandOrder trade, long errandFeeMinor, Integer pricingRevision) {
        long item = PRICE.minor();
        long commission = 300L;
        SecondhandFeeBreakdown breakdown = new SecondhandFeeBreakdown(Money.ofCnyMinor(item),
                Money.ZERO_CNY, Money.ofCnyMinor(commission),
                Money.ofCnyMinor(item + errandFeeMinor), Money.ofCnyMinor(item - commission),
                Money.ofCnyMinor(commission), Money.ofCnyMinor(errandFeeMinor));
        snapshotRepo.insert(SecondhandFeeSnapshot.of(TENANT, trade.orderId(), breakdown, T0, pricingRevision));
    }

    @Test
    @DisplayName("买家承担：运费已随商品款收进担保户 → 跑腿单直接落 PAID（钱在、归属已定，骑手才看得见这一单）")
    void buyerPaidFeeIsCollectedWithSourceOrder() {
        SecondhandOrder trade = paidTrade("SH-9");
        freezeErrandFee(trade, FEE.minor(), 7);
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("covered"));

        assertThat(placed.orderState()).isEqualTo(ErrandOrderState.PAID);
        assertThat(placed.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(placed.coveredBySource()).isTrue();
        assertThat(placed.paidAmount()).as("代收金额 = 冻结运费，不多不少").isEqualTo(FEE);
        assertThat(placed.funds().payerAccountId()).as("付款账户取来源单的买家").isEqualTo(payerAccount);
        assertThat(placed.funds().holdingAccountId()).as("钱在来源单的担保持有账户里").isEqualTo(holdingAccount);
        assertThat(placed.paidAt()).isNotNull();
        assertThat(recordComponentValue(placed.source(), "pricingRevision"))
                .as("买家合票复用商品订单创建时冻结的价目 revision")
                .isEqualTo(7);
    }

    @Test
    @DisplayName("二手合票运费按来源订单已收快照核验，不受后来普通跑腿起送价上调影响")
    void coveredSecondhandFeeUsesPaidSnapshotBeyondCurrentOrdinaryMinimum() {
        SecondhandOrder trade = paidTrade("SH-9-high-minimum");
        freezeErrandFee(trade, FEE.minor());

        ErrandOrder placed = service.placeOrder(
                placeFor(trade.orderId(), FEE, 2_000L, ErrandApplicationService.MAX_FEE_MINOR),
                seller, key("covered-high-minimum"));

        assertThat(placed.fee()).isEqualTo(FEE);
        assertThat(placed.coveredBySource()).isTrue();
        assertThat(placed.paidAmount()).isEqualTo(FEE);
        assertThat(placed.orderState()).isEqualTo(ErrandOrderState.PAID);
    }

    @Test
    @DisplayName("二手卖家包邮垫付按可信重量档价核验，不受普通跑腿起送价约束")
    void sellerAdvanceUsesCurrentWeightTierBeyondCurrentOrdinaryMinimum() {
        SecondhandOrder trade = paidTrade("SH-14-low-tier");
        service.setSellerAdvancePolicy(sellerAdvanceAtDefaultTier());

        ErrandOrder placed = service.placeOrder(
                placeFor(trade.orderId(), Money.ofCnyMinor(500L), 2_000L,
                        ErrandApplicationService.MAX_FEE_MINOR),
                seller, key("advance-low-tier"));

        assertThat(placed.fee()).isEqualTo(Money.ofCnyMinor(500L));
        assertThat(placed.sellerAdvance()).isTrue();
        assertThat(placed.orderState()).isEqualTo(ErrandOrderState.PAID);
        assertThat(placed.funds().payerAccountId()).isNull();
        assertThat(placed.funds().holdingAccountId()).isNull();
        assertThat(recordComponentValue(placed.source(), "pricingRevision"))
                .as("垫付来源订单必须固化实际取价时读到的价目 revision")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("卖家垫付已取货后取消：保留原单回放，新键不能再垫付第二趟")
    void sellerAdvancePickedUpCancellationCannotSpawnAnotherErrand() {
        SecondhandOrder trade = paidTrade("SH-advance-picked-retry");
        service.setSellerAdvancePolicy(sellerAdvanceAtDefaultTier());
        Money fee = Money.ofCnyMinor(500L);
        IdempotencyKey placementKey = key("advance-picked-original");
        ErrandOrder first = service.placeOrder(placeFor(trade.orderId(), fee, null, null), seller, placementKey);
        assertThat(first.sellerAdvance()).isTrue();
        ErrandOrder picked = pickUpSourceErrand(first);
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, picked.orderId(),
                ErrandCloseKind.ADMIN_CANCEL, "AP-ADVANCE-PICKED-RETRY", "取货后终止", "t"), adminTenant());

        assertThat(service.placeOrder(placeFor(trade.orderId(), fee, null, null), seller, placementKey).orderId())
                .isEqualTo(cancelled.orderId());
        assertDenied(() -> service.placeOrder(placeFor(trade.orderId(), fee, null, null), seller,
                key("advance-picked-new")), ErrorCode.CONFLICT);
        assertThat(orders.all()).hasSize(1);
        assertThat(settlements.submissions()).hasSize(1);
        assertThat(settlements.submissions().getFirst().businessEventId()).endsWith(":RIDER_COMPENSATION");
    }

    @Test
    @DisplayName("卖家垫付取货前取消后，旧报价被拒，确认当前价才可替换且固化新revision")
    void unpickedSellerAdvanceReplacementRequiresCurrentPrice() {
        SecondhandOrder trade = paidTrade("SH-advance-unpicked-replace");
        var currentPricing = new java.util.concurrent.atomic.AtomicReference<>(
                new SecondhandErrandPricingRepository.Stored(SecondhandErrandPricing.DEFAULTS, 1, T0, systemOperator));
        service.setSellerAdvancePolicy(sellerAdvanceWithPricing(currentPricing::get));
        ErrandOrder first = service.placeOrder(placeFor(trade.orderId(), Money.ofCnyMinor(500L), null, null),
                seller, key("advance-unpicked-original"));
        service.cancel(new CancelErrand(TENANT, first.orderId(), ErrandCloseKind.USER_CANCEL, null,
                "取货前重新约配送", "t"), seller);
        var repriced = new SecondhandErrandPricing(List.of(new SecondhandErrandPricing.WeightPriceTier(
                1, 3000, Money.ofCnyMinor(800L))), true, SecondhandErrandPricing.FeeBearer.SELLER);
        currentPricing.set(new SecondhandErrandPricingRepository.Stored(repriced, 2, T0.plusSeconds(60), systemOperator));

        assertDenied(() -> service.placeOrder(placeFor(trade.orderId(), Money.ofCnyMinor(500L), null, null),
                seller, key("advance-unpicked-stale")), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH);
        assertThat(orders.all()).hasSize(1);
        ErrandOrder replacement = service.placeOrder(placeFor(trade.orderId(), Money.ofCnyMinor(800L), null, null),
                seller, key("advance-unpicked-confirmed"));
        assertThat(replacement.sellerAdvance()).isTrue();
        assertThat(replacement.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(replacement.fee()).isEqualTo(Money.ofCnyMinor(800L));
        assertThat(recordComponentValue(replacement.source(), "pricingRevision")).isEqualTo(2);
        assertThat(first.fee()).isEqualTo(Money.ofCnyMinor(500L));
        assertThat(recordComponentValue(first.source(), "pricingRevision")).isEqualTo(1);
        assertThat(replacement.funds().payerAccountId()).isNull();
        assertThat(replacement.funds().holdingAccountId()).isNull();
        assertThat(settlements.submissions()).isEmpty();
    }

    private static Object recordComponentValue(Object record, String name) {
        try {
            var component = Arrays.stream(record.getClass().getRecordComponents())
                    .filter(candidate -> candidate.getName().equals(name))
                    .findFirst().orElse(null);
            return component == null ? null : component.getAccessor().invoke(record);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("record component could not be read: " + name, ex);
        }
    }

    private SecondhandSellerAdvancePolicy sellerAdvanceAtDefaultTier() {
        return sellerAdvanceWithPricing(() -> new SecondhandErrandPricingRepository.Stored(
                SecondhandErrandPricing.DEFAULTS, 1, T0, systemOperator));
    }

    private SecondhandSellerAdvancePolicy sellerAdvanceWithPricing(
            java.util.function.Supplier<SecondhandErrandPricingRepository.Stored> currentPricing) {
        SecondhandErrandPricingRepository pricingRepository = new SecondhandErrandPricingRepository() {
            @Override
            public java.util.Optional<Stored> find(long tenantId) {
                return java.util.Optional.of(currentPricing.get());
            }

            @Override
            public void upsert(long tenantId, Stored stored) {
                throw new UnsupportedOperationException("只读测试价目");
            }
        };
        SecondhandListingErrandBearerRepository bearerRepository = new SecondhandListingErrandBearerRepository() {
            @Override
            public java.util.Optional<SecondhandErrandPricing.FeeBearer> find(long tenantId, PublicId listingId) {
                return java.util.Optional.of(SecondhandErrandPricing.FeeBearer.SELLER);
            }

            @Override
            public void save(long tenantId, PublicId listingId, SecondhandErrandPricing.FeeBearer bearer,
                             Instant at) {
                throw new UnsupportedOperationException("只读测试承担方");
            }
        };
        SecondhandErrandPricingService pricing = new SecondhandErrandPricingService(pricingRepository,
                TimeProvider.fixed(T0));
        return new SecondhandSellerAdvancePolicy((tenantId, listingId) -> 2_500,
                bearerRepository, pricing);
    }

    @Test
    @DisplayName("代收之后骑手能接单：这才是 V171 要解开的死结（此前 UNPAID 永远抢不到）")
    void coveredOrderCanBeAcceptedByRider() {
        SecondhandOrder trade = paidTrade("SH-10");
        freezeErrandFee(trade, FEE.minor());
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("covered-accept"));

        riders.decide(riderId, RiderEligibility.Decision.ELIGIBLE);
        ErrandOrder accepted = service.accept(new AcceptErrand(TENANT, placed.orderId(), consent(), "t"), rider);

        assertThat(accepted.orderState()).isEqualTo(ErrandOrderState.ACCEPTED);
        assertThat(accepted.riderId()).isEqualTo(riderId);
    }

    @Test
    @DisplayName("呼叫的运费与冻结运费不一致 → 拒（冻结的那张票才是实收事实，不能拿错价位来平账）")
    void mismatchedFeeIsRejected() {
        SecondhandOrder trade = paidTrade("SH-11");
        freezeErrandFee(trade, FEE.minor());
        // 冻结 15 元，本次喊 20 元
        PlaceErrandOrder wrong = new PlaceErrandOrder(TENANT, campusId, 1, 800, T0.minus(Duration.ofHours(1)),
                T0.plus(Duration.ofHours(6)), "东区宿舍 12 栋", "西区宿舍 5 栋", "DIGITAL", "二手 iPad Air",
                null, Money.ofCnyMinor(2_000L), POLICY, "t", null, null, null,
                ErrandOrder.ErrandSource.SECONDHAND_ORDER, trade.orderId());
        assertDenied(() -> service.placeOrder(wrong, seller, key("mismatch")),
                ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH);
        assertThat(orders.all()).isEmpty();
    }

    @Test
    @DisplayName("卖家包邮（冻结运费为 0）→ 不代收，本单照旧自己收钱（UNPAID）")
    void sellerBorneListingHasNoCoverage() {
        SecondhandOrder trade = paidTrade("SH-12");
        freezeErrandFee(trade, 0L);
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("seller-borne"));

        assertThat(placed.orderState()).isEqualTo(ErrandOrderState.UNPAID);
        assertThat(placed.coveredBySource()).isFalse();
    }

    @Test
    @DisplayName("代收的单中止不派生退款：钱属于商品单那张票，两边都退一次就是同一个 5 元退两次")
    void coveredOrderDoesNotRefundOnItsOwn() {
        SecondhandOrder trade = paidTrade("SH-13");
        freezeErrandFee(trade, FEE.minor());
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("covered-cancel"));

        assertThat(placed.abortsIntoRefund()).isFalse();
        assertDenied(() -> placed.refundCommand(PublicId.random(), FEE, T0, "t"),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, placed.orderId(),
                ErrandCloseKind.USER_CANCEL, null, "不想送了", "t"), seller);
        assertThat(cancelled.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(cancelled.paymentState()).as("钱仍在担保户，不动").isEqualTo(PaymentState.PAID);
        assertThat(cancelled.coveredBySource()).isTrue();
    }



    @Test
    @DisplayName("卖家包邮：平台垫付后本单即为「已付」——但没有任何付款账户，因为没人真的付过钱")
    void sellerAdvanceMarksPaidWithoutAnyPayer() {
        SecondhandOrder trade = paidTrade("SH-14");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("advance-unpaid"));
        assertThat(placed.orderState()).isEqualTo(ErrandOrderState.UNPAID);

        ErrandOrder advanced = placed.advanceForSeller(FEE,
                Supervision.bySystem(systemOperator, "卖家包邮·平台垫付", "ADVANCED-BY-PLATFORM:SH-14", T0),
                placed.orderState(), placed.version());

        assertThat(advanced.orderState()).isEqualTo(ErrandOrderState.PAID);
        assertThat(advanced.sellerAdvance()).isTrue();
        assertThat(advanced.coveredBySource()).isFalse();
        assertThat(advanced.funds().payerAccountId()).as("没有人付过钱，就不能写付款账户").isNull();
        assertThat(advanced.funds().holdingAccountId()).isNull();
        assertThat(advanced.paidAmount()).isEqualTo(FEE);
        // 垫付单同样不拥有退款权：钱是平台出的，退款只在商品订单那一侧发生
        assertThat(advanced.abortsIntoRefund()).isFalse();
        assertDenied(() -> advanced.refundCommand(PublicId.random(), FEE, T0, "t"),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("平台垫付单已取货后管理员终止：骑手同样拿 50% 补偿，钱从垫付池出、不找卖家追")
    void sellerAdvancePickedUpTerminationCompensatesRider() {
        SecondhandOrder trade = paidTrade("SH-14b");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("advance-picked"));
        ErrandOrder advanced = placed.advanceForSeller(FEE,
                Supervision.bySystem(systemOperator, "卖家包邮·平台垫付", "ADVANCED-BY-PLATFORM:SH-14b", T0),
                placed.orderState(), placed.version());
        // 生产路径里 advanceForSeller 与 insert 在同一个下单事务内；夹具先落了 UNPAID 版本，这里补写垫付版本。
        orders.put(advanced);
        riders.decide(riderId, RiderEligibility.Decision.ELIGIBLE);
        ErrandOrder accepted = service.accept(new AcceptErrand(TENANT, advanced.orderId(), consent(), "t"), rider);
        var action = com.feige.v2.commerce.application.ErrandFundsPreview.Action.ORDER_FORCE_CANCEL;
        assertThat(service.previewFunds(accepted, action, null, adminTenant()).legs()).isEmpty();
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-advance-pickup-" + mediaId.value());
        evidenceService.submit(new com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission(
                TENANT, accepted.orderId(), com.feige.v2.commerce.domain.errand.ErrandEvidenceStage.PICKUP,
                List.of(mediaId), time.now(), "t"), rider, key("evidence-advance-pickup"));
        ErrandOrder picked = service.markPickedUp(new com.feige.v2.commerce.application.ErrandApplicationService
                .RecordPickup(TENANT, accepted.orderId(), "oss://evidence/pickup.jpg", "已取货", "t"), rider);

        var quote = service.previewFunds(picked, action, null, adminTenant());
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, picked.orderId(),
                ErrandCloseKind.ADMIN_CANCEL, "AP-ADVANCE-CANCEL-1", "平台裁定终止垫付单", "t"), adminTenant());

        assertThat(cancelled.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(cancelled.fulfillment().closeKind()).isEqualTo(ErrandCloseKind.ADMIN_CANCEL);
        assertThat(settlements.submissions()).as("垫付单不派生退款，只有一笔骑手补偿").hasSize(1);
        var compensation = settlements.submissions().get(0);
        assertThat(quote.legs()).hasSize(1);
        assertThat(quote.legs().getFirst().amount()).isEqualTo(compensation.amount());
        assertThat(quote.legs().getFirst().eventId()).isEqualTo(compensation.businessEventId());
        assertThat(compensation.kind()).isEqualTo(SettlementKind.RIDER_EARNING);
        assertThat(compensation.amount()).isEqualTo(Money.ofCnyMinor(727L));
    }

    @Test
    @DisplayName("垫付金额必须等于本单应收，且不得重复登记")
    void advanceAmountMustMatchAndCannotRepeat() {
        SecondhandOrder trade = paidTrade("SH-15");
        ErrandOrder placed = service.placeOrder(placeFor(trade.orderId()), seller, key("advance-rules"));
        Supervision system = Supervision.bySystem(systemOperator, "垫付", "ADV:1", T0);

        assertDenied(() -> placed.advanceForSeller(Money.ofCnyMinor(2_000L), system,
                placed.orderState(), placed.version()), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH);

        ErrandOrder advanced = placed.advanceForSeller(FEE, system, placed.orderState(), placed.version());
        assertDenied(() -> advanced.advanceForSeller(FEE, system, advanced.orderState(), advanced.version()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
    }


}

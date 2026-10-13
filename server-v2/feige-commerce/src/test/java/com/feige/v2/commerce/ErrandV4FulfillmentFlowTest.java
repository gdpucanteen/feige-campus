package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.AcceptErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminComplete;
import com.feige.v2.commerce.application.ErrandApplicationService.OpenDispute;
import com.feige.v2.commerce.application.ErrandApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.ErrandApplicationService.PlaceErrandOrder;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordDelivery;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordPickup;
import com.feige.v2.commerce.application.ErrandApplicationService.ResolveDispute;
import com.feige.v2.commerce.application.ErrandApplicationService.ScanQuery;
import com.feige.v2.commerce.application.ErrandApplicationService.TimeoutKind;
import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCompletionMethod;
import com.feige.v2.commerce.domain.errand.ErrandDisputeStatus;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandReceiptCodeRepository.ReceiptCode;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.money.SettlementCommand.SettlementKind;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 跑腿履约 V4 端到端流程（应用服务层，断言状态机行为而不是 HTTP）：
 * 定位同意门槛 → 阶段证据门禁 → 送达生成收货码 → 错误码计数与锁定 → 三种完成方式（事实不可变）
 * → 异议阻断自动完结 → 售后期争议还原完成态。
 *
 * <p>与 {@code ErrandSettlementIdempotencyTest}（结算幂等）互补：这里盯的是履约事实链本身——
 * 每一步"被拒"都要留下明确的领域错误码而不是静默通过。
 */
@DisplayName("跑腿履约 V4 流程：同意→证据→收货码→三种完成→异议→售后")
class ErrandV4FulfillmentFlowTest {

    private static final long TENANT = 55L;
    private static final Instant T0 = Instant.parse("2026-09-20T08:00:00Z");
    private static final Money FEE = Money.ofCnyMinor(1_500L);
    /** 证据两阶段各 REQUIRED 1 张、收货码错误上限 5、自动完结 48h、售后期 7 天。 */
    private static final ErrandFulfillmentPolicy V4_POLICY = new ErrandFulfillmentPolicy(1,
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
    private final CommerceFakes.EvidenceMedia media = new CommerceFakes.EvidenceMedia();
    private final CommerceFakes.ErrandEvidence evidence = new CommerceFakes.ErrandEvidence();
    private final CommerceFakes.ErrandLocations locations = new CommerceFakes.ErrandLocations();
    private final CommerceFakes.ErrandReceiptCodes receiptCodeStore = new CommerceFakes.ErrandReceiptCodes();
    private final CommerceFakes.ErrandDisputes disputes = new CommerceFakes.ErrandDisputes();
    private final CommerceFakes.ErrandPhoneWindows phoneWindows = new CommerceFakes.ErrandPhoneWindows();
    private final CommerceFakes.ReceiptCodes codec = new CommerceFakes.ReceiptCodes("4321");
    private final CommerceFakes.DisplayCipher displayCipher = new CommerceFakes.DisplayCipher();

    private final PublicId publisherId = PublicId.random();
    private final PublicId riderId = PublicId.random();
    private final PublicId campusId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();
    private final PublicId systemOperator = PublicId.random();
    private int sequence;

    private final CommercePolicy policy = new CommercePolicy(Duration.ofMinutes(15), Duration.ofMinutes(30),
            Duration.ofDays(3), Duration.ofHours(2), Duration.ofDays(1), Duration.ofDays(2), 200, 300, 100,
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
            phoneWindows, new CommerceFakes.RiderProfiles());

    private final ActiveTenant publisher = tenant(publisherId, ActorRole.STUDENT);
    private final ActiveTenant rider = tenant(riderId, ActorRole.STUDENT);
    private final ActiveTenant admin = tenant(PublicId.random(), ActorRole.SCHOOL_ADMIN);

    @Test
    @DisplayName("未同意定位不能接单（ERRAND_LOCATION_CONSENT_REQUIRED）；同意 + 首点后接单成功并落轨迹")
    void locationConsentIsAGateForAcceptance() {
        ErrandOrder paid = paid(placed());
        riders.decide(riderId, com.feige.v2.commerce.domain.errand.RiderEligibility.Decision.ELIGIBLE);

        assertDenied(() -> service.accept(new AcceptErrand(TENANT, paid.orderId(), null, "t"), rider),
                ErrorCode.ERRAND_LOCATION_CONSENT_REQUIRED);
        assertThat(orders.findById(paid.orderId()).orElseThrow().riderId()).isNull();

        // "同意但缺首点"在 LocationConsent 构造期就被拒绝（capturedAt 非空是记录不变量）：
        // 没有首点的同意根本造不出来，领域错误码留作双保险。

        ErrandOrder accepted = service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider);
        assertThat(accepted.orderState()).isEqualTo(ErrandOrderState.ACCEPTED);
        // 接单事务内同意 + 首点落轨迹（一个订单一条），摘要只有参与方与管理员可见
        assertThat(locations.find(TENANT, paid.orderId())).isPresent();
        var summary = locationService.summary(TENANT, paid.orderId(), publisher);
        assertThat(summary.consented()).isTrue();
        assertThat(summary.displayLatitude()).isEqualTo(30.659D);
    }

    @Test
    @DisplayName("REQUIRED 证据缺张被拒（ERRAND_EVIDENCE_POLICY_VIOLATED），提交合格证据后送达成功并生成收货码")
    void deliveryEvidenceGateAndReceiptCodeGeneration() {
        ErrandOrder accepted = accept(paid(placed()));

        // 取货缺证据：直接被拒
        assertDenied(() -> service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "ref-1", null, "t"),
                rider), ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED);
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.PICKUP);
        ErrandOrder pickedUp = service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "ref-1",
                null, "t"), rider);
        assertThat(pickedUp.orderState()).isEqualTo(ErrandOrderState.PICKED_UP);

        // 送达缺证据：被拒且不产生收货码/截止时间
        assertDenied(() -> service.markDelivered(new RecordDelivery(TENANT, accepted.orderId(), "ref-2", null,
                "t"), rider), ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED);
        assertThat(receiptCodeStore.find(TENANT, accepted.orderId())).isEmpty();

        // 跨订单复用媒体也是造假信号：其他订单引用过的媒体不能再次登记
        ErrandOrder other = paid(placed());
        ErrandOrder otherAccepted = accept(other);
        submitStageEvidence(otherAccepted.orderId(), ErrandEvidenceStage.PICKUP);
        service.markPickedUp(new RecordPickup(TENANT, otherAccepted.orderId(), "other-ref", null, "t"), rider);
        // 取第一单已登记的取货媒体（同一骑手、同一租户）拿到第二单去复用
        PublicId reused = evidence
                .findByOrder(TENANT, accepted.orderId(), ErrandEvidenceStage.PICKUP).stream().findFirst()
                .map(com.feige.v2.commerce.domain.errand.ErrandEvidence::mediaId)
                .orElseThrow();
        assertDenied(() -> evidenceService.submit(new EvidenceSubmission(TENANT, otherAccepted.orderId(),
                ErrandEvidenceStage.DELIVERY, List.of(reused), time.now(), "t"), rider,
                key("evidence-reuse")), ErrorCode.ERRAND_EVIDENCE_NOT_OWNED);

        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.DELIVERY);
        ErrandOrder delivered = service.markDelivered(new RecordDelivery(TENANT, accepted.orderId(), "ref-2",
                null, "t"), rider);
        assertThat(delivered.orderState()).isEqualTo(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);
        // 送达即生成收货码（哈希 + 展示密文），实时定位停止；发布者可看，骑手/管理员端点不解密
        ReceiptCode code = receiptCodeStore.find(TENANT, accepted.orderId()).orElseThrow();
        assertThat(codec.matches("4321", code.hash())).isTrue();
        assertThat(code.attempts()).isZero();
        assertThat(displayCipher.decrypt(accepted.orderId(), code.displayCiphertext())).contains("4321");
        assertThat(receiptCodeService.viewForPublisher(TENANT, accepted.orderId(), publisher)).contains("4321");
        assertDenied(() -> receiptCodeService.viewForPublisher(TENANT, accepted.orderId(), rider),
                ErrorCode.ACCESS_DENIED);
        assertThat(locations.find(TENANT, accepted.orderId()).orElseThrow().status().name()).isEqualTo("STOPPED");
    }

    @Test
    @DisplayName("错误码计数与锁定：错满 5 次锁定（正确码也被拒），重生成后用新码完成")
    void wrongCodeAttemptsCountAndLock() {
        ErrandOrder delivered = delivered();

        for (int attempt = 1; attempt <= 4; attempt++) {
            var verification = receiptCodeService.verify(TENANT, delivered.orderId(), "000" + attempt,
                    riderId, key("wrong-" + attempt));
            assertThat(verification.outcome())
                    .isEqualTo(ErrandReceiptCodeService.Verification.Outcome.INVALID);
            assertThat(verification.remainingAttempts()).isEqualTo(5 - attempt);
        }
        // 第 5 次错误：达到快照上限 → 锁定 30 分钟
        var locked = receiptCodeService.verify(TENANT, delivered.orderId(), "0000", riderId,
                key("wrong-5"));
        assertThat(locked.outcome()).isEqualTo(ErrandReceiptCodeService.Verification.Outcome.LOCKED);
        // 锁定期内正确码也被拒：完成入口拿到的只能是锁定错误
        assertDenied(() -> service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", rider,
                key("complete-locked"), "t"), ErrorCode.ERRAND_RECEIPT_CODE_LOCKED);
        assertThat(orders.findById(delivered.orderId()).orElseThrow().orderState())
                .isEqualTo(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);

        // 用户重生成（冷却 2 分钟后）：计数清零、锁定解除；同一订单只此一条事实行
        time.advance(Duration.ofMinutes(3));
        String regenerated = receiptCodeService.regenerateForPublisher(TENANT, delivered.orderId(), publisher,
                key("regenerate"));
        assertThat(regenerated).isEqualTo("4321");
        ReceiptCode reset = receiptCodeStore.find(TENANT, delivered.orderId()).orElseThrow();
        assertThat(reset.attempts()).isZero();
        assertThat(reset.lockedUntil()).isNull();
        assertThat(reset.resetCount()).isEqualTo(1);

        ErrandApplicationService.CompletionResult result = service.finishReceiptCodeCompletion(TENANT,
                delivered.orderId(), "4321", rider, key("complete-after-reset"), "t");
        assertThat(result.order().orderState()).isEqualTo(ErrandOrderState.COMPLETED_MANUAL);
        assertThat(result.submission().outcome()).isEqualTo(Outcome.ACCEPTED);
    }

    @Test
    @DisplayName("正确码完成：COMPLETED_MANUAL + 不可变完成事实 + 结算 REQUESTED；重复完成被拒且不产生第二条命令")
    void receiptCodeCompletionWritesImmutableFact() {
        ErrandOrder delivered = delivered();

        ErrandApplicationService.CompletionResult result = service.finishReceiptCodeCompletion(TENANT,
                delivered.orderId(), "4321", rider, key("complete-1"), "t");

        ErrandOrder completed = result.order();
        assertThat(completed.orderState()).isEqualTo(ErrandOrderState.COMPLETED_MANUAL);
        assertThat(completed.completion()).isNotNull();
        assertThat(completed.completion().method()).isEqualTo(ErrandCompletionMethod.RIDER_RECEIPT_CODE);
        assertThat(completed.completion().operatorKind()).isEqualTo("RIDER");
        assertThat(completed.completion().orderVersion()).isEqualTo(delivered.version() + 1);
        assertThat(completed.settlementState()).isEqualTo(SettlementState.SETTLEMENT_REQUESTED);
        assertThat(completed.riderEarning()).isEqualTo(Money.ofCnyMinor(1_455L));
        // 手机号展示窗口在完成事务内落库（按快照 30 分钟）
        assertThat(phoneWindows.find(TENANT, completed.orderId())).isPresent();

        // 结算命令恰好一条（幂等键 <orderId>:RIDER_EARNING），SETTLEMENT_REQUESTED 事件一次
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING).get(0).businessEventId())
                .isEqualTo(completed.orderId().value() + ":RIDER_EARNING");
        assertThat(events.countOf(com.feige.v2.contracts.event.EventKind.SETTLEMENT_REQUESTED)).isEqualTo(1);

        // 应用层重放（新幂等键）：订单已完成 → 只重放同一条命令（DUPLICATE），不新增
        ErrandApplicationService.CompletionResult replay = service.finishReceiptCodeCompletion(TENANT,
                completed.orderId(), "4321", rider, key("complete-2"), "t");
        assertThat(replay.submission().outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(replay.submission().command().businessEventId())
                .isEqualTo(completed.orderId().value() + ":RIDER_EARNING");
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);

        // 聚合层重复完成：终态上的完成迁移一律拒绝（完成事实不可改写）
        Throwable denied = catchThrowable(() -> completed.completeByReceiptCode(
                com.feige.v2.commerce.domain.support.Supervision.byParty(riderId, ActorRole.STUDENT, "再完成一次",
                        time.now()), true, Money.ofCnyMinor(1_455L), "summary",
                completed.orderState(), completed.version()));
        assertThat(denied).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) denied).errorCode()).isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("用户异议打开 → DISPUTED 且自动完结被阻断；裁决后回到待确认（截止时间不变）")
    void userDisputeBlocksAutoCompletionUntilResolved() {
        ErrandOrder delivered = delivered();
        Instant deadlineBefore = delivered.autoCompleteDeadlineAt();

        ErrandOrder disputed = service.openDispute(new OpenDispute(TENANT, delivered.orderId(), "NOT_DELIVERED",
                "没收到货", "t"), publisher);
        assertThat(disputed.orderState()).isEqualTo(ErrandOrderState.DISPUTED);
        assertThat(disputed.dispute().status()).isEqualTo(ErrandDisputeStatus.OPEN);
        // 重复提交拒绝：一次打开，等裁决（用契约登记在册的 ERRAND_DISPUTE_ALREADY_OPEN 而不是泛化 CONFLICT，
        // 见 P2-38——否则契约承诺的码永不出现、前端专属文案成死分支）
        assertDenied(() -> service.openDispute(new OpenDispute(TENANT, delivered.orderId(), "NOT_DELIVERED",
                "再提一次", "t"), publisher), ErrorCode.ERRAND_DISPUTE_ALREADY_OPEN);

        // 到期扫描不再把异议单当作可自动完结对象：状态过滤 + 资格重估双保险
        time.advance(Duration.ofHours(49));
        assertThat(service.dueTimeouts(TimeoutKind.CONFIRMATION_TIMEOUT, new ScanQuery(null, 10)).items())
                .isEmpty();
        assertThat(service.applyTimeout(new ErrandApplicationService.TimeoutTask(delivered.orderId(), TENANT,
                TimeoutKind.CONFIRMATION_TIMEOUT, deadlineBefore), "t")).isEmpty();
        assertThat(orders.findById(delivered.orderId()).orElseThrow().orderState())
                .isEqualTo(ErrandOrderState.DISPUTED);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).isEmpty();

        // 管理员裁决驳回用户 → 回到待确认，自动完结截止时间保持不变
        ErrandOrder resolved = service.resolveDispute(new ResolveDispute(TENANT, delivered.orderId(), false,
                "骑手已提供送达证据", "AP-DISPUTE-1", "客服裁决", "t"), admin);
        assertThat(resolved.orderState()).isEqualTo(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);
        assertThat(resolved.autoCompleteDeadlineAt()).isEqualTo(deadlineBefore);
        assertThat(resolved.dispute().status()).isEqualTo(ErrandDisputeStatus.REJECTED);

        // 裁决后到期即自动完结（不再有阻断事实）
        ErrandOrder completed = service.applyTimeout(new ErrandApplicationService.TimeoutTask(
                delivered.orderId(), TENANT, TimeoutKind.CONFIRMATION_TIMEOUT, deadlineBefore), "t")
                .orElseThrow();
        assertThat(completed.orderState()).isEqualTo(ErrandOrderState.COMPLETED_AUTO);
        assertThat(completed.blockReason()).isEqualTo(ErrandAutoCompletionBlockReason.NONE);
    }

    @Test
    @DisplayName("到期无阻断自动完结 → COMPLETED_AUTO；售后期争议不改写完成事实，裁决后还原 COMPLETED_AUTO")
    void postCompletionDisputeRestoresOriginalCompletion() {
        ErrandOrder delivered = delivered();

        // 到期自动完结
        time.advance(Duration.ofHours(49));
        ErrandOrder autoCompleted = service.applyTimeout(new ErrandApplicationService.TimeoutTask(
                delivered.orderId(), TENANT, TimeoutKind.CONFIRMATION_TIMEOUT,
                delivered.autoCompleteDeadlineAt()), "t").orElseThrow();
        assertThat(autoCompleted.orderState()).isEqualTo(ErrandOrderState.COMPLETED_AUTO);
        assertThat(autoCompleted.completion().method()).isEqualTo(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM);
        assertThat(autoCompleted.completion().jobId()).startsWith("auto-");
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);

        // 售后期（完成 + 7 天内）争议：只增争议事实，不改完成方式
        ErrandOrder postSale = service.openPostCompletionDispute(new OpenDispute(TENANT,
                autoCompleted.orderId(), "DAMAGED", "商品破损", "t"), publisher);
        assertThat(postSale.orderState()).isEqualTo(ErrandOrderState.POST_COMPLETION_DISPUTE);
        assertThat(postSale.completion().method()).isEqualTo(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);

        // 售后窗口外：拒绝普通争议（走客服/仲裁路径）
        time.advance(Duration.ofDays(8));
        assertDenied(() -> service.openPostCompletionDispute(new OpenDispute(TENANT, postSale.orderId(), "LATE",
                "窗口外争议", "t"), publisher), ErrorCode.ERRAND_POST_SALE_WINDOW_CLOSED);

        // 管理员裁决（支持用户）→ 还原到原完成态 COMPLETED_AUTO，完成事实原样
        ErrandOrder restored = service.resolvePostCompletionDispute(new ResolveDispute(TENANT,
                postSale.orderId(), true, "协商赔付 5 元", "AP-POST-1", "售后裁决", "t"), admin);
        assertThat(restored.orderState()).isEqualTo(ErrandOrderState.COMPLETED_AUTO);
        assertThat(restored.completion().method()).isEqualTo(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM);
        assertThat(restored.dispute().status()).isEqualTo(ErrandDisputeStatus.RESOLVED);
        assertThat(restored.settlementState()).isEqualTo(SettlementState.SETTLEMENT_REQUESTED);
    }

    @Test
    @DisplayName("管理员人工完结 → COMPLETED_ADMIN：capability 缺失被拒、审批引用必填、完成事实带 ADMIN")
    void adminManualCompletionRequiresCapabilityAndApproval() {
        ErrandOrder delivered = delivered();

        assertDenied(() -> service.adminComplete(new AdminComplete(TENANT, delivered.orderId(), false,
                "AP-A-1", "客服救援", "t"), admin), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> service.adminComplete(new AdminComplete(TENANT, delivered.orderId(), true, null,
                "客服救援", "t"), admin), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);
        // 非管理员调用：聚合直接拒绝
        assertDenied(() -> service.adminComplete(new AdminComplete(TENANT, delivered.orderId(), true,
                "AP-A-2", "骑手冒充", "t"), rider), ErrorCode.ACCESS_DENIED);

        ErrandApplicationService.CompletionResult result = service.adminComplete(new AdminComplete(TENANT,
                delivered.orderId(), true, "AP-A-3", "用户失联，客服人工完结", "t"), admin);
        assertThat(result.order().orderState()).isEqualTo(ErrandOrderState.COMPLETED_ADMIN);
        assertThat(result.order().completion().method()).isEqualTo(ErrandCompletionMethod.ADMIN_MANUAL);
        assertThat(result.order().completion().operatorKind()).isEqualTo("ADMIN");
        assertThat(result.order().settlementState()).isEqualTo(SettlementState.SETTLEMENT_REQUESTED);
        assertThat(result.submission().outcome()).isEqualTo(Outcome.ACCEPTED);
    }

    // ------------------------------------------------------------------ 夹具

    private ErrandOrder placed() {
        return service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, V4_POLICY, "t"), publisher, key("place"));
    }

    private ErrandOrder paid(ErrandOrder order) {
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, order.orderId(), TENANT, order.fee(), payerAccount, holdingAccount,
                time.now());
        ErrandOrder paidOrder = service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT,
                order.orderId(), paymentId, order.fee(), "payment-" + (++sequence), "t"));
        assertThat(paidOrder.paymentState()).isEqualTo(PaymentState.PAID);
        return paidOrder;
    }

    private ErrandOrder.LocationConsent consent() {
        Instant at = time.now();
        return new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", at, 30.6586D, 104.0634D, 20, at);
    }

    private ErrandOrder accept(ErrandOrder paid) {
        riders.decide(riderId, com.feige.v2.commerce.domain.errand.RiderEligibility.Decision.ELIGIBLE);
        return service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider);
    }

    /** 取货 + 送达（REQUIRED 证据各一张，媒体登记在骑手名下）→ 待确认单。 */
    private ErrandOrder delivered() {
        ErrandOrder accepted = accept(paid(placed()));
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.PICKUP);
        service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "ref-pickup", null, "t"), rider);
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.DELIVERY);
        return service.markDelivered(new RecordDelivery(TENANT, accepted.orderId(), "ref-delivery", null, "t"),
                rider);
    }

    private void submitStageEvidence(PublicId orderId, ErrandEvidenceStage stage) {
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-" + mediaId.value());
        evidenceService.submit(new EvidenceSubmission(TENANT, orderId, stage, List.of(mediaId), time.now(), "t"),
                rider, key("evidence-" + stage.name().toLowerCase()));
    }

    private IdempotencyKey key(String scope) {
        return IdempotencyKey.of(String.format("%s-%06d", scope, ++sequence));
    }

    private ActiveTenant tenant(PublicId actorId, ActorRole role) {
        return new ActiveTenant(actorId, TENANT, TENANT, role, 1L, Set.of());
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }

    // ------------------------------------------------------------------ 6.1 校园服务区域闸（accept 接线）

    /**
     * 后置注入的区域闸在接单入口生效：配置了区域但接单时刻不在任何开放时段 → VALIDATION_FAILED
     * （"当前时段不在校园服务范围内"）；注入 null 关闸 / 校园无配置 → 不拦。
     * 其余用例全部在"未注入"状态下通过，本身就是"未注入 = 不限制"的回归证明。
     */
    @Test
    @DisplayName("6.1 接单闸：注入后不在开放时段拒绝，无配置/关闸放行")
    void campusZoneGateWiresIntoAccept() {
        Map<String, com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow> zoneStore = new HashMap<>();
        com.feige.v2.commerce.port.ErrandCampusZoneRepository zoneRepo =
                new com.feige.v2.commerce.port.ErrandCampusZoneRepository() {
                    @Override
                    public boolean insert(com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow row) {
                        zoneStore.put(row.id().value(), row);
                        return true;
                    }

                    @Override
                    public boolean compareAndSet(
                            com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow next,
                            long expectRowVersion) {
                        return false;
                    }

                    @Override
                    public java.util.Optional<com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow>
                            find(long tenantId, PublicId id) {
                        return java.util.Optional.empty();
                    }

                    @Override
                    public List<com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow> findByCampus(
                            long tenantId, PublicId campus) {
                        return zoneStore.values().stream()
                                .filter(row -> row.tenantId() == tenantId && row.campusId().equals(campus))
                                .toList();
                    }

                    @Override
                    public CursorPage<com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow> page(
                            long tenantId, PublicId campus, String cursor, int limit) {
                        return new CursorPage<>(List.of(), null, false);
                    }
                };
        var zoneService = new ErrandCampusZoneService(zoneRepo, time, UnitOfWork.passthrough());

        // 开放窗口设在别处（22:00~次日 06:00 跨零点），T0（08:00）不在其中
        zoneService.upsert(TENANT, null, campusId, "夜班专区", 1320, 360, true, systemOperator);
        service.setCampusZoneService(zoneService);
        ErrandOrder paid = paid(placed());
        riders.decide(riderId, com.feige.v2.commerce.domain.errand.RiderEligibility.Decision.ELIGIBLE);
        Throwable rejected = catchThrowable(() -> service.accept(
                new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider));
        assertThat(rejected).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) rejected).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(rejected.getMessage()).contains("当前时段不在校园服务范围内");

        // 显式关闸（null）：同一单照常可接
        service.setCampusZoneService(null);
        ErrandOrder accepted = accept(paid);
        assertThat(accepted.orderState()).isEqualTo(ErrandOrderState.ACCEPTED);
    }
}

package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.commerce.application.ErrandFundsPreview.Action;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.AcceptErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminComplete;
import com.feige.v2.commerce.application.ErrandApplicationService.OpenDispute;
import com.feige.v2.commerce.application.ErrandApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.ErrandApplicationService.PlaceErrandOrder;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordDelivery;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordPickup;
import com.feige.v2.commerce.application.ErrandApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.ErrandApplicationService.ReleaseErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.ResolveDispute;
import com.feige.v2.commerce.application.ErrandApplicationService.SettlementReceipt;
import com.feige.v2.commerce.application.ErrandApplicationService.ScanQuery;
import com.feige.v2.commerce.application.ErrandApplicationService.TimeoutKind;
import com.feige.v2.commerce.application.ErrandApplicationService.TimeoutTask;
import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.application.ErrandSlaTaskService;
import com.feige.v2.commerce.application.ErrandUrgeService;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCompletionMethod;
import com.feige.v2.commerce.domain.errand.ErrandDisputeStatus;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandLocationStatus;
import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyAudit;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyRow;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigRow;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigStatus;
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

    @Test
    void deniedPoolAndSearchRejectBeforeReturningAPage() {
        var seen = new java.util.ArrayList<com.feige.v2.contracts.access.BusinessAction>();
        service.setActionDecisions(request -> {
            assertThat(request.actor()).isEqualTo(rider);
            seen.add(request.action());
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().unverified, 1);
        });
        assertDenied(() -> service.openPool(rider, null, 20), ErrorCode.SCHOOL_ACTION_DENIED);
        assertDenied(() -> service.searchVisibleTasks(rider, "图书馆", null, 20), ErrorCode.SCHOOL_ACTION_DENIED);
        assertThat(seen).containsExactly(com.feige.v2.contracts.access.BusinessAction.ERRAND_POOL_READ,
                com.feige.v2.contracts.access.BusinessAction.ERRAND_SEARCH);
    }


    private static final long TENANT = 55L;
    private static final Instant T0 = Instant.parse("2026-09-20T08:00:00Z");
    private static final Money FEE = Money.ofCnyMinor(1_500L);
    /** 骑手取货义务 2 小时、送达义务 4 小时（P1-15）：超时扫描的阈值，用例靠推进时钟越线。 */
    private static final Duration PICKUP_WINDOW = Duration.ofHours(2);
    private static final Duration DELIVERY_WINDOW = Duration.ofHours(4);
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
    private final CommerceFakes.ErrandSlaTasks slaTasks = new CommerceFakes.ErrandSlaTasks();
    private final CommerceFakes.ReceiptCodes codec = new CommerceFakes.ReceiptCodes("4321");
    private final CommerceFakes.DisplayCipher displayCipher = new CommerceFakes.DisplayCipher();
    /** V154 来源联动：二手订单事实来源（只在"来源 = 二手订单"的用例里预置数据）。 */
    private final CommerceFakes.SecondhandOrders secondhandOrders = new CommerceFakes.SecondhandOrders();

    private final PublicId publisherId = PublicId.random();
    private final PublicId riderId = PublicId.random();
    private final PublicId campusId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();
    private final PublicId systemOperator = PublicId.random();
    private int sequence;

    private final CommercePolicy policy = new CommercePolicy(Duration.ofMinutes(15), Duration.ofMinutes(30),
            Duration.ofDays(3), Duration.ofHours(2), Duration.ofDays(1), Duration.ofDays(2), PICKUP_WINDOW,
            DELIVERY_WINDOW, 200, 300, 100,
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

    /** P1-15：DELIVERY_TIMEOUT 的告警出口，装配根后置注入（与生产同一条路径）。 */
    private final ErrandSlaTaskService slaTaskService = new ErrandSlaTaskService(slaTasks,
            new CommerceFakes.ErrandRiskAppeals(), time, UnitOfWork.passthrough());

    {
        service.setSlaTaskService(slaTaskService);
    }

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
    @DisplayName("骑手资格停用阻止新接单，但不截断已承接订单的取货和送达")
    void eligibilityChangeAfterAcceptanceDoesNotBlockAssignedFulfillment() {
        ErrandOrder accepted = accept(paid(placed()));
        riders.decide(riderId, com.feige.v2.commerce.domain.errand.RiderEligibility.Decision.RIDER_BANNED);

        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.PICKUP);
        ErrandOrder pickedUp = service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "after-ban-pickup",
                null, "t"), rider);
        assertThat(pickedUp.orderState()).isEqualTo(ErrandOrderState.PICKED_UP);

        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.DELIVERY);
        ErrandOrder delivered = service.markDelivered(new RecordDelivery(TENANT, accepted.orderId(),
                "after-ban-delivery", null, "t"), rider);
        assertThat(delivered.orderState()).isEqualTo(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);

        ErrandOrder otherPaid = paid(placed());
        assertDenied(() -> service.accept(new AcceptErrand(TENANT, otherPaid.orderId(), consent(), "t"), rider),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertThat(orders.findById(otherPaid.orderId()).orElseThrow().riderId()).isNull();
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
    @DisplayName("阶段照片上限计入待审核证据：已有 PENDING 时拒绝额外提交")
    void pendingEvidenceConsumesSnapshotMaximum() {
        ErrandFulfillmentPolicy onePhotoPolicy = new ErrandFulfillmentPolicy(1,
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 1),
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 1),
                30, 48, 5, 180, 7, false);
        ErrandOrder accepted = accept(paid(placedWith(onePhotoPolicy)));
        int locksBeforeSubmission = orders.forUpdateLookups;
        PublicId pendingMediaId = PublicId.random();
        evidence.insert(new com.feige.v2.commerce.domain.errand.ErrandEvidence(
                PublicId.random(), TENANT, accepted.orderId(), ErrandEvidenceStage.PICKUP, pendingMediaId,
                riderId, time.now(), "sha256-pending", com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus.PENDING,
                null, com.feige.v2.commerce.domain.errand.ErrandEvidence.VISIBILITY_PARTICIPANTS,
                time.now().plus(Duration.ofDays(180)), 1L, time.now(), time.now()));
        PublicId secondMediaId = PublicId.random();
        media.publish(TENANT, secondMediaId, riderId, "sha256-second-approved");

        assertDenied(() -> evidenceService.submit(new EvidenceSubmission(TENANT, accepted.orderId(),
                ErrandEvidenceStage.PICKUP, List.of(secondMediaId), time.now(), "t"), rider,
                key("evidence-over-pending-limit")), ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED);
        assertThat(evidence.findByOrder(TENANT, accepted.orderId(), ErrandEvidenceStage.PICKUP))
                .as("超过快照上限的照片不能被部分登记")
                .hasSize(1);
        assertThat(orders.forUpdateLookups).isEqualTo(locksBeforeSubmission + 1);
    }

    @Test
    @DisplayName("锁定期满自动解锁：attempts 随锁定清零，解锁后是一整轮新机会而非立即再锁")
    void lockExpiryGrantsFreshAttemptWindow() {
        ErrandOrder delivered = delivered();

        // 错满 5 次 → 锁定；锁定那一刻计数即清零（锁定状态由 locked_until 独立承载，P2-25）
        for (int attempt = 1; attempt <= 5; attempt++) {
            receiptCodeService.verify(TENANT, delivered.orderId(), "000" + attempt, riderId,
                    key("lock-" + attempt));
        }
        ReceiptCode locked = receiptCodeStore.find(TENANT, delivered.orderId()).orElseThrow();
        assertThat(locked.attempts()).isZero();
        assertThat(locked.lockedUntil()).isNotNull();

        // 锁定期内正确码也被拒（直接 LOCKED，不走比对）
        assertThat(receiptCodeService.verify(TENANT, delivered.orderId(), "4321", riderId, key("during-lock"))
                .outcome()).isEqualTo(ErrandReceiptCodeService.Verification.Outcome.LOCKED);

        // 锁定期满：一整轮新机会——第一次错误只计 1/5、剩余 4 次，而不是"解锁即再锁"
        time.advance(Duration.ofMinutes(31));
        var retry = receiptCodeService.verify(TENANT, delivered.orderId(), "9999", riderId,
                key("after-unlock"));
        assertThat(retry.outcome()).isEqualTo(ErrandReceiptCodeService.Verification.Outcome.INVALID);
        assertThat(retry.remainingAttempts()).isEqualTo(4);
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
        // 重生成同样是发布者动作（ER-2 的第三处参与方校验）：骑手不能重生成——
        // 否则骑手能把自己正在核验的那枚码换成新的，发布者手上的码瞬间失效。
        assertDenied(() -> receiptCodeService.regenerateForPublisher(TENANT, delivered.orderId(), rider,
                key("regenerate-by-rider")), ErrorCode.ACCESS_DENIED);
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
    @DisplayName("用户异议打开 → DISPUTED 且自动完结被阻断；裁决后回到待确认，自动窗口从裁决时刻顺延")
    void userDisputeBlocksAutoCompletionUntilResolved() {
        ErrandOrder delivered = delivered();
        Instant deadlineBefore = delivered.autoCompleteDeadlineAt();

        ErrandOrder disputed = service.openDispute(new OpenDispute(TENANT, delivered.orderId(), "NOT_DELIVERED",
                "没收到货", "t"), publisher);
        assertThat(disputed.orderState()).isEqualTo(ErrandOrderState.DISPUTED);
        assertThat(disputed.dispute().status()).isEqualTo(ErrandDisputeStatus.OPEN);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.dispute.opened"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(riderId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(disputed.orderId());
                });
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

        // 管理员裁决驳回用户 → 回到待确认：争议裁决耗时不计入用户确认窗口，
        // 自动完结截止时间从裁决时刻重新顺延 48h（不是送达时的原值）
        Instant resolvedAt = time.now();
        var resolvedPlan = service.previewFunds(orders.findById(delivered.orderId()).orElseThrow(),
                Action.ERRAND_CONFIRM_DISPUTE_REJECT, null, admin);
        ErrandOrder resolved = service.resolveDispute(new ResolveDispute(TENANT, delivered.orderId(), false,
                "骑手已提供送达证据", "AP-DISPUTE-1", "客服裁决", "t"), admin);
        assertThat(resolvedPlan.target()).isEqualTo(resolved.orderState());
        assertThat(resolvedPlan.legs()).isEmpty();
        assertThat(resolved.orderState()).isEqualTo(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);
        assertThat(resolved.autoCompleteDeadlineAt()).isEqualTo(resolvedAt.plusSeconds(48 * 3600L));
        assertThat(resolved.dispute().status()).isEqualTo(ErrandDisputeStatus.REJECTED);
        assertThat(notifications.all())
                .as("notices after dispute resolution: %s", notifications.templates())
                .filteredOn(notice -> notice.templateKey().equals("errand.dispute.resolved"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .containsExactlyInAnyOrder(publisherId, riderId);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.dispute.opened"))
                .hasSize(1);

        // 旧截止时刻不再触发：新窗口未到期，到期扫描空转（争议处理耗时不再被自动打款）
        assertThat(service.applyTimeout(new ErrandApplicationService.TimeoutTask(
                delivered.orderId(), TENANT, TimeoutKind.CONFIRMATION_TIMEOUT, deadlineBefore), "t"))
                .isEmpty();

        // 推进到新窗口之后才自动完结（不再有阻断事实）
        time.advance(Duration.ofHours(49));
        ErrandOrder completed = service.applyTimeout(new ErrandApplicationService.TimeoutTask(
                delivered.orderId(), TENANT, TimeoutKind.CONFIRMATION_TIMEOUT,
                resolved.autoCompleteDeadlineAt()), "t").orElseThrow();
        assertThat(completed.orderState()).isEqualTo(ErrandOrderState.COMPLETED_AUTO);
        assertThat(completed.blockReason()).isEqualTo(ErrandAutoCompletionBlockReason.NONE);
    }

    @Test
    @DisplayName("ER-1 异议裁决支持用户 → 订单终止为已取消 + 全额退款投递；骑手绝不打款")
    void upheldDisputeRefundsUserAndNeverPaysRider() {
        ErrandOrder delivered = delivered();
        Instant deadlineBefore = delivered.autoCompleteDeadlineAt();

        service.openDispute(new OpenDispute(TENANT, delivered.orderId(), "NOT_DELIVERED",
                "没收到货", "t"), publisher);

        // 异议打开期间到期扫描空转（不产生骑手收益）
        time.advance(Duration.ofHours(49));
        assertThat(service.applyTimeout(new ErrandApplicationService.TimeoutTask(delivered.orderId(), TENANT,
                TimeoutKind.CONFIRMATION_TIMEOUT, deadlineBefore), "t")).isEmpty();
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).isEmpty();

        // 管理员裁决支持用户：订单终止为 CANCELLED(ADMIN_CANCEL) 并派生全额退款
        var resolvedPlan = service.previewFunds(orders.findById(delivered.orderId()).orElseThrow(),
                Action.ERRAND_CONFIRM_DISPUTE_UPHOLD, null, admin);
        ErrandOrder resolved = service.resolveDispute(new ResolveDispute(TENANT, delivered.orderId(), true,
                "骑手未送达，支持用户", "AP-DISPUTE-2", "客服裁决", "t"), admin);
        assertThat(resolvedPlan.target()).isEqualTo(resolved.orderState());
        assertThat(resolvedPlan.legs().getFirst().amount()).isEqualTo(
                settlements.acceptedOf(SettlementKind.ESCROW_REFUND).getFirst().amount());
        assertThat(resolved.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(resolved.closeKind()).isEqualTo(ErrandCloseKind.ADMIN_CANCEL);
        assertThat(resolved.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(resolved.pendingRefundTicket()).isNotNull();
        assertThat(resolved.dispute().status()).isEqualTo(ErrandDisputeStatus.RESOLVED);

        // 退款命令恰好一条（金额 = 实付全额）；骑手收益命令一条都没有
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND).get(0).amount()).isEqualTo(FEE);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).isEmpty();

        // 订单已落终态：后续到期扫描不再触碰它（"判用户赢、钱给骑手"的死结已断）
        time.advance(Duration.ofHours(49));
        assertThat(service.applyTimeout(new ErrandApplicationService.TimeoutTask(delivered.orderId(), TENANT,
                TimeoutKind.CONFIRMATION_TIMEOUT, resolved.autoCompleteDeadlineAt()), "t")).isEmpty();
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).isEmpty();
    }

    @Test
    @DisplayName("ER-3 售后裁决维持原判 → 不产生退款；支持用户才派生退款（方向正确、不误退）")
    void postCompletionDisputeRefundOnlyWhenUpheld() {
        // 两张单都在服务时段内建成（服务窗口固定在 T0±，建单必须早于时钟推进）
        ErrandOrder rejectedOrder = delivered();
        ErrandOrder upheldOrder = delivered();
        time.advance(Duration.ofHours(49));
        ErrandOrder completedA = service.applyTimeout(new ErrandApplicationService.TimeoutTask(
                rejectedOrder.orderId(), TENANT, TimeoutKind.CONFIRMATION_TIMEOUT,
                rejectedOrder.autoCompleteDeadlineAt()), "t").orElseThrow();
        ErrandOrder completedB = service.applyTimeout(new ErrandApplicationService.TimeoutTask(
                upheldOrder.orderId(), TENANT, TimeoutKind.CONFIRMATION_TIMEOUT,
                upheldOrder.autoCompleteDeadlineAt()), "t").orElseThrow();
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).isEmpty();

        // 单 A：维持原判 —— 不应产生任何退款
        service.openPostCompletionDispute(new OpenDispute(TENANT, completedA.orderId(), "DAMAGED",
                "商品破损", "t"), publisher);
        var rejectedPlan = service.previewFunds(orders.findById(completedA.orderId()).orElseThrow(),
                Action.ERRAND_POSTSALE_DISPUTE_REJECT, null, admin);
        ErrandOrder rejected = service.resolvePostCompletionDispute(new ResolveDispute(TENANT,
                completedA.orderId(), false, "证据不足，维持原判", "AP-POST-2", "售后裁决", "t"), admin);
        assertThat(rejectedPlan.target()).isEqualTo(rejected.orderState());
        assertThat(rejectedPlan.legs()).isEmpty();
        assertThat(rejected.orderState()).isEqualTo(ErrandOrderState.COMPLETED_AUTO);
        assertThat(rejected.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(rejected.pendingRefundTicket()).isNull();
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).isEmpty();

        // 单 B：支持用户，但骑手收益已投递（SETTLEMENT_REQUESTED）——同一笔担保资金不能两头出账：
        // 担保户是全校共用池，此时再全额退款会动到其他订单的托管资金，必须拒绝并走平台赔付。
        service.openPostCompletionDispute(new OpenDispute(TENANT, completedB.orderId(), "DAMAGED",
                "复核后支持用户", "t"), publisher);
        assertDenied(() -> service.resolvePostCompletionDispute(new ResolveDispute(TENANT,
                completedB.orderId(), true, "复核成立，退款", "AP-POST-3", "售后裁决", "t"), admin),
                ErrorCode.SETTLEMENT_ALREADY_DONE);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).isEmpty();

        // 放款失败（钱仍在担保户）时售后裁决才允许派生全额退款——闸门不是"一律不许退"。
        // 本用例同时自动完结了 A、B 两单，acceptedOf(RIDER_EARNING) 有两条；accepted 是
        // ConcurrentHashMap，.get(0) 不保证取到 B 的命令，必须按 aggregateId 筛出 B 的那条，
        // 否则会拿 A 的幂等键去记 B 的失败回执，被 requireMatchingEventId 正确拒绝。
        SettlementCommand earning = settlements.acceptedOf(SettlementKind.RIDER_EARNING).stream()
                .filter(command -> command.aggregateId().equals(completedB.orderId()))
                .findFirst().orElseThrow();
        service.recordSettlementResult(new SettlementReceipt(TENANT, completedB.orderId(),
                earning.businessEventId(), false, "渠道拒绝", "t"));
        var upheldPlan = service.previewFunds(orders.findById(completedB.orderId()).orElseThrow(),
                Action.ERRAND_POSTSALE_DISPUTE_UPHOLD, null, admin);
        ErrandOrder upheld = service.resolvePostCompletionDispute(new ResolveDispute(TENANT,
                completedB.orderId(), true, "复核成立，退款", "AP-POST-3", "售后裁决", "t"), admin);
        assertThat(upheldPlan.target()).isEqualTo(upheld.orderState());
        assertThat(upheldPlan.legs().getFirst().amount()).isEqualTo(
                settlements.acceptedOf(SettlementKind.ESCROW_REFUND).getFirst().amount());
        assertThat(upheld.orderState()).isEqualTo(ErrandOrderState.COMPLETED_AUTO);
        assertThat(upheld.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(upheld.pendingRefundTicket()).isNotNull();
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND).get(0).amount()).isEqualTo(FEE);
    }

    @Test
    @DisplayName("P0-02 在途退款未落回执时，第二次售后争议必须在开单处被拒：订单态与争议事实不得分叉")
    void secondPostCompletionDisputeCannotOpenWhileRefundInFlight() {
        ErrandOrder order = delivered();
        time.advance(Duration.ofHours(49));
        ErrandOrder completed = service.applyTimeout(new TimeoutTask(order.orderId(), TENANT,
                TimeoutKind.CONFIRMATION_TIMEOUT, order.autoCompleteDeadlineAt()), "t").orElseThrow();

        // 放款失败（钱仍在担保户）：此时售后裁决允许派生第一笔全额退款，这是 ER-3 的正当出口
        SettlementCommand earning = settlements.acceptedOf(SettlementKind.RIDER_EARNING).stream()
                .filter(command -> command.aggregateId().equals(completed.orderId()))
                .findFirst().orElseThrow();
        service.recordSettlementResult(new SettlementReceipt(TENANT, completed.orderId(),
                earning.businessEventId(), false, "渠道拒绝", "t"));
        service.openPostCompletionDispute(new OpenDispute(TENANT, completed.orderId(), "DAMAGED",
                "商品破损", "t"), publisher);
        ErrandOrder first = service.resolvePostCompletionDispute(new ResolveDispute(TENANT,
                completed.orderId(), true, "复核成立，全额退款", "AP-POST-A", "售后裁决", "t"), admin);
        PublicId inFlightTicket = first.pendingRefundTicket();
        assertThat(inFlightTicket).isNotNull();
        assertThat(first.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);

        // 第二次售后争议（裁决后订单回 COMPLETED_AUTO，非终态，所以流程上可达）：
        // errand_dispute 的 uk_errand_dispute_order_kind(order_id,kind) 决定同一单同一类只有一行，
        // 而 insert() 的返回值此前被忽略——订单被推到 POST_COMPLETION_DISPUTE，争议事实却还是上一轮
        // 的 RESOLVED。两侧一分叉，后续裁决只会以"已被并发裁决"这句假话收场，而真正的原因是
        // 在途退款没有回执。这里要求在开单处就拒绝，并把订单留在原态。
        assertDenied(() -> service.openPostCompletionDispute(new OpenDispute(TENANT,
                        completed.orderId(), "DAMAGED", "复核后仍有问题", "t"), publisher),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(orders.findById(completed.orderId()).orElseThrow().orderState())
                .isEqualTo(ErrandOrderState.COMPLETED_AUTO);

        // 在途退款只有一个身份：工单仍是第一笔，命令也没有第二条
        ErrandOrder unchanged = orders.findById(completed.orderId()).orElseThrow();
        assertThat(unchanged.pendingRefundTicket()).isEqualTo(inFlightTicket);
        assertThat(unchanged.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);

        // 第一笔退款的出口没有被堵死：回执照常把订单推进全额退款并释放在途工单
        ErrandOrder settled = service.confirmRefund(new RefundReceipt(TENANT, completed.orderId(),
                inFlightTicket, FEE, "msg-refund-settle", "t"));
        assertThat(settled.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(settled.pendingRefundTicket()).isNull();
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
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.auto-completed"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .containsExactlyInAnyOrder(publisherId, riderId);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);

        // 售后期（完成 + 7 天内）争议：只增争议事实，不改完成方式
        ErrandOrder postSale = service.openPostCompletionDispute(new OpenDispute(TENANT,
                autoCompleted.orderId(), "DAMAGED", "商品破损", "t"), publisher);
        assertThat(postSale.orderState()).isEqualTo(ErrandOrderState.POST_COMPLETION_DISPUTE);
        assertThat(postSale.completion().method()).isEqualTo(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.dispute.post-sale.opened"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(riderId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(postSale.orderId());
                });
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);

        // 售后窗口外：拒绝普通争议（走客服/仲裁路径）
        time.advance(Duration.ofDays(8));
        assertDenied(() -> service.openPostCompletionDispute(new OpenDispute(TENANT, postSale.orderId(), "LATE",
                "窗口外争议", "t"), publisher), ErrorCode.ERRAND_POST_SALE_WINDOW_CLOSED);

        // 骑手收益放款失败（钱仍在担保户）后，管理员裁决（支持用户）→ 还原到原完成态，
        // 同时派生一笔全额在途退款（ER-3：裁决成立必须有钱的出口；已放款/在途的情形会被拒绝）
        SettlementCommand earning = settlements.acceptedOf(SettlementKind.RIDER_EARNING).get(0);
        service.recordSettlementResult(new SettlementReceipt(TENANT, postSale.orderId(),
                earning.businessEventId(), false, "渠道拒绝", "t"));
        ErrandOrder restored = service.resolvePostCompletionDispute(new ResolveDispute(TENANT,
                postSale.orderId(), true, "协商赔付 5 元", "AP-POST-1", "售后裁决", "t"), admin);
        assertThat(restored.orderState()).isEqualTo(ErrandOrderState.COMPLETED_AUTO);
        assertThat(restored.completion().method()).isEqualTo(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM);
        assertThat(restored.dispute().status()).isEqualTo(ErrandDisputeStatus.RESOLVED);
        assertThat(restored.settlementState()).isEqualTo(SettlementState.SETTLEMENT_FAILED);
        assertThat(restored.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(notifications.all())
                .as("notices after post-sale resolution: %s", notifications.templates())
                .filteredOn(notice -> notice.templateKey().equals("errand.dispute.postsale.resolved"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .containsExactlyInAnyOrder(publisherId, riderId);
        assertThat(restored.pendingRefundTicket()).isNotNull();
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND).get(0).amount()).isEqualTo(FEE);
    }

    @Test
    @DisplayName("高风险订单阻断自动完结时只通知发布者，并保留订单关联")
    void autoCompletionRiskBlockNotifiesPublisherOnly() {
        ErrandOrder delivered = delivered();
        service.markRisk(new ErrandApplicationService.MarkRisk(TENANT, delivered.orderId(),
                com.feige.v2.commerce.domain.errand.ErrandRiskLevel.HIGH, "AP-RISK-1", "待人工复核", "t"), admin);
        time.advance(Duration.ofHours(49));

        ErrandOrder blocked = service.applyTimeout(new TimeoutTask(delivered.orderId(), TENANT,
                TimeoutKind.CONFIRMATION_TIMEOUT, delivered.autoCompleteDeadlineAt()), "t").orElseThrow();

        assertThat(blocked.orderState()).isEqualTo(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);
        assertThat(blocked.blockReason()).isEqualTo(ErrandAutoCompletionBlockReason.HIGH_RISK);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.auto-completion.blocked"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(publisherId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(delivered.orderId());
                });
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.auto-completion.blocked"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .doesNotContain(riderId);
        assertThat(service.applyTimeout(new TimeoutTask(delivered.orderId(), TENANT,
                TimeoutKind.CONFIRMATION_TIMEOUT, delivered.autoCompleteDeadlineAt()), "t")).isEmpty();
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.auto-completion.blocked"))
                .hasSize(1);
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

    @Test
    @DisplayName("同键不同体：同一幂等键换金额重放 → IDEMPOTENT_KEY_REUSED，不再静默返回首次结果")
    void sameIdempotencyKeyWithDifferentBodyIsRejected() {
        IdempotencyKey key = key("place-same-key");
        PlaceErrandOrder first = new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, V4_POLICY, "t");
        service.placeOrder(first, publisher, key);

        PlaceErrandOrder changedFee = new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, Money.ofCnyMinor(FEE.minor() + 100), V4_POLICY, "t");
        assertDenied(() -> service.placeOrder(changedFee, publisher, key), ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    @Test
    @DisplayName("履约通知按参与方投递，并始终关联原跑腿订单")
    void lifecycleNotificationsReachOnlyTheIntendedOrderParticipants() {
        ErrandOrder order = placed();
        ErrandOrder paid = paid(order);
        ErrandOrder accepted = accept(paid);
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.PICKUP);
        ErrandOrder pickedUp = service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(),
                "notify-pickup", null, "t"), rider);
        submitStageEvidence(pickedUp.orderId(), ErrandEvidenceStage.DELIVERY);
        service.markDelivered(new RecordDelivery(TENANT, pickedUp.orderId(), "notify-delivery", null, "t"), rider);

        assertThat(notifications.all())
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::templateKey)
                .containsExactly("errand.order.paid", "errand.order.picked-up", "errand.order.delivered");
        assertThat(notifications.all())
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .containsExactly(publisherId, publisherId, publisherId);
        assertThat(notifications.all())
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::relatedId)
                .containsOnly(order.orderId());
        assertThat(notifications.all())
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::tenantId)
                .containsOnly(TENANT);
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

    @Test
    @DisplayName("本校暂停新发单和新接单不丢弃已发订单的迟到支付回调")
    void latePaymentCallbackRemainsAvailableAfterSchoolPause() {
        ErrandOrder awaitingPayment = placed();
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, awaitingPayment.orderId(), TENANT, awaitingPayment.fee(), payerAccount,
                holdingAccount, time.now());
        ErrandCampusPolicyRepository pausedPolicy = new ErrandCampusPolicyRepository() {
            @Override
            public Optional<PolicyRow> find(long tenantId) {
                return Optional.of(new PolicyRow(tenantId, false, false, ZoneId.of("UTC"), 1,
                        systemOperator, time.now(), "本校暂停接单"));
            }

            @Override
            public boolean save(PolicyRow next, long expectedVersion, PolicyAudit auditRow) {
                throw new UnsupportedOperationException("回调路径不会写学校策略");
            }
        };
        service.setCampusZoneService(new ErrandCampusZoneService(new CommerceFakes.ErrandCampusZones(),
                pausedPolicy, time, UnitOfWork.passthrough()));

        PaymentSucceededNotice delayedCallback = new PaymentSucceededNotice(TENANT,
                awaitingPayment.orderId(), paymentId, awaitingPayment.fee(), "late-payment-after-pause", "t");
        ErrandOrder paid = service.consumePaymentSucceeded(delayedCallback);
        ErrandOrder replayed = service.consumePaymentSucceeded(delayedCallback);

        assertThat(paid.orderState()).isEqualTo(ErrandOrderState.PAID);
        assertThat(paid.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(replayed.version()).isEqualTo(paid.version());
        assertThat(orders.size()).isEqualTo(1);
    }

    private ErrandOrder.LocationConsent consent() {
        Instant at = time.now();
        return new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", at, 30.6586D, 104.0634D, 20, at);
    }

    // ------------------------------------------------------------------ 骑手放弃接单（P2-31）

    @Test
    @DisplayName("管理员取消进行中跑腿通知发布者与当前骑手，且不通知无关用户")
    void adminCancellationNotifiesCurrentParticipants() {
        ErrandOrder accepted = accept(paid(placed()));

        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, accepted.orderId(),
                ErrandCloseKind.ADMIN_CANCEL, "AP-ADMIN-CANCEL", "运营人工终止履约", "t"), admin);

        assertThat(cancelled.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.order.admin-cancelled"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .containsExactlyInAnyOrder(publisherId, riderId);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.order.admin-cancelled"))
                .allSatisfy(notice -> {
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(accepted.orderId());
                });
    }

    /**
     * 误接之后的出口：订单退回接单广场，发布者不用重新下单付款，定位事实随放弃作废。
     *
     * <p>这是 {@code ACCEPTED} 唯一的回退边——修的是"接错单没有出口"：此前既不能取消
     * （用户取消要未接单、管理员取消要管理员身份），也不能自查违约（违约只能由管理员落账），
     * 订单被冻结在 ACCEPTED、骑手当日配额被永久吃掉，而四类超时谓词都不覆盖这个态。
     */
    @Test
    @DisplayName("P2-31 骑手放弃接单：退回 PAID 池、清骑手、作废定位事实、留审计，且不产生任何资金动作")
    void riderCanReleaseAcceptedOrderBackToPool() {
        ErrandOrder accepted = accept(paid(placed()));
        Money feeBefore = accepted.fee();
        PublicId orderId = accepted.orderId();
        assertThat(locations.find(TENANT, orderId)).as("接单时落了同意与首点").isPresent();

        ErrandOrder released = service.releaseByRider(new ReleaseErrand(TENANT, orderId, "接错单了", "t"), rider);

        assertThat(released.orderState()).isEqualTo(ErrandOrderState.PAID);
        assertThat(released.riderId()).as("清空骑手 ⇒ 订单重新出现在接单广场").isNull();
        assertThat(released.fee()).isEqualTo(feeBefore);
        assertThat(released.paymentState()).as("钱仍在担保户：本动作不是取消，不退款").isEqualTo(PaymentState.PAID);
        assertThat(released.settlementState()).isEqualTo(SettlementState.NOT_SETTLED);
        assertThat(released.acceptedAt()).as("接单时刻是发布者等待过的事实，不因骑手离开而抹掉")
                .isEqualTo(accepted.acceptedAt());
        assertThat(locations.find(TENANT, orderId))
                .as("定位事实随放弃作废（删行不是擦坐标——留着行会让下一位骑手的同意被短路跳过）")
                .isEmpty();
        assertThat(audit.withAction("errand.released")).hasSize(1);
        assertThat(notifications.templates()).contains("errand.order.released");
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.order.released"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(publisherId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(orderId);
                });
        assertThat(orders.findById(orderId).orElseThrow().riderId()).isNull();

        // 退回池子后另一位骑手可以正常接单（接单门槛要求 PAID + 无骑手）
        PublicId otherRider = PublicId.random();
        riders.decide(otherRider, com.feige.v2.commerce.domain.errand.RiderEligibility.Decision.ELIGIBLE);
        ActiveTenant second = tenant(otherRider, ActorRole.STUDENT);
        ErrandOrder reAccepted = service.accept(new AcceptErrand(TENANT, orderId, consent(), "t"), second);
        assertThat(reAccepted.orderState()).isEqualTo(ErrandOrderState.ACCEPTED);
        assertThat(reAccepted.riderId()).isEqualTo(otherRider);
        assertThat(locations.find(TENANT, orderId).orElseThrow().riderId())
                .as("轨迹重新登记，且挂在新的接单骑手名下").isEqualTo(otherRider);
    }

    @Test
    @DisplayName("P2-31 已取货不能放弃（放回池子会让同一单被两位骑手同时持有），只能交接或找管理员")
    void pickedUpOrderCannotBeReleased() {
        ErrandOrder accepted = accept(paid(placed()));
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.PICKUP);
        service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "ref-pickup", null, "t"), rider);

        assertDenied(() -> service.releaseByRider(new ReleaseErrand(TENANT, accepted.orderId(), null, "t"),
                rider), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(orders.findById(accepted.orderId()).orElseThrow().orderState())
                .isEqualTo(ErrandOrderState.PICKED_UP);
    }

    @Test
    @DisplayName("P2-31 只有接单骑手本人能放弃：发布者与陌生学生 ACCESS_DENIED，管理员在当事人守卫就被拦"
            + "（管理员走取消/违约回退，那两条才退款）")
    void onlyTheAssignedRiderCanRelease() {
        ErrandOrder accepted = accept(paid(placed()));

        assertDenied(() -> service.releaseByRider(new ReleaseErrand(TENANT, accepted.orderId(), null, "t"),
                publisher), ErrorCode.ACCESS_DENIED);
        assertDenied(() -> service.releaseByRider(new ReleaseErrand(TENANT, accepted.orderId(), null, "t"),
                tenant(PublicId.random(), ActorRole.STUDENT)), ErrorCode.ACCESS_DENIED);
        // 管理员不是当事人——在 Supervision.byParty 就被挡下，压根到不了领域里的骑手归属校验；
        // 这也正是本动作故意不给管理员留口子的证据：管理员的退出路径是 cancel / rider-default（会退款）
        assertDenied(() -> service.releaseByRider(new ReleaseErrand(TENANT, accepted.orderId(), null, "t"),
                admin), ErrorCode.VALIDATION_FAILED);
        assertThat(orders.findById(accepted.orderId()).orElseThrow().riderId()).isEqualTo(riderId);
    }

    @Test
    @DisplayName("P2-31 重复放弃：第二次已在 PAID，不再有可放弃的接单事实")
    void releasingTwiceIsRejected() {
        ErrandOrder accepted = accept(paid(placed()));
        service.releaseByRider(new ReleaseErrand(TENANT, accepted.orderId(), null, "t"), rider);

        assertDenied(() -> service.releaseByRider(new ReleaseErrand(TENANT, accepted.orderId(), null, "t"),
                rider), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(audit.withAction("errand.released")).as("审计只留一条").hasSize(1);
    }

    // ------------------------------------------------------------------ 骑手接单后不履约（P1-15）

    @Test
    @DisplayName("接单超时关闭通知仅发给仍在等待的发布者")
    void acceptanceTimeoutNotifiesPublisherOnly() {
        ErrandOrder paidOrder = paid(placed());
        time.advance(Duration.between(time.now(), paidOrder.acceptanceDeadline()).plusSeconds(1));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.ACCEPTANCE_TIMEOUT,
                new ScanQuery(null, 10));
        assertThat(due.items()).extracting(TimeoutTask::orderId).containsExactly(paidOrder.orderId());

        service.applyTimeout(due.items().get(0), "acceptance-timeout").orElseThrow();

        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.order.expired"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(publisherId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(paidOrder.orderId());
                });
    }

    /**
     * 接单后不取货：自动违约回退。这一条修的是"订单永久卡死 + 钱无限期滞留担保户"——
     * 货从未离开过发布者，所以自动全额退款是无歧义的；同时把 P2-30 的违约回退链接上
     * "自动触发"这半边（此前只有管理员手动入口，链是通的但没人推）。
     */
    @Test
    @DisplayName("P1-15 取货超时：自动违约回退（关闭 + 全额退款 + 骑手扣款 + 通知），重复执行不再出账")
    void pickupTimeoutAutoDeclaresRiderDefault() {
        ErrandOrder accepted = accept(paid(placed()));

        // 未到期：谓词看不见它（"缺席 ≠ 到期"——没有截止不等于已过期）
        assertThat(service.dueTimeouts(TimeoutKind.PICKUP_TIMEOUT, new ScanQuery(null, 10)).items()).isEmpty();

        time.advance(PICKUP_WINDOW.plus(Duration.ofMinutes(1)));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.PICKUP_TIMEOUT, new ScanQuery(null, 10));
        assertThat(due.items()).extracting(TimeoutTask::orderId).containsExactly(accepted.orderId());
        assertThat(due.items().get(0).deadline()).isEqualTo(accepted.pickupDeadline());

        ErrandOrder expired = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(expired.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(expired.closeKind()).isEqualTo(ErrandCloseKind.RIDER_DEFAULT);
        assertThat(expired.riderId()).as("违约事实必须能追溯到是哪个骑手").isEqualTo(riderId);
        assertThat(expired.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).as("发布者的钱退回").hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_DEBIT)).as("违约有成本").hasSize(1);
        assertThat(notifications.templates()).contains("errand.rider.defaulted");
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.rider.defaulted"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(publisherId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(accepted.orderId());
                });
        assertThat(audit.withAction("errand.expire")).hasSize(1);

        // 重放同一条扫描任务：状态已改、谓词不再命中 ⇒ 不再退款、不再扣款、不再落审计
        assertThat(service.applyTimeout(due.items().get(0), "t")).isEmpty();
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_DEBIT)).hasSize(1);
        assertThat(audit.withAction("errand.expire")).hasSize(1);
    }

    /**
     * 取货超时的谓词只认"接单了但没取货"：把无人接单的 PAID 单一起捞进来会让
     * ACCEPTANCE_TIMEOUT 与 PICKUP_TIMEOUT 双通道重复过期同一单。
     */
    @Test
    @DisplayName("P1-15 取货超时谓词不误伤：无人接单的 PAID 单仍只由 ACCEPTANCE_TIMEOUT 管")
    void pickupTimeoutDoesNotTouchUnacceptedPool() {
        ErrandOrder paid = paid(placed());
        time.advance(PICKUP_WINDOW.plus(Duration.ofMinutes(1)));

        assertThat(service.dueTimeouts(TimeoutKind.PICKUP_TIMEOUT, new ScanQuery(null, 10)).items()).isEmpty();
        assertThat(service.dueTimeouts(TimeoutKind.ACCEPTANCE_TIMEOUT, new ScanQuery(null, 10)).items())
                .extracting(TimeoutTask::orderId).containsExactly(paid.orderId());
        assertThat(orders.findById(paid.orderId()).orElseThrow().riderId()).isNull();
    }

    /**
     * 取货后不送达：货已在骑手手上，**自动退款会与"其实已经送到"冲突**，所以本分支
     * 不做任何资金动作，只把单从"没人知道的卡死"变成救援队列里最高优先级的一条。
     */
    @Test
    @DisplayName("P1-15 送达超时：不动一分钱，只开 CRITICAL 救援任务；重复扫描幂等")
    void deliveryTimeoutOpensCriticalRescueWithoutTouchingFunds() {
        ErrandOrder accepted = accept(paid(placed()));
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.PICKUP);
        service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "ref-pickup", null, "t"), rider);

        // 取货后未到期：不告警
        assertThat(service.dueTimeouts(TimeoutKind.DELIVERY_TIMEOUT, new ScanQuery(null, 10)).items()).isEmpty();

        time.advance(DELIVERY_WINDOW.plus(Duration.ofMinutes(1)));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.DELIVERY_TIMEOUT, new ScanQuery(null, 10));
        assertThat(due.items()).extracting(TimeoutTask::orderId).containsExactly(accepted.orderId());

        ErrandOrder unchanged = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(unchanged.orderState()).as("订单事实一个都不动").isEqualTo(ErrandOrderState.PICKED_UP);
        assertThat(unchanged.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(unchanged.settlementState()).isEqualTo(SettlementState.NOT_SETTLED);
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND)).isZero();
        assertThat(settlements.submissionCount(SettlementKind.RIDER_DEBIT)).isZero();
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isZero();

        // 救援任务一次给到 CRITICAL：升级轴只能由人工推进，本告警没有升级者，
        // 先落 BREACH 会让"可以升级"只是纸面能力
        assertThat(slaTasks.all()).hasSize(1);
        var task = slaTasks.all().get(0);
        assertThat(task.kind()).isEqualTo(ErrandSlaTaskKind.DELIVERY_OVERDUE);
        assertThat(task.layer()).isEqualTo(ErrandSlaLayer.CRITICAL);
        assertThat(task.orderId()).isEqualTo(accepted.orderId());
        assertThat(task.createdBy()).isEqualTo(systemOperator);
        assertThat(task.dueAt()).isEqualTo(unchanged.deliveryDeadline());

        // 下一轮扫描还会命中同一条卡死单（刻意：它本来就该持续出现在救援面上），
        // 但 uk_sla_task_dedupe 保证不重复建任务
        CursorPage<TimeoutTask> again = service.dueTimeouts(TimeoutKind.DELIVERY_TIMEOUT,
                new ScanQuery(null, 10));
        service.applyTimeout(again.items().get(0), "t");
        assertThat(slaTasks.all()).hasSize(1);
    }

    /**
     * 交付超时告警没有出口时必须吵：SLA 服务未注入是配置缺失，
     * 静默跳过会让"看起来处理过了"，而这单永远不会有人知道。
     */
    @Test
    @DisplayName("P1-15 送达超时但 SLA 服务未注入：抛错而不是静默跳过（配置缺失必须吵）")
    void deliveryTimeoutWithoutSlaServiceFailsLoudly() {
        ErrandOrder accepted = accept(paid(placed()));
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.PICKUP);
        service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "ref-pickup", null, "t"), rider);
        time.advance(DELIVERY_WINDOW.plus(Duration.ofMinutes(1)));
        service.setSlaTaskService(null);

        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.DELIVERY_TIMEOUT, new ScanQuery(null, 10));
        assertThat(orders.findById(accepted.orderId()).orElseThrow().orderState())
                .isEqualTo(ErrandOrderState.PICKED_UP);
        assertDenied(() -> service.applyTimeout(due.items().get(0), "t"), ErrorCode.INTERNAL_ERROR);
    }

    // ------------------------------------------------------------------ 夹具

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

    // ------------------------------------------------------------------ V147 运营参数（下单冻结 / 动作时读取）

    @Test
    @DisplayName("V147 取货窗口取订单快照：快照 30 分钟的单 31 分钟后到期，同时接的 2 小时快照单不到期")
    void pickupWindowComesFromOrderSnapshot() {
        ErrandOrder shortWindow = accept(paid(placedWith(policyWith(120, 30, 240, 300, 100))));
        ErrandOrder defaultWindow = accept(paid(placed()));

        time.advance(Duration.ofMinutes(31));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.PICKUP_TIMEOUT, new ScanQuery(null, 10));

        assertThat(due.items()).extracting(TimeoutTask::orderId).containsExactly(shortWindow.orderId());
        assertThat(due.items().get(0).deadline())
                .isEqualTo(shortWindow.acceptedAt().plus(Duration.ofMinutes(30)));
        assertThat(defaultWindow.pickupDeadline()).as("另一张单仍按它自己的 2 小时快照")
                .isEqualTo(defaultWindow.acceptedAt().plus(PICKUP_WINDOW));
    }

    @Test
    @DisplayName("V147 抽成取订单快照：10% 抽成的单完成后骑手净收益 = 跑腿费 × 90%，与装配期常量无关")
    void riderEarningUsesSnapshotCommission() {
        ErrandOrder accepted = accept(paid(placedWith(policyWith(120, 120, 240, 1_000, 100))));
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.PICKUP);
        service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "ref-pickup", null, "t"), rider);
        submitStageEvidence(accepted.orderId(), ErrandEvidenceStage.DELIVERY);
        service.markDelivered(new RecordDelivery(TENANT, accepted.orderId(), "ref-delivery", null, "t"), rider);

        ErrandApplicationService.CompletionResult result = service.finishReceiptCodeCompletion(TENANT,
                accepted.orderId(), "4321", rider, key("complete-commission"), "t");

        assertThat(result.order().riderEarning()).isEqualTo(Money.ofCnyMinor(1_350L));
        assertThat(result.submission().command().amount()).as("投给资金域的收益命令同一个数")
                .isEqualTo(Money.ofCnyMinor(1_350L));
    }

    @Test
    @DisplayName("V147 关闭违约扣款：取货超时照样违约回退 + 全额退款，但不投骑手扣款命令（快照比例 0）")
    void riderDefaultDisabledSkipsDebitButStillRefunds() {
        accept(paid(placedWith(policyWith(120, 120, 240, 300, 0))));

        time.advance(PICKUP_WINDOW.plus(Duration.ofMinutes(1)));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.PICKUP_TIMEOUT, new ScanQuery(null, 10));
        ErrandOrder expired = service.applyTimeout(due.items().get(0), "t").orElseThrow();

        assertThat(expired.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(expired.closeKind()).as("违约事实照落").isEqualTo(ErrandCloseKind.RIDER_DEFAULT);
        assertThat(expired.riderDebitAmount()).isEqualTo(Money.ZERO_CNY);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).as("发布者的钱照退").hasSize(1);
        assertThat(settlements.submissionCount(SettlementKind.RIDER_DEBIT)).as("比例 0：不投扣款命令").isZero();
    }

    @Test
    @DisplayName("V147 价值声明校级上限：超上限拒、等于上限放行、上限 0 = 本校不收价值声明、旧命令形态只受平台上限")
    void itemValueCeilingFromCampusConfig() {
        assertDenied(() -> service.placeOrder(withItemValue(150_000L, 100_000L), publisher, key("over")),
                ErrorCode.VALIDATION_FAILED);
        assertThat(service.placeOrder(withItemValue(100_000L, 100_000L), publisher, key("equal"))
                .itemValueMinor()).isEqualTo(100_000L);
        assertDenied(() -> service.placeOrder(withItemValue(100L, 0L), publisher, key("closed")),
                ErrorCode.VALIDATION_FAILED);
        assertThat(service.placeOrder(withItemValue(null, 0L), publisher, key("closed-empty")).itemValueMinor())
                .as("不收价值声明时留空照常下单").isNull();
        assertThat(service.placeOrder(withItemValue(800_000L, null), publisher, key("legacy")).itemValueMinor())
                .as("旧命令形态（无校级上限）只受平台上限约束").isEqualTo(800_000L);
    }

    @Test
    @DisplayName("V147 收货码锁定时长按本校发布配置：配置 10 分钟 → 错满即锁 10 分钟（不再写死 30 分钟）")
    void receiptCodeLockDurationFollowsCampusConfig() {
        receiptCodeService.setOperations(tenantId -> operations(10, 120, 3, 150, 0));
        ErrandOrder delivered = delivered();
        Instant lockedAt = time.now();

        for (int attempt = 1; attempt <= 5; attempt++) {
            receiptCodeService.verify(TENANT, delivered.orderId(), "000" + attempt, riderId,
                    key("lock10-" + attempt));
        }

        assertThat(receiptCodeStore.find(TENANT, delivered.orderId()).orElseThrow().lockedUntil())
                .isEqualTo(lockedAt.plus(Duration.ofMinutes(10)));
    }

    @Test
    @DisplayName("V147 收货码重生成冷却按本校发布配置：配置 30 秒 → 冷却内 429、31 秒后可重生成")
    void receiptRegenerateCooldownFollowsCampusConfig() {
        receiptCodeService.setOperations(tenantId -> operations(30, 30, 3, 150, 0));
        ErrandOrder delivered = delivered();

        assertDenied(() -> receiptCodeService.regenerateForPublisher(TENANT, delivered.orderId(), publisher,
                key("regen-early")), ErrorCode.RATE_LIMITED);
        time.advance(Duration.ofSeconds(31));
        assertThat(receiptCodeService.regenerateForPublisher(TENANT, delivered.orderId(), publisher,
                key("regen-after"))).isEqualTo("4321");
    }

    @Test
    @DisplayName("V147 定位跳点阈值按本校发布配置：同样 100 米位移，缺省 150 米照常推进、阈值 50 米判跳点")
    void locationJumpThresholdFollowsCampusConfig() {
        ErrandOrder accepted = accept(paid(placed()));

        // 首点纬度 30.6586，北移 0.0009° ≈ 100 米
        var normal = locationService.recordLocation(TENANT, accepted.orderId(), riderId, 30.6595D, 104.0634D, 20,
                time.now(), "evt-default", false);
        assertThat(normal.status()).isEqualTo(ErrandLocationStatus.ACTIVE);

        locationService.setOperations(tenantId -> operations(30, 120, 3, 50, 0));
        var jumped = locationService.recordLocation(TENANT, accepted.orderId(), riderId, 30.6604D, 104.0634D, 20,
                time.now(), "evt-tight", false);
        assertThat(jumped.status()).isEqualTo(ErrandLocationStatus.JUMP_DETECTED);
    }

    @Test
    @DisplayName("V147 失联阈值按本校发布配置：阈值 10 分钟时 5 分钟不算失联，11 分钟才标 STALE")
    void staleSweepFollowsCampusConfig() {
        ErrandOrder accepted = accept(paid(placed()));
        locationService.setOperations(tenantId -> operations(30, 120, 10, 150, 0));

        time.advance(Duration.ofMinutes(5));
        locationService.markStaleSweep();
        assertThat(locations.find(TENANT, accepted.orderId()).orElseThrow().status())
                .as("缺省 3 分钟口径下这里已失联；本校配置 10 分钟，仍算在线").isEqualTo(ErrandLocationStatus.ACTIVE);

        time.advance(Duration.ofMinutes(6));
        locationService.markStaleSweep();
        assertThat(locations.find(TENANT, accepted.orderId()).orElseThrow().status())
                .isEqualTo(ErrandLocationStatus.STALE);
    }

    @Test
    @DisplayName("V147 每单催单次数上限：上限 2 次时第 3 次 409；上限 0 = 不限次数（与上线前一致）")
    void urgeLimitFollowsCampusConfig() {
        ErrandOrder accepted = accept(paid(placed()));
        ErrandUrgeService limited = urgeServiceWith(operations(30, 120, 3, 150, 2));

        limited.urge(publisher, accepted.orderId(), key("urge-1"));
        time.advance(Duration.ofMinutes(1));
        limited.urge(publisher, accepted.orderId(), key("urge-2"));
        time.advance(Duration.ofMinutes(1));
        assertDenied(() -> limited.urge(publisher, accepted.orderId(), key("urge-3")), ErrorCode.CONFLICT);

        ErrandUrgeService unlimited = urgeServiceWith(operations(30, 120, 3, 150, 0));
        assertThat(unlimited.urge(publisher, accepted.orderId(), key("urge-4")).urgeCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("首次催单通知只到当前骑手；同键重放不重复触达")
    void firstUrgeNotifiesAssignedRiderOnce() {
        ErrandOrder accepted = accept(paid(placed()));
        ErrandUrgeService urgeService = urgeServiceWith(operations(30, 120, 3, 150, 0));
        var idempotencyKey = key("urge-notice-once");
        var first = urgeService.urge(publisher, accepted.orderId(), idempotencyKey);
        var replay = urgeService.urge(publisher, accepted.orderId(), idempotencyKey);

        assertThat(replay).isEqualTo(first);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.order.urged"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(riderId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(accepted.orderId());
                });
    }

    /** 快照：窗口/抽成/违约比例按给定值，证据与时长同 V4_POLICY。 */
    private static ErrandFulfillmentPolicy policyWith(int acceptMinutes, int pickupMinutes, int deliveryMinutes,
                                                      int commissionBps, int riderDefaultBps) {
        return new ErrandFulfillmentPolicy(1,
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
                30, 48, 5, 180, 7, false, acceptMinutes, pickupMinutes, deliveryMinutes, commissionBps,
                riderDefaultBps);
    }

    /** 动作时参数：收货码锁定/重生成冷却、失联/跳点、催单次数可调，其余取上线缺省。 */
    private static ErrandOperationSettings operations(int receiptLockMinutes, int regenerateCooldownSeconds,
                                                     int staleMinutes, int jumpMeters, int urgeMax) {
        ErrandOperationSettings d = ErrandOperationSettings.DEFAULTS;
        return new ErrandOperationSettings(d.acceptWindowMinutes(), d.pickupWindowMinutes(),
                d.deliveryWindowMinutes(), d.platformCommissionBps(), d.riderDefaultBps(), d.riderDefaultEnabled(),
                d.riderDailyQuota(), d.riderMaxDistanceMeters(), receiptLockMinutes, regenerateCooldownSeconds,
                staleMinutes, jumpMeters, urgeMax, d.itemValueCeilingMinor());
    }

    private ErrandOrder placedWith(ErrandFulfillmentPolicy snapshot) {
        return service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, snapshot, "t"), publisher, key("place"));
    }

    private PlaceErrandOrder withItemValue(Long itemValueMinor, Long ceilingMinor) {
        return new PlaceErrandOrder(TENANT, campusId, 1, 800, T0.minus(Duration.ofHours(1)),
                T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆", "CATERING", null, itemValueMinor, FEE,
                V4_POLICY, "t", null, null, ceilingMinor);
    }

    /** 催单服务：配置中心只有一条本校发布行（冷却 1 分钟），运营参数按入参。 */
    private ErrandUrgeService urgeServiceWith(ErrandOperationSettings operations) {
        ConfigRow published = new ConfigRow(PublicId.random(), TENANT, 1, ConfigStatus.PUBLISHED,
                "REQUIRED", 1, 3, "REQUIRED", 1, 3, 30, 48, 5, 180, 7, false, 200L, 10_000_000L, null,
                300, 100, 1, operations, "测试发布行", PublicId.random(), null, "checksum", T0, T0, 1L);
        var receipts = new com.feige.v2.commerce.port.ErrandUrgeReceiptRepository() {
            private final Map<String, Receipt> stored = new HashMap<>();

            @Override
            public Optional<Receipt> find(long tenantId, PublicId actorId, String keyHash) {
                return Optional.ofNullable(stored.get(tenantId + ":" + actorId + ":" + keyHash));
            }

            @Override
            public Optional<Receipt> findCurrent(long tenantId, PublicId actorId, String keyHash) {
                return find(tenantId, actorId, keyHash);
            }

            @Override
            public boolean insert(Receipt receipt) {
                return stored.putIfAbsent(receipt.tenantId() + ":" + receipt.actorId() + ":" + receipt.keyHash(), receipt) == null;
            }
        };
        return new ErrandUrgeService(orders, new ErrandFulfillmentConfigService(new PublishedOnlyConfigs(published),
                time, UnitOfWork.passthrough()), notifications, time, receipts, UnitOfWork.passthrough());
    }

    /** 只回答"本校当前发布行"的配置仓储：催单/动作时闸门只读这一条，其余写路径不该被碰到。 */
    private record PublishedOnlyConfigs(ConfigRow published) implements ErrandFulfillmentConfigRepository {

        @Override
        public Optional<ConfigRow> findPublished(long tenantId) {
            return published.tenantId() == tenantId ? Optional.of(published) : Optional.empty();
        }

        @Override
        public boolean insert(ConfigRow row) {
            throw new UnsupportedOperationException("insert");
        }

        @Override
        public boolean compareAndSet(ConfigRow next, long expectRowVersion) {
            throw new UnsupportedOperationException("compareAndSet");
        }

        @Override
        public Optional<ConfigRow> find(long tenantId, PublicId id) {
            throw new UnsupportedOperationException("find");
        }

        @Override
        public List<ConfigRow> findByStatus(long tenantId, ConfigStatus status) {
            throw new UnsupportedOperationException("findByStatus");
        }

        @Override
        public List<ConfigRow> findDueScheduled(Instant now) {
            throw new UnsupportedOperationException("findDueScheduled");
        }

        @Override
        public List<ConfigRow> history(long tenantId, int limit) {
            throw new UnsupportedOperationException("history");
        }

        @Override
        public int maxPublishedVersion(long tenantId) {
            throw new UnsupportedOperationException("maxPublishedVersion");
        }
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
                    public List<com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow> findAllByTenant(
                            long tenantId, int limit) {
                        return zoneStore.values().stream().filter(row -> row.tenantId() == tenantId)
                                .limit(limit).toList();
                    }

                    @Override
                    public CursorPage<com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow> page(
                            long tenantId, PublicId campus, String cursor, int limit) {
                        return new CursorPage<>(List.of(), null, false);
                    }

                    @Override
                    public boolean existsByName(long tenantId, String name) {
                        return zoneStore.values().stream()
                                .anyMatch(row -> row.tenantId() == tenantId && row.name().equals(name));
                    }
                };
        ErrandOrder paid = paid(placed());
        var zoneService = new ErrandCampusZoneService(zoneRepo, time, UnitOfWork.passthrough());

        // 订单创建后才暂停该区域，存量订单仍在；开放窗口设在别处（22:00~次日 06:00 跨零点），
        // T0（08:00）不在其中，因此新骑手受理动作应被挡住。
        zoneService.upsert(TENANT, null, campusId, "夜班专区", 1320, 360, true, systemOperator);
        service.setCampusZoneService(zoneService);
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

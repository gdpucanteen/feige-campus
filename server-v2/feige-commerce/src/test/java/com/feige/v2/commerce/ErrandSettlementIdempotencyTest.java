package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.commerce.application.ErrandFundsPreview.Action;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.AcceptErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminComplete;
import com.feige.v2.commerce.application.ErrandApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.DeclareRiderDefault;
import com.feige.v2.commerce.application.ErrandApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.ErrandApplicationService.PlaceErrandOrder;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordDelivery;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordPickup;
import com.feige.v2.commerce.application.ErrandApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.ErrandApplicationService.RefundRejection;
import com.feige.v2.commerce.application.ErrandApplicationService.ScanQuery;
import com.feige.v2.commerce.application.ErrandApplicationService.SettlementReceipt;
import com.feige.v2.commerce.application.ErrandApplicationService.OpenDispute;
import com.feige.v2.commerce.application.ErrandApplicationService.ResolveDispute;
import com.feige.v2.commerce.application.ErrandApplicationService.TimeoutKind;
import com.feige.v2.commerce.application.ErrandApplicationService.TimeoutTask;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderEligibility.Decision;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.event.EventKind;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 跑腿状态机与骑手收益结算幂等测试（V4）。
 *
 * <p>核心断言只有一个方向：无论重放多少次，同一订单的 {@code RIDER_EARNING} 结算命令只有一条，
 * 且它的 {@code businessEventId} 稳定为 {@code <orderId>:RIDER_EARNING}；交易域从不表达"骑手余额"。
 *
 * <p>V4 起"用户确认完成"入口移除：完成只经三种方式（收货码/自动完结/管理员），本测试的完成路径
 * 走 {@code finishReceiptCodeCompletion}（收货码）与 {@code adminComplete}（管理员），
 * 与生产入口一一对应；送达按 REQUIRED 证据策略先提交阶段证据（媒体来自可编程的媒体事实替身）。
 */
class ErrandSettlementIdempotencyTest {

    private static final long TENANT = 77L;
    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");
    private static final Money FEE = Money.ofCnyMinor(2_000L);
    private static final Duration ACCEPTANCE_WINDOW = Duration.ofHours(2);
    private static final int FEE_BASIS_POINTS = 300;
    /**
     * 与状态机测试同参数的合法 V4 策略快照：证据两阶段各 REQUIRED 1 张，自动完结 48h。
     * V147 起接单窗口、抽成与违约比例都取订单快照：违约 10%（1_000）是本类断言 ¥2.00 扣款的前提。
     */
    private static final ErrandFulfillmentPolicy V4_POLICY = new ErrandFulfillmentPolicy(1,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            30, 48, 5, 180, 7, false, (int) ACCEPTANCE_WINDOW.toMinutes(), 120, 240, FEE_BASIS_POINTS, 1_000);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
    private final CommerceFakes.Payments payments = new CommerceFakes.Payments();
    private final CommerceFakes.Riders riders = new CommerceFakes.Riders(5, 5_000);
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
    private final AtomicInteger sequence = new AtomicInteger();

    private final CommercePolicy policy = new CommercePolicy(
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), ACCEPTANCE_WINDOW,
            Duration.ofDays(1), Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4),
            200, FEE_BASIS_POINTS, 1_000, Duration.ofHours(6),
            Duration.ofMinutes(10), PublicId.random());

    private final ErrandEvidenceService evidenceService = new ErrandEvidenceService(orders, evidence, media,
            idempotency, identifiers, time, UnitOfWork.passthrough());
    private final ErrandLocationService locationService = new ErrandLocationService(orders, locations,
            idempotency, time, UnitOfWork.passthrough(), ErrandLocationService.LocationThresholds.defaults());
    private final ErrandReceiptCodeService receiptCodeService = new ErrandReceiptCodeService(orders,
            receiptCodeStore, codec, idempotency, time, UnitOfWork.passthrough(), displayCipher);

    private final ErrandApplicationService service = new ErrandApplicationService(orders, settlements, payments,
            riders, notifications, idempotency, events, audit, identifiers, time, policy,
            UnitOfWork.passthrough(), evidenceService, locationService, receiptCodeService, disputes,
            phoneWindows, new CommerceFakes.RiderProfiles(), new CommerceFakes.SecondhandOrders());

    private final ActiveTenant publisher = tenant(publisherId, ActorRole.STUDENT);
    private final ActiveTenant rider = tenant(riderId, ActorRole.STUDENT);
    private final ActiveTenant admin = tenant(PublicId.random(), ActorRole.SCHOOL_ADMIN);

    @Test
    void cancelPlanPredictsActualOriginalPayerRefundWithoutIssuingATicket() {
        ErrandOrder paid = paid(placed());
        var quote = paid.refundOnAbort();
        assertThat(quote.rule()).isEqualTo(ErrandOrder.RefundTicketRule.NEW_ON_EXECUTION);
        assertThat(quote.originalTicket()).isNull();
        assertThat(paid.pendingRefundTicket()).isNull();
        var cancelled = service.cancel(new CancelErrand(TENANT, paid.orderId(), ErrandCloseKind.USER_CANCEL,
                null, "取消", "t"), publisher);
        var refund = settlements.acceptedOf(SettlementKind.ESCROW_REFUND).getFirst();
        assertThat(cancelled.paymentState()).isEqualTo(quote.paymentState());
        assertThat(refund.amount()).isEqualTo(quote.remaining());
        assertThat(refund.businessEventId()).isEqualTo(cancelled.refundEventId(cancelled.pendingRefundTicket()));
        assertThat(cancelled.refundOnAbort().originalTicket()).isEqualTo(cancelled.pendingRefundTicket());
    }
    @Test
    void completedEarningCanBeQuotedBeforeResolvingAnAccount() {
        ErrandOrder delivered = deliver(accept(paid(placed())));
        service.adminComplete(new AdminComplete(TENANT, delivered.orderId(), true, "AP-COMPLETE",
                "人工完结", "t"), admin);
        var completed = orders.findByIdInTenant(delivered.orderId(), TENANT).orElseThrow();
        var submitted = settlements.acceptedOf(SettlementKind.RIDER_EARNING).getFirst();
        for (Action action : List.of(Action.ESCROW_RELEASE,Action.ORDER_FORCE_COMPLETE)) {
            var quote = service.previewFunds(completed,action,null,admin);
            assertThat(quote.legs().getFirst().amount()).isEqualTo(submitted.amount());
            assertThat(quote.legs().getFirst().eventId()).isEqualTo(submitted.businessEventId());
        }
        // 预览输入只有聚合，不分配或假造骑手账户。
        assertThat(completed.earningForSettlement()).isEqualTo(submitted.amount());
        assertThat(completed.riderEarningEventId()).isEqualTo(submitted.businessEventId());
    }
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("并发收货码完成只有一次状态迁移，且只产生一条 RIDER_EARNING 结算命令")
    void concurrentCompletionEmitsExactlyOneRiderEarningCommand(boolean completedBeforeRace) throws Exception {
        ErrandOrder delivered = deliver(accept(paid(placed())));
        if (completedBeforeRace) {
            service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", rider,
                    key("complete-before-race"), "t");
        }
        int threads = 16;
        List<ErrorCode> failures = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger submissions = new AtomicInteger();

        runConcurrently(threads, index -> {
            try {
                service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", rider,
                        key("complete-" + index), "t");
                submissions.incrementAndGet();
            } catch (V2Exception failure) {
                failures.add(failure.errorCode());
            }
        });

        // 状态机只前进一次：完成动作的审计与迁移都只有一条
        assertThat(audit.withAction("errand.complete")).hasSize(1);
        assertThat(submissions.get()).isGreaterThanOrEqualTo(1);
        assertThat(failures).hasSize(threads - submissions.get());
        // 竞争失败只允许 CAS 冲突；读到已完成状态则幂等重放，所有调用成功也是合法结果。
        assertThat(failures).allSatisfy(code -> assertThat(code).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
        if (completedBeforeRace) {
            assertThat(submissions.get()).isEqualTo(threads);
            assertThat(failures).isEmpty();
        }

        List<SettlementCommand> earnings = settlements.acceptedOf(SettlementKind.RIDER_EARNING);
        assertThat(earnings).hasSize(1);
        assertThat(earnings.get(0).businessEventId()).isEqualTo(delivered.orderId().value() + ":RIDER_EARNING");
        // 20.00 元订单、3% 平台抽成 → 骑手实得 19.40 元；付款账户留空由账本从担保侧记账
        assertThat(earnings.get(0).amount()).isEqualTo(Money.ofCnyMinor(1_940L));
        assertThat(earnings.get(0).aggregateType()).isEqualTo("errand_order");
        assertThat(earnings.get(0).aggregateId()).isEqualTo(delivered.orderId());
        assertThat(earnings.get(0).payeeAccountId()).isNotNull();
        assertThat(earnings.get(0).payerAccountId()).isNull();
        assertThat(events.countOf(EventKind.SETTLEMENT_REQUESTED)).isEqualTo(1);
        assertThat(orders.findById(delivered.orderId()).orElseThrow().orderState())
                .isEqualTo(ErrandOrderState.COMPLETED_MANUAL);
    }

    @Test
    @DisplayName("重复完成与重复投递都幂等：同一命令、同一幂等键，回执只生效一次")
    void repeatedCompletionAndRedeliveryStayIdempotent() {
        ErrandOrder delivered = deliver(accept(paid(placed())));

        SettlementSubmission first = service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321",
                rider, key("complete-same"), "t").submission();
        SettlementSubmission replay = service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321",
                rider, key("complete-same"), "t").submission();
        SettlementSubmission third = service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321",
                rider, key("complete-same"), "t").submission();

        assertThat(replay.command().businessEventId()).isEqualTo(first.command().businessEventId());
        assertThat(third.command().businessEventId()).isEqualTo(first.command().businessEventId());
        assertThat(third.outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isEqualTo(3);
        assertThat(events.countOf(EventKind.SETTLEMENT_REQUESTED)).isEqualTo(1);
        assertThat(audit.withAction("errand.complete")).hasSize(1);

        ErrandOrder settled = service.recordSettlementResult(new SettlementReceipt(TENANT, delivered.orderId(),
                first.command().businessEventId(), true, "入账回执", "t"));
        assertThat(settled.settlementState()).isEqualTo(SettlementState.SETTLED);
        assertThat(settled.orderState()).isEqualTo(ErrandOrderState.COMPLETED_MANUAL);
        assertThat(notifications.sent())
                .filteredOn(notice -> notice.templateKey().equals("errand.settlement.done"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(riderId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(delivered.orderId());
                });
        assertDenied(() -> service.recordSettlementResult(new SettlementReceipt(TENANT, delivered.orderId(),
                first.command().businessEventId(), true, "重复回执", "t")), ErrorCode.SETTLEMENT_ALREADY_DONE);

        // 已入账后再点完成：只重放同一条命令，绝不产生第二笔
        SettlementSubmission afterSettlement = service.finishReceiptCodeCompletion(TENANT, delivered.orderId(),
                "4321", rider, key("complete-after"), "t").submission();
        assertThat(afterSettlement.command().businessEventId()).isEqualTo(first.command().businessEventId());
        assertThat(afterSettlement.outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);
        assertThat(notifications.sent()).isNotEmpty();
    }

    @Test
    @DisplayName("完成重放前先判骑手身份：同租户非参与方不能借重放读详情或触发结算（ER-2）")
    void completedReplayRequiresRiderIdentity() {
        ErrandOrder delivered = deliver(accept(paid(placed())));
        service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", rider, key("complete"), "t");
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isEqualTo(1);

        // 同租户的无关学生：订单已完成时的重放分支会直接返回详情并重投收益命令，
        // 所以身份校验必须排在这个分支之前
        ActiveTenant stranger = tenant(PublicId.random(), ActorRole.STUDENT);
        assertDenied(() -> service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", stranger,
                key("stranger"), "t"), ErrorCode.ACCESS_DENIED);
        // 发布者同样不能提交收货码：提交是骑手动作，发布者走 GET /receipt-code 查看
        assertDenied(() -> service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", publisher,
                key("publisher"), "t"), ErrorCode.ACCESS_DENIED);

        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING))
                .as("越权调用不得产生新的结算投递").isEqualTo(1);
        // 骑手本人重放仍然照常幂等回放
        assertThat(service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", rider,
                key("rider-replay"), "t").submission().outcome()).isEqualTo(Outcome.DUPLICATE);
    }

    @Test
    @DisplayName("管理员强制放款：重投同一幂等键的收益命令、重复回 DUPLICATE、未完成订单点名拒绝")
    void adminForceReleaseReplaysEarningWithTheSameIdempotencyKey() {
        ErrandOrder delivered = deliver(accept(paid(placed())));

        // 未完成订单没有"担保可放"：放款入口拒绝并点名管理员人工完结，不代做完成
        assertDenied(() -> service.releaseEarning(new ErrandApplicationService.ReleaseEarning(TENANT,
                delivered.orderId(), "AP-EARLY", "提前放款", "t"), admin),
                ErrorCode.CONTENT_STATE_TRANSITION_DENIED);
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isZero();

        service.adminComplete(new AdminComplete(TENANT, delivered.orderId(), true, "AP-COMPLETE", "人工完结",
                "t"), admin);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);

        SettlementSubmission first = service.releaseEarning(new ErrandApplicationService.ReleaseEarning(TENANT,
                delivered.orderId(), "AP-ESCROW-1", "结算卡住，人工放款", "t"), admin);
        SettlementSubmission replay = service.releaseEarning(new ErrandApplicationService.ReleaseEarning(TENANT,
                delivered.orderId(), "AP-ESCROW-2", "再点一次", "t"), admin);

        assertThat(first.outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(replay.outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(replay.command().businessEventId()).isEqualTo(delivered.orderId().value() + ":RIDER_EARNING");
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING))
                .as("强制放款重放绝不产生第二笔入账").hasSize(1);
        assertThat(audit.withAction("errand.escrow-release")).hasSize(2);
        // 审批引用缺失在领域侧就拒绝（与其它资金强动作同一道闸）
        assertDenied(() -> service.releaseEarning(new ErrandApplicationService.ReleaseEarning(TENANT,
                delivered.orderId(), null, "没有审批", "t"), admin), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);
        assertThat(audit.withAction("errand.escrow-release")).hasSize(2);
    }

    @Test
    @DisplayName("并发抢单只有一名骑手成功，落败方拿到 ERRAND_ALREADY_TAKEN")
    void onlyOneRiderWinsTheAcceptRace() throws Exception {
        ErrandOrder paid = paid(placed());
        List<PublicId> candidates = IntStream.range(0, 8).mapToObj(index -> PublicId.random()).toList();
        candidates.forEach(candidate -> riders.decide(candidate, Decision.ELIGIBLE));
        AtomicInteger winners = new AtomicInteger();
        List<ErrorCode> codes = Collections.synchronizedList(new ArrayList<>());

        runConcurrently(candidates.size(), index -> {
            PublicId candidate = candidates.get(index);
            try {
                service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"),
                        tenant(candidate, ActorRole.STUDENT));
                winners.incrementAndGet();
            } catch (V2Exception failure) {
                codes.add(failure.errorCode());
            }
        });

        assertThat(winners.get()).isEqualTo(1);
        assertThat(codes).hasSize(candidates.size() - 1);
        assertThat(codes).containsOnly(ErrorCode.ERRAND_ALREADY_TAKEN);
        ErrandOrder stored = orders.findById(paid.orderId()).orElseThrow();
        assertThat(stored.orderState()).isEqualTo(ErrandOrderState.ACCEPTED);
        assertThat(candidates).contains(stored.riderId());
        assertThat(events.countOf(EventKind.ERRAND_ACCEPTED)).isEqualTo(1);
        assertThat(audit.withAction("errand.accept")).hasSize(1);
    }

    @Test
    @DisplayName("资质不符的骑手接不到单；伪造或陈旧资质凭证也被聚合拒绝")
    void ineligibleRiderCannotTakeTheOrder() {
        ErrandOrder highBar = service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 9, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "九号宿舍楼", "体育馆",
                "CATERING", null, null, FEE, V4_POLICY, "t"), publisher, key("place-highbar"));
        riders.decide(riderId, Decision.ELIGIBLE);
        ErrandOrder paidHighBar = paid(highBar);
        assertDenied(() -> service.accept(new AcceptErrand(TENANT, paidHighBar.orderId(), consent(), "t"),
                rider), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);

        ErrandOrder paid = paid(placed());
        riders.decide(riderId, Decision.RIDER_BANNED);
        assertDenied(() -> service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        riders.decide(riderId, Decision.DISTANCE_EXCEEDED);
        assertDenied(() -> service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        riders.decide(riderId, Decision.ELIGIBLE);

        // 即使调用方递上"看起来合格"的凭证，聚合也复核归属与时间窗
        Supervision riderSupervision = Supervision.byParty(riderId, ActorRole.STUDENT, "接单", time.now());
        assertDenied(() -> paid.accept(new ErrandOrder.RiderAcceptance(riderId, time.now()),
                        grant(PublicId.random(), riderId, campusId, TENANT, paid.paidAt(), time.now()),
                        consent(), riderSupervision, paid.orderState(), paid.version()),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertDenied(() -> paid.accept(new ErrandOrder.RiderAcceptance(riderId, time.now()),
                        grant(paid.orderId(), riderId, campusId, TENANT, paid.paidAt().minus(Duration.ofDays(1)),
                                time.now()), consent(), riderSupervision, paid.orderState(), paid.version()),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertDenied(() -> paid.accept(new ErrandOrder.RiderAcceptance(riderId, time.now()),
                        grant(paid.orderId(), riderId, PublicId.random(), TENANT, paid.paidAt(), time.now()),
                        consent(), riderSupervision, paid.orderState(), paid.version()),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertDenied(() -> paid.accept(new ErrandOrder.RiderAcceptance(riderId, time.now()),
                        grant(paid.orderId(), PublicId.random(), campusId, TENANT, paid.paidAt(), time.now()),
                        consent(), riderSupervision, paid.orderState(), paid.version()),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertDenied(() -> paid.accept(new ErrandOrder.RiderAcceptance(riderId, time.now()),
                        grant(paid.orderId(), riderId, campusId, TENANT + 1, paid.paidAt(), time.now()),
                        consent(), riderSupervision, paid.orderState(), paid.version()),
                ErrorCode.TENANT_MISMATCH);
        // 冒名顶替：凭证是别人的（actor 与被核验骑手不一致 → ACCESS_DENIED）
        assertDenied(() -> paid.accept(new ErrandOrder.RiderAcceptance(riderId, time.now()),
                        grant(paid.orderId(), riderId, campusId, TENANT, paid.paidAt(), time.now()),
                        consent(),
                        Supervision.byParty(PublicId.random(), ActorRole.STUDENT, "接单", time.now()),
                        paid.orderState(), paid.version()), ErrorCode.ACCESS_DENIED);
        assertThat(orders.findById(paid.orderId()).orElseThrow().orderState()).isEqualTo(ErrandOrderState.PAID);
    }

    @Test
    @DisplayName("接单后被封禁的骑手无法靠重放或补偿入账，解封后按同一幂等键恢复")
    void bannedRiderCannotBeSettledByReplayOrCompensation() {
        ErrandOrder delivered = deliver(accept(paid(placed())));
        riders.decide(riderId, Decision.RIDER_BANNED);

        // 完成事实先落（不可变），收益命令在入账前资质复核处被拒：订单停在 SETTLEMENT_REQUESTED
        assertDenied(() -> service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", rider,
                        key("complete-banned"), "t"), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).isEmpty();
        assertThat(events.countOf(EventKind.SETTLEMENT_REQUESTED)).isZero();

        ErrandOrder completed = orders.findById(delivered.orderId()).orElseThrow();
        assertThat(completed.orderState()).isEqualTo(ErrandOrderState.COMPLETED_MANUAL);
        assertThat(completed.settlementState()).isEqualTo(SettlementState.SETTLEMENT_REQUESTED);

        time.advance(Duration.ofMinutes(30));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 20));
        assertThat(due.items()).hasSize(1);
        assertDenied(() -> service.applyTimeout(due.items().get(0), "t"), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).isEmpty();

        riders.decide(riderId, Decision.ELIGIBLE);
        service.applyTimeout(due.items().get(0), "t");
        List<SettlementCommand> earnings = settlements.acceptedOf(SettlementKind.RIDER_EARNING);
        assertThat(earnings).hasSize(1);
        assertThat(earnings.get(0).businessEventId()).isEqualTo(completed.orderId().value() + ":RIDER_EARNING");
        // 被拒期间一条命令都没投出去；解封后重投一次即成功，事件也只广播一次
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isEqualTo(1);
        assertThat(events.countOf(EventKind.SETTLEMENT_REQUESTED)).isEqualTo(1);
    }

    @Test
    @DisplayName("P0-03 完成单售后退款在途时，SETTLEMENT_SUBMIT 扫描不得重投骑手收益")
    void settlementScanDoesNotReplayRiderEarningWhileAfterSaleRefundInFlight() {
        ErrandOrder delivered = deliver(accept(paid(placed())));
        service.finishReceiptCodeCompletion(TENANT, delivered.orderId(), "4321", rider, key("p03-complete"), "t");
        ErrandOrder completed = orders.findById(delivered.orderId()).orElseThrow();

        // 放款失败：钱回到担保户，settlement=SETTLEMENT_FAILED —— 这正是重投扫描会命中并补投的形状
        service.recordSettlementResult(new SettlementReceipt(TENANT, completed.orderId(),
                completed.orderId().value() + ":RIDER_EARNING", false, "渠道拒绝", "t"));
        assertThat(notifications.sent())
                .filteredOn(notice -> notice.templateKey().equals("errand.settlement.failed"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(riderId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(completed.orderId());
                });
        // 售后裁决支持用户：同一笔担保资金派生一笔在途退款（ER-3 允许的出口，钱正等退回用户）
        service.openPostCompletionDispute(new OpenDispute(TENANT, completed.orderId(), "DAMAGED",
                "商品破损", "t"), publisher);
        ErrandOrder upheld = service.resolvePostCompletionDispute(new ResolveDispute(TENANT,
                completed.orderId(), true, "复核成立", "AP-P03", "售后裁决", "t"), admin);
        assertThat(upheld.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isEqualTo(1);

        // 重投窗口到：扫描命中这条完成单。此前 completed 分支只判 SETTLED，退款在途也照样再投一次
        // 骑手收益 ⇒ 同一笔担保资金两头出账（用户的退款在路上，骑手又收一遍）。
        time.advance(Duration.ofMinutes(11));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 20));
        TimeoutTask task = due.items().stream()
                .filter(candidate -> candidate.orderId().equals(completed.orderId()))
                .findFirst().orElseThrow();
        assertThat(service.applyTimeout(task, "t")).isEmpty();

        // 收益命令一条都没多投，已接受的也只有一条；订单事实不动，退款仍在途
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isEqualTo(1);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);
        ErrandOrder after = orders.findById(completed.orderId()).orElseThrow();
        assertThat(after.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(after.settlementState()).isEqualTo(SettlementState.SETTLEMENT_FAILED);

        // 退款回执落地后仍不得放款：钱已全额退回用户，骑手收益属平台赔付口径，不在本聚合。
        // 扫描仍会把这条结算未完成的单列出来（队列谓词按 settlement 事实筛），但一分都不能投出去。
        service.confirmRefund(new RefundReceipt(TENANT, completed.orderId(), upheld.pendingRefundTicket(),
                FEE, "msg-p03-settle", "t"));
        time.advance(Duration.ofMinutes(11));
        CursorPage<TimeoutTask> afterRefund = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT,
                new ScanQuery(null, 20));
        for (TimeoutTask candidate : afterRefund.items()) {
            if (candidate.orderId().equals(completed.orderId())) {
                assertThat(service.applyTimeout(candidate, "t")).isEmpty();
            }
        }
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isEqualTo(1);
    }

    @Test
    @DisplayName("P1-5 中止单的在途退款会被重投扫描命中并按同一幂等键持续重投，回执落地即停扫")
    void refundInFlightOnCancelledOrderIsRetriedUntilItsReceiptLands() {
        // 取消/过期/违约回退在改状态的同一步就把工单号登记进聚合并把退款推上退回路。但"登记工单"
        // 与"命令投递成功"之间会崩，投递本身也会被资金上下文拒绝（账户冻结等）——只扫完成态的旧谓词
        // 让这些退款永远停在 REFUND_REQUESTED：用户的钱扣了却退不回来，而且没有任何东西会再试。
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, paid(placed()).orderId(),
                ErrandCloseKind.USER_CANCEL, null, "临时不寄了", "t"), publisher);
        PublicId ticket = cancelled.pendingRefundTicket();
        assertThat(ticket).isNotNull();
        assertThat(cancelled.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(cancelled.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        String refundEventId = cancelled.refundEventId(ticket);

        // 重投延迟未到：本轮一分钱都不该动（延迟是给资金上下文留的恢复窗口）
        assertThat(service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 20)).items())
                .isEmpty();

        // 真实拒绝发生在资金 worker：先路由应用层拒绝回执，再把队列行置为 REJECTED。
        rejectRefund(cancelled, ticket, "settlement-REJECTED");
        assertThat(notifications.sent())
                .filteredOn(notice -> notice.templateKey().equals("errand.refund.failed"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(publisherId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(cancelled.orderId());
                });
        time.advance(Duration.ofMinutes(11));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 20));
        assertThat(due.items()).extracting(TimeoutTask::orderId).containsExactly(cancelled.orderId());

        // 异步被拒不改订单事实（不 commit、不写状态迁移审计），扫描按同一幂等键把 REJECTED 行复位重排。
        // 但**被拒这件事本身要留痕**（P1-5 方向 1）：订单事实不动 ≠ 什么都不记——
        // 此前只有 RIDER_DEBIT 写审计，退款被拒"一个字都不留"，而 REJECTED 是正常返回、不抛异常
        // ⇒ 失败账/退避/死信（P1-4）那条观测面只收异常、也看不到它，这笔钱全过程无痕。
        int beforeRejected = settlements.submissionCount(SettlementKind.ESCROW_REFUND);
        ErrandOrder stillPending = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(stillPending.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(stillPending.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(stillPending.pendingRefundTicket()).isEqualTo(ticket);
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND)).isEqualTo(beforeRejected + 1);
        assertThat(audit.withAction("errand.settlement-submit"))
                .as("重放不改任何事实，因此不写状态迁移审计").isEmpty();
        assertThat(audit.withAction("errand.refund-rejected"))
                .as("被拒要留订单级痕迹；此刻仍在重投窗口内，用普通记码")
                .singleElement()
                .satisfies(move -> assertThat(move.aggregateId()).isEqualTo(cancelled.orderId()));

        // 资金上下文恢复 ⇒ 同一幂等键重投，队列去重，绝不出第二笔
        settlements.allow(refundEventId);
        service.applyTimeout(due.items().get(0), "t");
        List<String> refundKeys = settlements.submissions().stream()
                .filter(command -> command.kind() == SettlementKind.ESCROW_REFUND)
                .map(SettlementCommand::businessEventId).distinct().toList();
        assertThat(refundKeys).containsExactly(refundEventId);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);

        // 回执落地 ⇒ 工单释放、付款态落终态，这条扫描自然不再命中（否则每 30s 空转一次）
        ErrandOrder refunded = service.confirmRefund(new RefundReceipt(TENANT, cancelled.orderId(), ticket, FEE,
                "refund-receipt", "t"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(refunded.pendingRefundTicket()).isNull();
        time.advance(Duration.ofMinutes(11));
        assertThat(service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 20)).items())
                .isEmpty();
    }

    @Test
    @DisplayName("P1-5 方向 3：重投超出 settlementRetryWindow 后被拒改记超窗码，但重投不停、仍能自愈")
    void refundRejectionsPastRetryWindowAreRecordedAsOverWindowWithoutStoppingReplay() {
        // settlementRetryWindow（夹具里 6h）此前是全仓零消费的旋钮：报告点名的既有漂移。
        // 接上它的同时必须保住一条：**重投不停**。账户冻结/解冻这类失败会在恢复后自行生效，
        // 把"超窗"实现成"不再重投"会把一次可自愈的故障永久变成人工工单。
        // 所以窗口只改审计记码（可见性），不改扫描谓词（行为）。
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, paid(placed()).orderId(),
                ErrandCloseKind.USER_CANCEL, null, "临时不寄了", "t"), publisher);
        PublicId ticket = cancelled.pendingRefundTicket();
        String refundEventId = cancelled.refundEventId(ticket);
        rejectRefund(cancelled, ticket, "settlement-REJECTED");

        // 窗口内：普通记码
        time.advance(Duration.ofMinutes(11));
        CursorPage<TimeoutTask> inside = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 20));
        assertThat(inside.items()).extracting(TimeoutTask::orderId).containsExactly(cancelled.orderId());
        ErrandOrder requeued = service.applyTimeout(inside.items().get(0), "t").orElseThrow();
        assertThat(audit.withAction("errand.refund-rejected")).hasSize(1);
        assertThat(audit.withAction("errand.refund-rejected-over-window")).isEmpty();

        // 越过窗口（基准取订单自身的取消时刻，与扫描的 settlementReplayDeadline 同源）
        time.advance(Duration.ofHours(6));
        CursorPage<TimeoutTask> past = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 20));
        assertThat(past.items()).as("超窗不改扫描谓词：这条单仍然被扫到").extracting(TimeoutTask::orderId)
                .containsExactly(cancelled.orderId());
        // 第二次 worker 拒绝发生在超窗之后：先记超窗审计，再由扫描复位重排。
        rejectRefund(requeued, ticket, "settlement-REJECTED");
        int before = settlements.submissionCount(SettlementKind.ESCROW_REFUND);
        ErrandOrder replayed = service.applyTimeout(past.items().get(0), "t").orElseThrow();
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND)).as("仍然真的重投了")
                .isEqualTo(before + 1);
        assertThat(replayed.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(audit.withAction("errand.refund-rejected-over-window"))
                .as("超窗后被拒改用独立记码，供运维一次数出存量").singleElement();
        assertThat(audit.withAction("errand.refund-rejected")).as("窗口内的那条仍在，未被改写").hasSize(1);

        // 资金上下文恢复：超窗之后依然自愈（这是"只改记码、不改行为"的验收点）
        settlements.allow(refundEventId);
        service.applyTimeout(past.items().get(0), "t");
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
    }

    @Test
    @DisplayName("P1-5 违约扣回被拒仍记 errand.rider-debit，不被退款记码覆盖")
    void riderDebitRejectionKeepsItsOwnAuditCode() {
        // 两种被拒共用 submit(...) 这一条出口，只有记码不同：扣回被拒不影响用户退款（退款命令
        // 已独立投递），退款被拒则直接关系到用户能不能拿回钱——两者的运维跟进路径完全不同，
        // 合并成一个码会让"退款被拒"的量被扣回噪声淹没。
        ErrandOrder accepted = accept(paid(placed()));
        settlements.reject(accepted.riderDebitEventId());
        service.declareRiderDefault(new DeclareRiderDefault(TENANT, accepted.orderId(),
                "TICKET-BREACH-REJ", "骑手爽约", "t"), admin);

        assertThat(audit.withAction("errand.rider-debit")).as("扣回被拒记自己的码").singleElement();
        assertThat(audit.withAction("errand.refund-rejected")).as("退款那笔被受理，不该记成被拒").isEmpty();
        assertThat(audit.withAction("errand.refund-rejected-over-window")).isEmpty();
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_DEBIT)).isEmpty();
    }

    @Test
    @DisplayName("P1-5 同一条重投扫描按订单事实分流：完成单重投放款、中止单重投退款，互不串道")
    void settlementRetryBranchesByOrderFactWithoutCrossing() {
        ErrandOrder completed = service.finishReceiptCodeCompletion(TENANT,
                deliver(accept(paid(placed()))).orderId(), "4321", rider, key("complete-branch"), "t").order();
        assertThat(completed.settlementState()).isEqualTo(SettlementState.SETTLEMENT_REQUESTED);
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, paid(placed()).orderId(),
                ErrandCloseKind.USER_CANCEL, null, "临时不寄了", "t"), publisher);

        time.advance(Duration.ofMinutes(11));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 20));
        assertThat(due.items()).extracting(TimeoutTask::orderId)
                .containsExactlyInAnyOrder(completed.orderId(), cancelled.orderId());

        int earnings = settlements.submissionCount(SettlementKind.RIDER_EARNING);
        int refunds = settlements.submissionCount(SettlementKind.ESCROW_REFUND);
        for (TimeoutTask task : due.items()) {
            // 每条被扫到的单都必须被处理（返回空即"扫描命中了却什么都不做"，等于漏单）
            assertThat(service.applyTimeout(task, "t")).isPresent();
        }
        // 完成单只多一条收益重投、中止单只多一条退款重投：分流没有串道（否则会给取消单放款、
        // 或给完成单退款，都是同一笔担保金两头出账）
        assertThat(settlements.submissionCount(SettlementKind.RIDER_EARNING)).isEqualTo(earnings + 1);
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND)).isEqualTo(refunds + 1);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
    }

    @Test
    @DisplayName("骑手违约回退：用户退款 + 一次骑手扣回，重复声明与他人触发被拒绝")
    void riderDefaultRefundsUserAndDebitsRiderExactlyOnce() {
        ErrandOrder accepted = accept(paid(placed()));
        var defaultPreview = service.previewFunds(accepted, Action.ERRAND_RIDER_DEFAULT, null, admin);
        ErrandOrder defaulted = service.declareRiderDefault(new DeclareRiderDefault(TENANT, accepted.orderId(),
                "TICKET-BREACH-1", "骑手爽约", "t"), admin);

        assertThat(defaulted.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(defaultPreview.target()).isEqualTo(defaulted.orderState());
        assertThat(defaultPreview.legs()).extracting(leg -> leg.amount())
                .containsExactly(settlements.acceptedOf(SettlementKind.ESCROW_REFUND).getFirst().amount(),
                        settlements.acceptedOf(SettlementKind.RIDER_DEBIT).getFirst().amount());
        assertThat(defaultPreview.legs().getLast().eventId())
                .isEqualTo(settlements.acceptedOf(SettlementKind.RIDER_DEBIT).getFirst().businessEventId());
        assertThat(defaulted.closeKind()).isEqualTo(ErrandCloseKind.RIDER_DEFAULT);
        assertThat(defaulted.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(defaulted.riderDebitAmount()).isEqualTo(Money.ofCnyMinor(200L));
        assertThat(defaulted.riderEarning()).isNull();
        assertThat(defaulted.settlementState()).isEqualTo(SettlementState.NOT_SETTLED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_DEBIT)).hasSize(1);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_DEBIT).get(0).businessEventId())
                .isEqualTo(accepted.orderId().value() + ":RIDER_DEBIT");
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).isEmpty();

        assertDenied(() -> service.declareRiderDefault(new DeclareRiderDefault(TENANT, accepted.orderId(),
                "TICKET-BREACH-2", "再扣一次", "t"), admin), ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        ErrandOrder other = accept(paid(placed()));
        assertDenied(() -> service.declareRiderDefault(new DeclareRiderDefault(TENANT, other.orderId(), null,
                "没有审批引用", "t"), admin), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);
        assertDenied(() -> service.declareRiderDefault(new DeclareRiderDefault(TENANT, other.orderId(),
                "TICKET-BREACH-3", "骑手自述", "t"), rider), ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("P0-F 跑腿侧：中止派生的在途退款不能被后台换个工单号再审一次；回执对上才释放")
    void abortedRefundInFlightCannotBeApprovedAgainUnderAnotherTicket() {
        // 跑腿的退款比二手更早出生：取消/过期/违约回退任一中止动作都会直接把钱推上退回路。
        // 原来 ErrandOrder#approveRefund 收下工单号就丢掉，refundCommand 又按调用方给的号算幂等键
        // ⇒ 后台"强制退款"每点一次（每次一个新审批引用）就多一条 ESCROW_REFUND，全按毛额过校验。
        ErrandOrder paid = paid(placed());
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, paid.orderId(),
                ErrandCloseKind.USER_CANCEL, null, "临时不寄了", "t"), publisher);
        assertThat(cancelled.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        PublicId ticket = cancelled.pendingRefundTicket();
        assertThat(ticket).as("退款在这一步出生，工单号必须登记进聚合").isNotNull();
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);

        assertDenied(() -> service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), PublicId.random(),
                FEE, "APPROVAL-AGAIN", "管理员再退一次", "t"), admin), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND))
                .as("被拒的审核不得留下第二条退款命令").hasSize(1);
        assertDenied(() -> service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), PublicId.random(),
                FEE, "refund-wrong-ticket", "t")), ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        // 出账咽喉单独打一次：不经过审核，任何调用方换个工单号都拿不到第二条命令。
        assertDenied(() -> cancelled.refundCommand(PublicId.random(), FEE, time.now(), "t"),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(cancelled.refundCommand(ticket, FEE, time.now(), "t").amount()).isEqualTo(FEE);

        // 同一张工单重放＝"审核已提交、命令未投递"崩溃窗口的人工补投：幂等键相同 ⇒ 队列判 DUPLICATE。
        SettlementSubmission replay = service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), ticket,
                FEE, "APPROVAL-REPLAY", "补投同一条", "t"), admin);
        assertThat(replay.outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);

        ErrandOrder refunded = service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), ticket, FEE,
                "refund-right-ticket", "t"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(refunded.refundedAmount()).isEqualTo(FEE);
        assertThat(refunded.pendingRefundTicket()).as("回执落地即释放在途工单").isNull();
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.refund.final"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(publisherId);
                    assertThat(notice.tenantId()).isEqualTo(TENANT);
                    assertThat(notice.relatedId()).isEqualTo(paid.orderId());
                });
        service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), ticket, FEE,
                "refund-right-ticket", "t"));
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.refund.final"))
                .hasSize(1);
    }

    @Test
    @DisplayName("外币的退款金额按非法请求拒绝，不让 Money 的币种断言冒成 500")
    void foreignCurrencyRefundAmountIsAnInvalidRequestNotAnInternalError() {
        // 后台"强制退款"直接拿请求体的 currency 造 Money（V2AdminOrderController#requireAmount），
        // 而领域里第一处碰到它的是 `!amount.isGreaterThan(refundable())`——Money 的同币种要求
        // 抛的是 IllegalArgumentException，落进全局兜底就是 500：一个填错币种的点击看起来像服务端故障。
        ErrandOrder order = paid(placed());
        ErrandOrder cancelled = service.cancel(new CancelErrand(TENANT, order.orderId(),
                ErrandCloseKind.USER_CANCEL, null, "临时不寄了", "t"), publisher);
        PublicId ticket = cancelled.pendingRefundTicket();
        assertThat(ticket).as("同工单号才能走到金额校验这一步").isNotNull();

        assertDenied(() -> service.approveRefund(new ApproveRefund(TENANT, order.orderId(), ticket,
                Money.ofMinor(2_000L, "USD"), "APPROVAL-USD", "外币退款", "t"), admin),
                ErrorCode.VALIDATION_FAILED);
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND))
                .as("被拒的外币审核不得留下第二条退款命令").isEqualTo(1);
        // 同工单号的本币审核仍然放行（幂等键去重，不是第二次出账）。
        assertThat(service.approveRefund(new ApproveRefund(TENANT, order.orderId(), ticket, FEE,
                "APPROVAL-CNY", "本币补投", "t"), admin).outcome()).isEqualTo(Outcome.DUPLICATE);
    }

    @Test
    @DisplayName("未付款与无人接单超时都会关闭订单并退回资金（V4：CANCELLED + close_kind），绝不留在 PAID")
    void timeoutsExpireOrdersAndReturnFunds() {
        ErrandOrder unpaid = placed();
        ErrandOrder paid = paid(placed());

        time.advance(ACCEPTANCE_WINDOW.plus(Duration.ofMinutes(5)));
        CursorPage<TimeoutTask> unpaidDue = service.dueTimeouts(TimeoutKind.PAYMENT_TIMEOUT, new ScanQuery(null, 10));
        CursorPage<TimeoutTask> acceptedDue = service.dueTimeouts(TimeoutKind.ACCEPTANCE_TIMEOUT,
                new ScanQuery(null, 10));
        assertThat(unpaidDue.items()).extracting(TimeoutTask::orderId).containsExactly(unpaid.orderId());
        assertThat(acceptedDue.items()).extracting(TimeoutTask::orderId).containsExactly(paid.orderId());

        ErrandOrder expiredUnpaid = service.applyTimeout(unpaidDue.items().get(0), "t").orElseThrow();
        assertThat(expiredUnpaid.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(expiredUnpaid.closeKind()).isEqualTo(ErrandCloseKind.EXPIRED_NO_PAYMENT);
        assertThat(expiredUnpaid.paymentState()).isEqualTo(PaymentState.UNPAID);

        ErrandOrder expiredPaid = service.applyTimeout(acceptedDue.items().get(0), "t").orElseThrow();
        assertThat(expiredPaid.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(expiredPaid.closeKind()).isEqualTo(ErrandCloseKind.EXPIRED_NO_RIDER);
        assertThat(expiredPaid.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
        assertDenied(() -> service.accept(new AcceptErrand(TENANT, expiredPaid.orderId(), consent(), "t"),
                rider), ErrorCode.ERRAND_ALREADY_TAKEN);
        assertThat(service.applyTimeout(acceptedDue.items().get(0), "t")).isEmpty();
    }

    @Test
    @DisplayName("支付超时窗口读完后台热值：调短后跑腿 UNPAID 单按新窗口关单（不再吃启动期 30 分钟）")
    void paymentTimeoutFollowsHotWindow() {
        ErrandOrder unpaid = placed();
        // 后台把 paymentWindowMinutes 改成 10 分钟；静态 CommercePolicy 仍是启动值 30 分钟
        service.setTradeDeadlines(new com.feige.v2.commerce.domain.support.TradeDeadlineSource() {
            @Override
            public java.util.Optional<Duration> paymentWindow() {
                return java.util.Optional.of(Duration.ofMinutes(10));
            }

            @Override
            public java.util.Optional<Duration> shipmentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> buyerAutoConfirmWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> refundApproveWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> ratingWindow() {
                return java.util.Optional.empty();
            }
        });

        // 9 分钟：还在 10 分钟窗口内，扫描不得提前出任务（防"一接线就立刻关"的过度到期）
        time.advance(Duration.ofMinutes(9));
        assertThat(service.dueTimeouts(TimeoutKind.PAYMENT_TIMEOUT, new ScanQuery(null, 10)).items())
                .as("9 分钟未到热值窗口，不该出任务").isEmpty();

        time.advance(Duration.ofMinutes(6));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.PAYMENT_TIMEOUT, new ScanQuery(null, 10));
        assertThat(due.items()).extracting(TimeoutTask::orderId).containsExactly(unpaid.orderId());
        assertThat(due.items().get(0).deadline()).isEqualTo(T0.plus(Duration.ofMinutes(10)));
        // 读侧与扫描同源：发布者看到的"请于 X 前支付"必须就是扫描真正动手的时刻
        assertThat(service.paymentDeadline(unpaid)).contains(T0.plus(Duration.ofMinutes(10)));

        ErrandOrder expired = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(expired.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
        assertThat(expired.closeKind()).isEqualTo(ErrandCloseKind.EXPIRED_NO_PAYMENT);
    }

    @Test
    @DisplayName("后台把支付超时设成 0（不自动关单）时，跑腿扫描不产生任务、单子继续挂着等付款")
    void paymentTimeoutClosedMeansNoAutoClose() {
        ErrandOrder unpaid = placed();
        service.setTradeDeadlines(new com.feige.v2.commerce.domain.support.TradeDeadlineSource() {
            @Override
            public java.util.Optional<Duration> paymentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> shipmentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> buyerAutoConfirmWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> refundApproveWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> ratingWindow() {
                return java.util.Optional.empty();
            }
        });

        // 远超静态 30 分钟：窗口关闭就不能兜底成默认值，也不能偷偷沿用启动值
        time.advance(Duration.ofHours(3));
        assertThat(service.dueTimeouts(TimeoutKind.PAYMENT_TIMEOUT, new ScanQuery(null, 10)).items()).isEmpty();
        // 关窗时读侧也不能给出截止：不给发布者播一个到点什么都不会发生的倒计时
        assertThat(service.paymentDeadline(unpaid)).isEmpty();
        assertThat(orders.findById(unpaid.orderId()).orElseThrow().orderState())
                .isEqualTo(ErrandOrderState.UNPAID);
    }

    @Test
    @DisplayName("送达后确认到期自动完结（COMPLETED_AUTO）并按同一幂等键结算；金额不符的支付通知被拒")
    void deliveredAutoCompleteAndNoticeValidation() {
        ErrandOrder waiting = placed();
        PublicId forged = PublicId.random();
        payments.recordPayment(forged, waiting.orderId(), TENANT, FEE.add(Money.ofCnyMinor(50L)), payerAccount,
                holdingAccount, time.now());
        assertDenied(() -> service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, waiting.orderId(),
                forged, FEE, "payment-forged", "t")), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH);
        assertDenied(() -> service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, waiting.orderId(),
                PublicId.random(), FEE, "payment-unknown", "t")), ErrorCode.PAYMENT_CALLBACK_UNKNOWN_ORDER);
        assertThat(orders.findById(waiting.orderId()).orElseThrow().paymentState()).isEqualTo(PaymentState.UNPAID);

        ErrandOrder delivered = deliver(accept(paid(waiting)));
        assertThat(delivered.orderState()).isEqualTo(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION);
        // 送达即生成收货码事实（哈希 + 展示密文），且自动完结截止 = 送达 + 快照 48h
        assertThat(receiptCodeStore.peek(delivered.orderId())).isPresent();
        assertThat(service.dueTimeouts(TimeoutKind.CONFIRMATION_TIMEOUT, new ScanQuery(null, 10)).items())
                .isEmpty();

        time.advance(Duration.ofHours(48).plusMinutes(1));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.CONFIRMATION_TIMEOUT, new ScanQuery(null, 10));
        assertThat(due.items()).hasSize(1);
        ErrandOrder completed = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(completed.orderState()).isEqualTo(ErrandOrderState.COMPLETED_AUTO);
        assertThat(completed.settlementState()).isEqualTo(SettlementState.SETTLEMENT_REQUESTED);
        assertThat(settlements.acceptedOf(SettlementKind.RIDER_EARNING)).hasSize(1);
        assertThat(audit.withAction("errand.auto-complete")).singleElement().satisfies(move -> {
            assertThat(move.operatorRole()).isEqualTo(ActorRole.FINANCE_OPERATOR);
            // 审批引用即自动完结 job 标识（auto-<orderId>），与完成事实里的 jobId 同源可对账
            assertThat(move.approvalRef()).startsWith("auto-");
            assertThat(move.orderStateTo()).isEqualTo(ErrandOrderState.COMPLETED_AUTO.name());
        });
        // 到期自动完结后管理员再点"完结"：只重放同一条命令，不产生第二笔结算
        SettlementSubmission replay = service.adminComplete(new AdminComplete(TENANT, completed.orderId(), true,
                "AP", "管理员再完结", "t"), admin).submission();
        assertThat(replay.outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(replay.command().businessEventId()).isEqualTo(completed.orderId().value() + ":RIDER_EARNING");
        assertThat(audit.withAction("errand.auto-complete")).hasSize(1);
    }

    // ------------------------------------------------------------------ 夹具

    /** 复刻 worker 的「先路由拒绝回执、后标记队列 REJECTED」顺序。 */
    private void rejectRefund(ErrandOrder order, PublicId ticketId, String reason) {
        String eventId = order.refundEventId(ticketId);
        ErrandOrder rejected = service.refundRejected(new RefundRejection(TENANT, order.orderId(), ticketId,
                eventId, reason, "t"));
        assertThat(rejected.version()).as("拒绝回执不提交订单状态迁移").isEqualTo(order.version());
        assertThat(rejected.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.markRejected(eventId, reason)).isTrue();
        assertThat(settlements.queueState(eventId)).isEqualTo("REJECTED");
    }

    private void runConcurrently(int threads, java.util.function.IntConsumer body) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        IntStream.range(0, threads).forEach(index -> pool.submit(() -> {
            ready.countDown();
            try {
                go.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            body.accept(index);
        }));
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        go.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
    }

    private ErrandOrder placed() {
        return service.placeOrder(new PlaceErrandOrder(TENANT, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, V4_POLICY, "t"), publisher, key("place"));
    }

    private ErrandOrder paid(ErrandOrder order) {
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, order.orderId(), TENANT, order.fee(), payerAccount, holdingAccount,
                time.now());
        return service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, order.orderId(), paymentId,
                order.fee(), "payment-" + sequence.incrementAndGet(), "t"));
    }

    /** 接单携带定位同意 + 首点（V4 强制定位）：同意时刻与接单时钟同源。 */
    private ErrandOrder.LocationConsent consent() {
        Instant at = time.now();
        return new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", at, 30.658601D, 104.063361D, 20, at);
    }

    private ErrandOrder accept(ErrandOrder paid) {
        riders.decide(riderId, Decision.ELIGIBLE);
        return service.accept(new AcceptErrand(TENANT, paid.orderId(), consent(), "t"), rider);
    }

    /** 取货 → 送达（REQUIRED 证据各提交一张合格媒体；送达后进入待确认并生成收货码）。 */
    private ErrandOrder deliver(ErrandOrder accepted) {
        submitStageEvidence(accepted, ErrandEvidenceStage.PICKUP);
        service.markPickedUp(new RecordPickup(TENANT, accepted.orderId(), "oss://proof/pickup-1", "已取货", "t"),
                rider);
        submitStageEvidence(accepted, ErrandEvidenceStage.DELIVERY);
        return service.markDelivered(new RecordDelivery(TENANT, accepted.orderId(), "oss://proof/deliver-1",
                "已送达", "t"), rider);
    }

    private void submitStageEvidence(ErrandOrder order, ErrandEvidenceStage stage) {
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-" + mediaId.value());
        evidenceService.submit(new EvidenceSubmission(TENANT, order.orderId(), stage, List.of(mediaId),
                time.now(), "t"), rider, key("evidence-" + stage.name().toLowerCase() + "-"
                + sequence.incrementAndGet()));
    }

    private RiderEligibility grant(PublicId orderId, PublicId candidate, PublicId grantedCampus, long grantedTenant,
                                   Instant evaluatedAt, Instant serviceAt) {
        return new RiderEligibility(candidate, orderId, grantedTenant, grantedCampus, 5, 1, 800, 5_000,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), serviceAt, evaluatedAt,
                Decision.ELIGIBLE, null);
    }

    private IdempotencyKey key(String scope) {
        return IdempotencyKey.of(String.format("%s-%06d", scope, sequence.incrementAndGet()));
    }

    private ActiveTenant tenant(PublicId actorId, ActorRole role) {
        return new ActiveTenant(actorId, TENANT, TENANT, role, 1L, Set.of());
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }
}

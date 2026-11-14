package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandCompletionMethod;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandLocationStatus;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderServiceDay;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.support.TradeDeadlineSource;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandDisputeRepository;
import com.feige.v2.commerce.port.ErrandLocationRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandPhoneWindowRepository;
import com.feige.v2.commerce.port.ErrandReceiptCodeRepository;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

import static com.feige.v2.commerce.application.ErrandApplicationService.*;

/**
 * 跑腿应用服务「completion」簇（R-14 拆分，行为不变）。
 * <p>非 Spring Bean：由 {@link ErrandApplicationService} 构造器内部装配；
 * 事务/幂等/状态机/事件/异常码与拆分前逐字一致，公开方法由门面同名委托。
 */
final class ErrandCompletionService extends ErrandServiceSupport {

    private final ErrandApplicationService owner;

    ErrandCompletionService(ErrandApplicationService owner) {
        super(owner);
        this.owner = owner;
    }


    // ------------------------------------------------------------------ 完成（三种方式，事实不可变）

    /**
     * 完成 + 结算的内部入口：完成迁移必须经由三种完成方式之一
     * （{@link #finishReceiptCodeCompletion} / {@link #adminComplete} / {@link #attemptAutoCompletion}），
     * 结算投递分两步，中间崩溃由 {@link TimeoutKind#SETTLEMENT_SUBMIT} 按同一幂等键重投。
     */
    private CompletionResult settleCompleted(ErrandOrder completed, Supervision supervision, String traceId) {
        publish(EventKind.ERRAND_SETTLEMENT_DUE, completed, traceId,
                new SettlementDuePayload(completed.orderId(), completed.riderId(),
                        completed.riderEarning().minor()));
        return new CompletionResult(completed, submitEarning(completed, supervision, traceId));
    }


    /**
     * 收货码完成的核心编排（command 携带原码仅供本方法核验）。
     *
     * <p>核验失败（错误码 / 锁定）也必须把计数与锁定<b>提交落库</b>：所以失败不在事务内就地抛异常
     * （那会连带回滚 {@code recordFailedAttempt}，使生产环境里"错满 N 次锁定"永不触发、4 位码可被
     * 枚举，P1-38），而是把核验结论带出事务、在事务提交之后再抛。成功路径仍是一个原子事务。
     */
    public CompletionResult finishReceiptCodeCompletion(long tenantId, PublicId orderId, String code,
                                                        ActiveTenant actor, IdempotencyKey idempotencyKey,
                                                        String traceId) {
        CodeAttemptOutcome outcome = unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(tenantId, orderId);
            requireSubmittingRider(order, actor);
            if (order.orderState().completed()) {
                Supervision replay = Supervision.byParty(actor.actorId(), actor.role(), "收货码完成重放", time.now());
                return CodeAttemptOutcome.completed(new CompletionResult(order,
                        submitEarning(order, replay, traceId)));
            }
            ErrandReceiptCodeService.Verification verification;
            try {
                verification = receiptCodes.verify(tenantId, orderId, code, actor.actorId(), idempotencyKey);
            } catch (V2Exception failure) {
                // A competing completion can commit between the initial load and receipt-code verification.
                // Treat that completed state as an idempotent replay instead of leaking a state-machine
                // denial from the verification sub-use-case.
                ErrandOrder current = load(tenantId, orderId);
                if (failure.errorCode() == ErrorCode.TRADE_STATE_TRANSITION_DENIED
                        && current.orderState().completed()) {
                    Supervision replay = Supervision.byParty(actor.actorId(), actor.role(), "收货码完成并发重放",
                            time.now());
                    return CodeAttemptOutcome.completed(new CompletionResult(current,
                            submitEarning(current, replay, traceId)));
                }
                throw failure;
            }
            if (verification.outcome() != ErrandReceiptCodeService.Verification.Outcome.VERIFIED) {
                // 不抛：让计数/锁定在本事务提交；拒绝在事务之外发出。
                return CodeAttemptOutcome.rejected(verification);
            }
            Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手收货码完成", time.now());
            ErrandOrder completed = order.completeByReceiptCode(rider, true, riderEarningOf(order),
                    evidenceSummary(tenantId, orderId), order.orderState(), order.version());
            commit(order, completed, ACTION_COMPLETE, rider, traceId);
            onCompleted(completed, traceId);
            return CodeAttemptOutcome.completed(settleCompleted(completed, rider, traceId));
        });
        if (outcome.failure() != null) {
            ErrandReceiptCodeService.Verification failure = outcome.failure();
            throw failure.outcome() == ErrandReceiptCodeService.Verification.Outcome.LOCKED
                    ? ErrorCode.ERRAND_RECEIPT_CODE_LOCKED.of("收货码已锁定，请联系客服")
                    : ErrorCode.ERRAND_RECEIPT_CODE_INVALID.of("收货码不正确，剩余次数 "
                            + failure.remainingAttempts());
        }
        return outcome.completion();
    }


    /**
     * 收货码的提交人必须是订单当前骑手本人——与 {@code ErrandReceiptCodeService#verify}
     * 里那条判据逐字同源，在这里再判一次是因为<b>顺序</b>：
     *
     * <p>完成重放分支（订单已是终态时直接返回详情 + 重投收益命令）跑在核验之前，如果本校验排在
     * 它后面，同租户的任意已登录用户只要猜到订单 id，就能拿到这条订单的完整详情、并触发一次
     * 结算命令重投。收益命令本身按 {@code <orderId>:RIDER_EARNING} 幂等键去重，钱不会重复，
     * 但"越权读详情"与"越权触发资金投递"两件事都已经发生（ER-2）。
     */
    private static void requireSubmittingRider(ErrandOrder order, ActiveTenant actor) {
        Invariant.check(order.riderId() != null && order.riderId().equals(actor.actorId()),
                ErrorCode.ACCESS_DENIED, "只有接单骑手可以提交收货码");
    }


    /** 收货码核验结论的载体：失败也必须先提交计数，故不能就地抛异常（见 P1-38）。 */
    private record CodeAttemptOutcome(CompletionResult completion,
                                      ErrandReceiptCodeService.Verification failure) {

        static CodeAttemptOutcome completed(CompletionResult completion) {
            return new CodeAttemptOutcome(completion, null);
        }

        static CodeAttemptOutcome rejected(ErrandReceiptCodeService.Verification failure) {
            return new CodeAttemptOutcome(null, failure);
        }
    }


    /** 管理员人工完结（capability + 审批引用 + 原因强制）。 */
    public CompletionResult adminComplete(AdminComplete command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            if (order.orderState().completed()) {
                Supervision replay = supervisionFor(actor, reason(command.reason(), "管理员人工完结重放"),
                        command.approvalRef());
                return new CompletionResult(order, submitEarning(order, replay, command.traceId()));
            }
            Supervision admin = supervisionFor(actor, reason(command.reason(), "管理员人工完结"),
                    command.approvalRef());
            ErrandOrder completed = order.completeByAdmin(admin, command.capabilityOk(),
                    riderEarningOf(order), evidenceSummary(command.tenantId(), command.orderId()),
                    order.orderState(), order.version());
            commit(order, completed, ACTION_ADMIN_COMPLETE, admin, command.traceId());
            onCompleted(completed, command.traceId());
            return settleCompleted(completed, admin, command.traceId());
        });
    }


    /**
     * 系统自动完结：到期扫描入口。资格在执行时按当前事实重估（不依赖创建时的缓存）；
     * 任一条件失败写明确阻断原因并进入救援队列，成功的写 {@code SYSTEM_AUTO_CONFIRM} 完成事实。
     */
    public Optional<ErrandOrder> attemptAutoCompletion(TimeoutTask task, String traceId) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(task.tenantId(), task.orderId());
            if (!order.orderState().awaitingConfirmation()) {
                return Optional.empty();
            }
            Instant now = time.now();
            boolean deadlineDue = order.autoCompleteDeadlineAt() != null
                    && !now.isBefore(order.autoCompleteDeadlineAt());
            var evidenceEvaluation = evidenceService.evaluate(order.tenantId(), order.orderId(),
                    ErrandEvidenceStage.PICKUP).transitionMayContinue()
                    && evidenceService.evaluate(order.tenantId(), order.orderId(),
                    ErrandEvidenceStage.DELIVERY).transitionMayContinue();
            boolean locationHealthy = locationHealthy(order);
            boolean disputeOpen = order.dispute().status().open();
            boolean refundInFlight = order.paymentState() == PaymentState.REFUND_REQUESTED;
            // 风险门槛走单一真源（P3-28）：MEDIUM 及以上阻断，除非快照带明确豁免；CRITICAL 即使豁免也不放行。
            boolean riskAllowsAutoCompletion =
                    !order.riskLevel().blocksAutoCompletion(order.policy().riskExempt());
            if (deadlineDue && evidenceEvaluation && locationHealthy && !disputeOpen && !refundInFlight
                    && riskAllowsAutoCompletion) {
                return Optional.of(autoComplete(order, traceId));
            }
            ErrandAutoCompletionBlockReason reason = evaluateBlockReason(deadlineDue, disputeOpen,
                    evidenceEvaluation, locationHealthy, refundInFlight, order);
            if (reason != ErrandAutoCompletionBlockReason.NONE
                    && reason != order.blockReason()) {
                Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                        "auto-complete blocked: " + reason.name(), task.kind().name() + ":" + order.orderId(),
                        now);
                ErrandOrder blocked = order.recordBlockReason(reason, system, order.orderState(), order.version());
                commit(order, blocked, ACTION_AUTO_COMPLETE, system, traceId);
                publish(EventKind.ERRAND_AUTO_COMPLETION_BLOCKED, blocked, traceId,
                        new AutoCompletionBlockedPayload(order.orderId(), reason.name(), null));
                notify(order.publisherId(), blocked, "errand.auto-completion.blocked");
                return Optional.of(blocked);
            }
            return Optional.empty();
        });
    }


    private ErrandOrder autoComplete(ErrandOrder order, String traceId) {
        String jobId = "auto-" + order.orderId().value();
        Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                "自动完结：待确认到期且无阻断", jobId, time.now());
        ErrandOrder completed = order.completeBySystem(system, jobId,
                evidenceSummary(order.tenantId(), order.orderId()), riderEarningOf(order),
                true, order.dispute().status().open(), true, locationHealthy(order),
                order.paymentState() == PaymentState.REFUND_REQUESTED, order.orderState(), order.version());
        commit(order, completed, ACTION_AUTO_COMPLETE, system, traceId);
        onCompleted(completed, traceId);
        // 与收货码/管理员完成同一条出口：立即投递收益命令（幂等键唯一），
        // 投递前崩溃由 SETTLEMENT_SUBMIT 超时按同一键重投，不会双入账。
        settleCompleted(completed, system, traceId);
        publish(EventKind.ERRAND_AUTO_COMPLETED, completed, traceId,
                new AutoCompletionBlockedPayload(completed.orderId(), "NONE", jobId));
        notify(order.publisherId(), completed, "errand.auto-completed");
        notify(completed.riderId(), completed, "errand.auto-completed");
        return completed;
    }


    private static ErrandAutoCompletionBlockReason evaluateBlockReason(boolean deadlineDue, boolean disputeOpen,
                                                                       boolean evidenceOk, boolean locationOk,
                                                                       boolean refundInFlight, ErrandOrder order) {
        if (!deadlineDue) {
            return ErrandAutoCompletionBlockReason.NONE;
        }
        if (disputeOpen) {
            return ErrandAutoCompletionBlockReason.USER_DISPUTE;
        }
        if (refundInFlight) {
            return ErrandAutoCompletionBlockReason.REFUND_PENDING;
        }
        if (!evidenceOk) {
            return ErrandAutoCompletionBlockReason.EVIDENCE_INCOMPLETE;
        }
        if (!locationOk) {
            return ErrandAutoCompletionBlockReason.LOCATION_ANOMALY;
        }
        // 与完结门槛同一判据（单一真源，P3-28）：此处能走到说明门槛已失败，故只可能是 HIGH_RISK 这一档；
        // 词表只有一个 HIGH_RISK，MEDIUM/HIGH/CRITICAL 三档在此共用同一标签（见报告 P3-28 二）。
        if (order.riskLevel().blocksAutoCompletion(order.policy().riskExempt())) {
            return ErrandAutoCompletionBlockReason.HIGH_RISK;
        }
        return ErrandAutoCompletionBlockReason.NONE;
    }


    private boolean locationHealthy(ErrandOrder order) {
        var summary = locationService.summary(order.tenantId(), order.orderId(), systemViewer(order.tenantId()));
        if (summary.status() == null) {
            return true;
        }
        return switch (ErrandLocationStatus.valueOf(summary.status())) {
            case ACTIVE, STOPPED, CONSENT_REQUIRED -> true;
            case STALE, JUMP_DETECTED, NETWORK_UNAVAILABLE -> false;
        };
    }


    /** 完成后联动：手机号展示窗口落库（按快照分钟数）+ 成长体系积分接线。 */
    private void onCompleted(ErrandOrder completed, String traceId) {
        ErrandFulfillmentPolicy snapshot = completed.policy();
        phoneWindows.upsert(new ErrandPhoneWindowRepository.Window(completed.orderId(), completed.tenantId(),
                "PARTICIPANTS", completed.completedAt(),
                completed.completedAt().plusSeconds(snapshot.phoneVisibleMinutes() * 60L), null, 1L));
        // 成长体系：跑腿完成 +10 给骑手。onCompleted 只在"首次完成迁移"路径调用（收货码/管理员/系统自动），
        // 重放分支不进入这里，天然幂等。读 owner.growth（后置注入），不读本簇构造时拷贝的 NOOP 快照。
        // 注：原"按时/超时信用分加减"随 user_credit（V115）整体下线，这里只保留积分接线。
        com.feige.v2.kernel.growth.GrowthEventPort growth = owner.growth;
        if (completed.riderId() != null) {
            growth.awardPoints(completed.riderId(), "ERRAND_COMPLETE", "errand:" + completed.orderId().value());
        }
    }


    // ------------------------------------------------------------------ 超时扫描

    /**
     * 待支付关闭窗口（V186）：每次扫描都问热供值，{@link Optional#empty()} = 后台设成"不自动关单"。
     *
     * <p>未接线（{@code tradeDeadlines == null}）才回落静态 {@code CommercePolicy} 的 30 分钟——
     * 这与二手侧 {@code SecondhandListingReadService#paymentDeadline} 是同一套口径，两个扫描共用一个键，
     * 不能一个读热值、一个读启动快照（那样运营改数字只对二手生效，跑腿的单永远挂到启动值）。
     */
    private Optional<Duration> paymentWindow() {
        // 必须读 owner 字段：本簇在构造时由超类"拷贝"了一份字段快照，后置注入只更新 owner，
        // 读 this.tradeDeadlines 会永远拿到装配那一刻的 null（V172 的 secondhandFeeSnapshots 同一个坑）。
        TradeDeadlineSource source = owner.tradeDeadlines;
        return source == null
                ? Optional.of(policy.timeouts().paymentWindow())
                : source.paymentWindow();
    }

    public CursorPage<TimeoutTask> dueTimeouts(TimeoutKind kind, ScanQuery query) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(query, "query");
        Instant now = time.now();
        return switch (kind) {
            case PAYMENT_TIMEOUT -> {
                // 窗口关闭（设置 0）时这一轮不产生任何任务：不是"用默认窗口兜底"，而是明确不自动关单
                Optional<Duration> window = paymentWindow();
                yield window.isEmpty() ? new CursorPage<>(List.of(), null, false)
                        : toTasks(orders.findAwaitingPaymentBefore(now.minus(window.get()),
                        query.cursor(), query.limit()), kind,
                        order -> order.createdAt().plus(window.get()));
            }
            // 接单/取货/送达三个窗口取订单快照（V147），谓词按行算：改配置只影响新单。
            case ACCEPTANCE_TIMEOUT -> toTasks(orders.findAcceptanceOverdue(now, query.cursor(), query.limit()),
                    kind, ErrandOrder::acceptanceDeadline);
            case PICKUP_TIMEOUT -> toTasks(orders.findPickupOverdue(now, query.cursor(), query.limit()),
                    kind, ErrandOrder::pickupDeadline);
            case DELIVERY_TIMEOUT -> toTasks(orders.findDeliveryOverdue(now, query.cursor(), query.limit()),
                    kind, ErrandOrder::deliveryDeadline);
            case CONFIRMATION_TIMEOUT -> toTasks(orders.findAwaitingConfirmationBefore(now, query.cursor(),
                    query.limit()), kind, ErrandOrder::autoCompleteDeadlineAt);
            case SETTLEMENT_SUBMIT -> toTasks(orders.findAwaitingSettlementBefore(
                    now.minus(policy.settlementRetryDelay()), query.cursor(), query.limit()), kind,
                    order -> settlementReplayDeadline(order, policy.settlementRetryDelay()));
        };
    }


    /**
     * 资金命令重投的任务截止（P1-5）：完成单看完成时刻，中止单看取消时刻——两条路各自的事实基准。
     * 返回 {@code null} 的任务被 {@link #toTasks} 丢弃，所以这里"哪条路都不是"就老实返回 null，
     * 不能让某一侧的 null 基准冒成 NPE 把整轮扫描打断。
     */
    private static Instant settlementReplayDeadline(ErrandOrder order, Duration retryDelay) {
        Instant base = order.completedAt() != null ? order.completedAt() : order.cancelledAt();
        return base == null ? null : base.plus(retryDelay);
    }


    public Optional<ErrandOrder> applyTimeout(TimeoutTask task, String traceId) {
        Objects.requireNonNull(task, "task");
        return switch (task.kind()) {
            case PAYMENT_TIMEOUT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                // 第二道闸与扫描同源（V186）：热值与扫描不一致时这里会静默放过，正是"改了不生效"的成因
                Optional<Duration> window = paymentWindow();
                if (window.isEmpty() || order.orderState() != ErrandOrderState.UNPAID
                        || !deadlineReached(order.createdAt().plus(window.get()))) {
                    return Optional.empty();
                }
                Supervision system = systemSupervision(task);
                ErrandOrder expired = order.expire(ErrandCloseKind.EXPIRED_NO_PAYMENT,
                        order.abortsIntoRefund() ? identifiers.nextPublicId() : null, system,
                        order.orderState(), order.version());
                commit(order, expired, ACTION_EXPIRE, system, traceId);
                submitRemainingRefund(expired, system, traceId);
                notifyBroadcast(expired, "errand.order.expired");
                return Optional.of(expired);
            });
            case ACCEPTANCE_TIMEOUT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                if (order.orderState() != ErrandOrderState.PAID || order.riderId() != null
                        || !deadlineReached(order.acceptanceDeadline())) {
                    return Optional.empty();
                }
                Supervision system = systemSupervision(task);
                ErrandOrder expired = order.expire(ErrandCloseKind.EXPIRED_NO_RIDER,
                        order.abortsIntoRefund() ? identifiers.nextPublicId() : null, system,
                        order.orderState(), order.version());
                commit(order, expired, ACTION_EXPIRE, system, traceId);
                submitRemainingRefund(expired, system, traceId);
                notifyBroadcast(expired, "errand.order.expired");
                return Optional.of(expired);
            });
            case PICKUP_TIMEOUT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                if (order.orderState() != ErrandOrderState.ACCEPTED || order.riderId() == null
                        || !deadlineReached(order.pickupDeadline())) {
                    return Optional.empty();
                }
                // 货从未离开发布者 ⇒ 自动全额退款无歧义；同时把 P2-30 的违约回退链接上
                // "自动触发"这半边（此前只有管理员手动入口）。
                return Optional.of(applyRiderDefault(task.tenantId(), task.orderId(), systemSupervision(task),
                        traceId));
            });
            case DELIVERY_TIMEOUT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                if (order.orderState() != ErrandOrderState.PICKED_UP || order.riderId() == null
                        || !deadlineReached(order.deliveryDeadline())) {
                    return Optional.empty();
                }
                // 不做任何资金动作：货可能已经在骑手手上送过一遍，"自动退款"会与"其实已送到"冲突。
                // 该做的只有一件事——把单从"没人知道的卡死"变成"救援队列里最高优先级的一条"。
                openDeliveryOverdueRescue(order, task);
                return Optional.of(order);
            });
            case CONFIRMATION_TIMEOUT -> attemptAutoCompletion(task, traceId);
            case SETTLEMENT_SUBMIT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                if (order.orderState().completed()) {
                    if (order.settlementState() == SettlementState.SETTLED) {
                        return Optional.empty();
                    }
                    // 完成单也可能背着在途/已落的退款（售后裁决支持用户，ER-3）。担保户是全校共用池，
                    // 这笔钱要么退用户要么给骑手，不能两头出：退款在路上或已经退过，收益补投一律停手，
                    // 等人工/赔付口径裁决（此前只判 SETTLED，退款在途照样再投一遍骑手收益）。
                    if (order.paymentState() == PaymentState.REFUND_REQUESTED || order.paymentState().refunded()) {
                        return Optional.empty();
                    }
                    return Optional.of(replaySettlement(order, systemSupervision(task), traceId));
                }
                // 中止单的在途退款与完成单的收益放款共用这一条扫描（P1-5）：命令都造好了、都在等资金
                // 上下文回执，重投语义也完全一样——按同一幂等键再投一次。这里必须严格复述谓词：
                // 任何"看起来像但要退不出去"的单（无工单号/已退完）都干净跳过，不把异常抛给调度器。
                if (order.paymentState() == PaymentState.REFUND_REQUESTED
                        && order.pendingRefundTicket() != null && order.refundable().isPositive()) {
                    return Optional.of(replayRefund(order, systemSupervision(task), traceId));
                }
                return Optional.empty();
            });
        };
    }


    // ------------------------------------------------------------------ 私有

    private Supervision systemSupervision(TimeoutTask task) {
        return Supervision.bySystem(policy.systemOperatorId(),
                "timeout:" + task.kind().name(), task.kind().name() + ":" + orderKey(task), time.now());
    }


    /** 到点判定：与扫描同一时钟；截止缺席（义务未发生）不算到点。 */
    private boolean deadlineReached(Instant deadline) {
        return deadline != null && !time.now().isBefore(deadline);
    }


    private static String orderKey(TimeoutTask task) {
        return task.orderId().value();
    }


    /**
     * 送达超时的人工救援（P1-15）：把订单升成 CRITICAL 层 SLA 任务交给管理员裁决。
     *
     * <p>三个刻意的取舍：
     * <ul>
     *   <li><b>一次给到 CRITICAL</b>：升级轴只能由人工推进，本告警没有升级者。若先落在 BREACH，
     *       "可以升级"就只是纸面能力，这条单会一直躺在中优先级里；</li>
     *   <li><b>同单同类型唯一（{@code uk_sla_task_dedupe}）</b>：每轮扫描都会重复命中同一条卡死订单，
     *       去重让"重复告警不重复建任务"，也让本方法天然幂等——重复命中只是读一次既有行；</li>
     *   <li><b>重复扫描是刻意的</b>：这些单本来就该持续出现在救援面上，直到有人处置。
     *       谓词是状态 + 时刻，处置结果（取消/违约回退/人工完结）会改状态，谓词随之不再命中。</li>
     * </ul>
     */
    private void openDeliveryOverdueRescue(ErrandOrder order, TimeoutTask task) {
        ErrandSlaTaskService service = owner.slaTasks;
        if (service == null) {
            throw ErrorCode.INTERNAL_ERROR.of("送达超时告警无处可去：SLA 救援任务服务未注入订单 "
                    + order.orderId() + "（P1-15 的 DELIVERY_TIMEOUT 依赖装配根后置注入）");
        }
        Instant deadline = order.deliveryDeadline();
        service.openTask(order.tenantId(), order.orderId(), ErrandSlaTaskKind.DELIVERY_OVERDUE,
                ErrandSlaLayer.CRITICAL, deadline, null, policy.systemOperatorId());
    }


    private CursorPage<TimeoutTask> toTasks(CursorPage<ErrandOrder> page, TimeoutKind kind,
                                            Function<ErrandOrder, Instant> deadline) {
        List<TimeoutTask> tasks = page.items().stream()
                .map(order -> new TimeoutTask(order.orderId(), order.tenantId(), kind, deadline.apply(order)))
                .filter(task -> task.deadline() != null)
                .toList();
        return new CursorPage<>(tasks, page.nextCursor(), page.hasMore());
    }
}

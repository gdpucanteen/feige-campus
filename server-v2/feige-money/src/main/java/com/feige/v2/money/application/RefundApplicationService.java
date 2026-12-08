package com.feige.v2.money.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.payment.RefundState;
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.CompensationCaseRepository;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.GatewayUnavailableException;
import com.feige.v2.money.port.IdempotentCommandRepository;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.PaymentOrderRepository;
import com.feige.v2.money.port.RefundOrderRepository;

/**
 * 退款用例：受理（划资金到待退科目）→ 渠道出款 → 确认/失败重试/人工补偿。
 *
 * <p>资金事实拆成三段、各有确定性幂等键，任何一段重放都不会多扣多退：
 * <pre>
 *   refund:&lt;id&gt;:reserve   来源账户 -X，待退科目 +X（用户立刻花不掉这笔钱）
 *   refund:&lt;id&gt;:payout    待退科目 -X，备付金 -X（真实出金）
 *   refund:&lt;id&gt;:restore   reserve 的红冲（渠道失败，资金划回来源账户）
 * </pre>
 *
 * <p>超付防护：先 CAS 迁移退款单（同一退款单的并发确认只有一个赢家），再对支付订单做
 * {@code refundedAmount + X <= paid} 的条件更新，最后才落出金分录。
 */
public class RefundApplicationService {

    private static final String RESOURCE_REFUND = "refund_order";
    private static final String RESOURCE_PAYMENT_ORDER = "payment_order";
    /** 乐观锁冲突后的重读次数；超出即认为存在持续竞争，交给上层 worker 重放。 */
    private static final int MAX_CAS_ATTEMPTS = 5;

    private final PaymentOrderRepository orders;
    private final RefundOrderRepository refunds;
    private final CompensationCaseRepository cases;
    private final IdempotentCommandRepository idempotency;
    private final LedgerApplicationService ledger;
    private final PaymentGatewayPort gateway;
    private final DomainEventPublisher events;
    private final DurableJobPort jobs;
    private final AuditTrailPort audit;
    private final MoneyPolicy policy;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private final MoneyIdGenerator ids;

    public RefundApplicationService(PaymentOrderRepository orders, RefundOrderRepository refunds,
                                    CompensationCaseRepository cases, IdempotentCommandRepository idempotency,
                                    LedgerApplicationService ledger, PaymentGatewayPort gateway,
                                    DomainEventPublisher events, DurableJobPort jobs, AuditTrailPort audit,
                                    MoneyPolicy policy, UnitOfWork unitOfWork, TimeProvider time,
                                    MoneyIdGenerator ids) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.cases = Objects.requireNonNull(cases, "cases");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.events = Objects.requireNonNull(events, "events");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    /** 担保型支付的判据：入账账户是平台担保户，或业务类型属于担保型（二手/跑腿）。 */
    private static boolean isEscrowBacked(PaymentOrder order, LedgerAccountType payeeType) {
        if (payeeType == LedgerAccountType.PLATFORM_ESCROW) {
            return true;
        }
        if (order.bizType() == null) {
            return false;
        }
        return com.feige.v2.contracts.money.PaymentBizType.SECONDHAND.name().equals(order.bizType())
                || com.feige.v2.contracts.money.PaymentBizType.ERRAND.name().equals(order.bizType());
    }

    /**
     * 公开自助退款的受理面：钱必须落在**付款人本人的钱包**里。
     *
     * <p>只拦担保户不够：会员费落在全校共用的 {@code VIP_LIABILITY} 池（bizType=VIP，
     * 科目既不是 PLATFORM_ESCROW 也不在 isEscrowBacked 名单里），任何用户都能从池里
     * "退"自己的会员费，而会员权益没有撤销消费者——等于白拿会员再原路拿回钱，
     * 出金来自其他人的会员款。AI/积分/打赏等业务同理会命中池化科目。
     * 这里改成允许名单：只有 USER_WALLET 且 owner 等于付款人，才允许公开自助退；
     * 其余一律走业务退款单（由业务状态机同步撤销权益/结算）。
     */
    private static boolean refundableByOwner(PaymentOrder order, LedgerAccount payee) {
        return payee.type() == LedgerAccountType.USER_WALLET
                && payee.ownerId() != null
                && payee.ownerId().equals(order.userId());
    }

    /**
     * 发起退款命令。
     *
     * @param fundingAccountId 资金当前所在账户；为空时按支付订单的入账账户（担保户或钱包）退款
     */
    public record InitiateRefundCommand(long tenantId, PublicId paymentOrderId, PublicId requestedBy,
                                       PublicId fundingAccountId, Money amount, String reason,
                                       IdempotencyKey idempotencyKey, String traceId) {

        public InitiateRefundCommand {
            Objects.requireNonNull(paymentOrderId, "paymentOrderId");
            Objects.requireNonNull(requestedBy, "requestedBy");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        }

        String requestDigest() {
            return String.join("|", paymentOrderId.value(), amount.currency() + ':' + amount.minor(),
                    String.valueOf(fundingAccountId));
        }
    }

    public record RefundResult(PublicId refundId, PublicId paymentOrderId, RefundState state, Money amount,
                              boolean replayed, PublicId compensationCaseId, String channelRefundId) {
    }

    public RefundResult initiateRefund(InitiateRefundCommand command) {
        Objects.requireNonNull(command, "command");
        // 退款受理是"待退科目分录 + 退款单 + 订单已退金额 + 幂等记录 + 事件 + 审计"的多步写：
        // 少落任何一件，钱都可能在待退科目里悬空，而这条链路上没有任何自动收敛入口。
        return unitOfWork.inTransaction(() -> initiateRefundInTx(command, false));
    }

    /** 调用方已持有工作单元：孤儿支付审计、退款单、reserve、durable job 与 Outbox 必须同事务提交。 */
    public RefundResult initiateRefundInTx(InitiateRefundCommand command) {
        Objects.requireNonNull(command, "command");
        return initiateRefundInTx(command, false);
    }

    /** Self-service refund: enforce ownership in the transaction before reserving funds or an idempotency key. */
    public RefundResult initiateRefundForOwner(InitiateRefundCommand command) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> initiateRefundInTx(command, true));
    }

    private RefundResult initiateRefundInTx(InitiateRefundCommand command, boolean requireOwner) {
        Instant now = time.now();
        PaymentOrder order = orders.requireById(command.paymentOrderId());
        if (order.tenantId() != command.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("退款请求的租户与支付订单不一致");
        }
        if (requireOwner && !order.userId().equals(command.requestedBy())) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + command.paymentOrderId());
        }
        if (!order.state().holdsFunds()) {
            throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED
                    .of("订单 " + order.orderId() + " 状态 " + order.state() + " 不可退款");
        }
        // 公开自助退款只受理"资金最终落在用户可见账户"的支付（钱包充值等）。
        // 担保型业务（二手/跑腿）的资金在租户 PLATFORM_ESCROW 池里：放款/结算由交易状态机推进，
        // 担保户余额可能已被其他订单占用；若允许公开退款从 pooled escrow 扣款，卖家已放款的订单
        // 也能再退一次（2026-10-22 bug hunt SEC-P0-1 的静态可证路径），造成双付/挪用他人托管资金。
        // 这类退款必须走交易/仲裁退款端点（逐单状态机 + 工单），不能在公开支付单端点绕过。
        if (requireOwner) {
            LedgerAccount payeeAccount = ledger.account(order.payeeAccountId());
            if (!refundableByOwner(order, payeeAccount)) {
                throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED.of(
                        "订单 " + order.orderId() + " 的资金不在付款人本人钱包（科目 "
                                + payeeAccount.type() + "），公开退款不受理；"
                                + "请走对应业务的退款/仲裁流程");
            }
        }

        String scopedKey = command.idempotencyKey().scopedTo(command.requestedBy(), "create-refund");
        // 已完成重放的快路径：与充值下单同款（见 PaymentApplicationService）——
        // 重复退款/并发重试不再排队等占有行锁，锁链由此单调排空。
        Optional<IdempotentCommandRepository.CommandRecord> decided = idempotency.find(scopedKey);
        if (decided.isPresent() && decided.get().completed()) {
            decided.get().requireSameRequest(command.requestDigest());
            RefundOrder prior = refunds.requireById(PublicId.parse(decided.get().resultRef()));
            return new RefundResult(prior.refundId(), prior.paymentOrderId(), prior.state(), prior.amount(),
                    true, prior.compensationCaseId(), prior.channelRefundId());
        }
        IdempotentCommandRepository.CommandRecord reserved =
                idempotency.reserve(scopedKey, command.requestedBy(), command.requestDigest(), now);
        if (!reserved.createdThisCall()) {
            reserved.requireSameRequest(command.requestDigest());
            if (reserved.completed()) {
                RefundOrder existing = refunds.requireById(PublicId.parse(reserved.resultRef()));
                return new RefundResult(existing.refundId(), existing.paymentOrderId(), existing.state(),
                        existing.amount(), true, existing.compensationCaseId(), existing.channelRefundId());
            }
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的退款正在受理中，请稍后重试");
        }

        // 币种必须在**比较之前**对齐：Money 的同币种要求抛 IllegalArgumentException，
        // 而交付层的金额连币种都是请求体给的（V2PaymentController#refund 用 body.currency()）⇒
        // 一个填错币种的退款请求会变成 500"服务端故障"，而不是"这个请求不合法"。
        // 下面 funding.requireCurrency(...) 管的是账户，晚了一步，救不了这一句比较。
        if (!command.amount().currency().equals(order.amount().currency())) {
            throw ErrorCode.VALIDATION_FAILED.of("退款币种 " + command.amount().currency()
                    + " 与支付订单币种 " + order.amount().currency() + " 不一致");
        }
        // 在途退款闸门（D-B15-002）：订单的已退金额只在退款事实确认后推进（recordRefundSettled），
        // 在途单（REQUESTED/PROCESSING）占着待退科目却不占可退额度——不拦住它，同一订单换一把
        // 幂等键就能再次受理；商户共享受付账户余额充足时两笔 reserve 都会落账并各自提交渠道，
        // 一笔订单被双倍退款。额度校验拦不住它（可退额度没动），只有"订单在途唯一"能拦。
        Optional<RefundOrder> inFlight = findInFlight(order.orderId());
        if (inFlight.isPresent()) {
            throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED.of("订单 " + order.orderId() + " 已有在途退款 "
                    + inFlight.get().refundId() + "（" + inFlight.get().state() + "），待其到达终态后再发起新退款");
        }
        if (command.amount().isGreaterThan(order.remainingRefundable())) {
            throw ErrorCode.REFUND_EXCEEDS_PAID.of("订单 " + order.orderId() + " 可退 " + order.remainingRefundable()
                    + "，申请 " + command.amount());
        }
        PublicId fundingId = command.fundingAccountId() == null ? order.payeeAccountId() : command.fundingAccountId();
        LedgerAccount funding = ledger.account(fundingId);
        funding.requireTenant(order.tenantId());
        funding.requireCurrency(order.amount().currency());

        RefundOrder refund = RefundOrder.request(ids.next(), order.tenantId(), order.orderId(), fundingId,
                order.channel(), order.merchantId(), command.amount(), command.traceId(), now);

        // 资金事实先落：并发超额退款在这一步就被账本余额链或检查点版本挡住，不会产生"受理了两笔但只退一笔"。
        try {
            ledger.post(refund.reserveBusinessEventId(), refund.tenantId(), reserveLegs(refund), command.requestedBy());
        } catch (V2Exception ex) {
            if (ex.errorCode() == ErrorCode.LEDGER_INSUFFICIENT_BALANCE) {
                // 来源账户已无这笔钱（例如充值余额已被消费）：禁止自动"记一笔负余额"，转人工追偿。
                PublicId caseId = raiseShortfallCase(order, refund, ex.detail(), now, command.requestedBy());
                // 这里没有落任何退款事实：既不能把受理成功回给调用方，也不能留下指向不存在记录的幂等指针。
                idempotency.abandon(scopedKey);
                throw ErrorCode.LEDGER_INSUFFICIENT_BALANCE.of("来源账户余额不足，已转补偿工单 " + caseId, ex);
            }
            throw ex;
        }
        refunds.insert(refund);
        idempotency.complete(scopedKey, refund.refundId().value(), now);
        jobs.schedule(DurableJobPort.DurableJob.immediate(ids.next(), DurableJobPort.Kind.CHANNEL_CREATE_REFUND,
                refund.tenantId(), refund.refundId(), now, refund.traceId()));
        events.publish(EventKind.REFUND_REQUESTED, ids.next(), refund.refundId(), refund.tenantId(), now,
                refund.traceId(), new MoneyEventPayloads.RefundRequested(refund.refundId(), refund.paymentOrderId(),
                        refund.fundingAccountId(), refund.amount(), refund.reserveBusinessEventId(), now));
        audit(RESOURCE_REFUND, refund.tenantId(), "REFUND_REQUESTED", refund.refundId(), "OK",
                "amount=" + refund.amount() + " funding=" + fundingId + " reason=" + command.reason(),
                refund.traceId(), now);
        return new RefundResult(refund.refundId(), order.orderId(), refund.state(), refund.amount(), false, null,
                null);
    }

    /** durable worker 入口：把退款提交给渠道。 */
    public RefundResult submitToChannel(PublicId refundId) {
        RefundOrder refund = refunds.requireById(refundId);
        Instant now = time.now();
        if (refund.state() == RefundState.SUCCEEDED) {
            return result(refund, true);
        }
        if (refund.state() == RefundState.PROCESSING) {
            // 上次调用可能已经把请求发出去了：只能查询，不能重发，否则一次退款变两次出金。
            scheduleQuery(refund, now);
            return result(refund, true);
        }
        RefundOrder processing;
        try {
            processing = refunds.save(refund.processing(now), refund.expectedVersion());
        } catch (V2Exception ex) {
            if (ex.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                return result(refunds.requireById(refundId), true);
            }
            throw ex;
        }
        try {
            PaymentGatewayPort.RefundReceipt receipt = gateway.refund(processing);
            return switch (receipt.outcome()) {
                case SUCCEEDED -> confirmSuccess(processing.refundId(), receipt.channelRefundId());
                case FAILED -> confirmFailure(processing.refundId(),
                        receipt.rawCode() == null ? "渠道拒绝退款" : receipt.rawCode());
                case PROCESSING, UNKNOWN -> {
                    scheduleQuery(processing, now);
                    yield result(processing, false);
                }
            };
        } catch (GatewayUnavailableException ex) {
            if (ex.channelMayHaveAccepted()) {
                scheduleQuery(processing, now);
            } else {
                scheduleRetry(processing, now);
            }
            audit(RESOURCE_REFUND, processing.tenantId(), "REFUND_CHANNEL_UNAVAILABLE", processing.refundId(),
                    "RETRY", ex.detail(), processing.traceId(), now);
            return result(processing, false);
        }
    }

    /** 渠道出款成功：落出金分录 + 累加订单已退金额 + 推进退款单终态。 */
    public RefundResult confirmSuccess(PublicId refundId, String channelRefundId) {
        return unitOfWork.inTransaction(() -> confirmSuccessInTx(refundId, channelRefundId));
    }

    private RefundResult confirmSuccessInTx(PublicId refundId, String channelRefundId) {
        RefundOrder refund = refunds.requireById(refundId);
        if (refund.alreadySucceeded(channelRefundId)) {
            return result(refund, true);
        }
        Instant now = time.now();
        // 1) 退款单 CAS：并发确认同一退款单时只有一个赢家，其余拿到乐观锁冲突后返回首次结果。
        RefundOrder succeeded = refunds.save(refund.succeeded(
                channelRefundId == null ? refund.channelRefundId() : channelRefundId, now),
                refund.expectedVersion());
        // 2) 支付订单 CAS：累计退款金额不得超过实付，这是跨退款单的超付防线。
        //    并发下订单版本会被其他退款单推进，因此每次冲突都重新读取并在最新余额上重算守卫条件。
        PaymentOrder refunded = recordRefundOnPaymentOrder(succeeded, now);
        // 3) 资金事实：待退科目出金，备付金减少。
        LedgerApplicationService.PostResult posted = ledger.post(succeeded.payoutBusinessEventId(),
                succeeded.tenantId(), payoutLegs(succeeded, refunded), null);
        if (posted.appliedNow()) {
            events.publish(EventKind.REFUND_SUCCEEDED, ids.next(), succeeded.refundId(), succeeded.tenantId(), now,
                    succeeded.traceId(), new MoneyEventPayloads.RefundSucceeded(succeeded.refundId(),
                            succeeded.paymentOrderId(), succeeded.amount(), succeeded.channelRefundId(),
                            succeeded.payoutBusinessEventId(), now));
        }
        audit(RESOURCE_REFUND, succeeded.tenantId(), "REFUND_SUCCEEDED", succeeded.refundId(), "OK",
                "amount=" + succeeded.amount() + " orderState=" + refunded.state() + " replayed=" + posted.replayed(),
                succeeded.traceId(), now);
        return result(succeeded, false);
    }

    /**
     * 渠道退款失败：资金继续留在待退科目（不红冲），只推进退款单与重试节奏。
     *
     * <p>为什么失败时不立即把资金划回来源账户：划回后重试就得再划一次，两次划转的幂等键容易撞，
     * 而且用户可能在间隙里把钱花掉。留在待退科目既锁定了这笔钱的用途，也让对账一眼看出挂账金额。
     * 只有人工工单判定"不再退"时才由 {@link #releaseReservation} 红冲划回。
     */
    public RefundResult confirmFailure(PublicId refundId, String reason) {
        return unitOfWork.inTransaction(() -> confirmFailureInTx(refundId, reason));
    }

    private RefundResult confirmFailureInTx(PublicId refundId, String reason) {
        RefundOrder refund = refunds.requireById(refundId);
        Instant now = time.now();
        RefundOrder failed;
        try {
            failed = refunds.save(refund.failed(reason, now), refund.expectedVersion());
        } catch (V2Exception ex) {
            if (ex.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                return result(refunds.requireById(refundId), true);
            }
            throw ex;
        }
        audit(RESOURCE_REFUND, failed.tenantId(), "REFUND_FAILED", failed.refundId(), "FAILED",
                (reason == null ? "渠道未给出原因" : reason) + " attempts=" + failed.attempts(), failed.traceId(), now);
        if (!failed.retryExhausted(policy.maxRefundAttempts())) {
            scheduleRetry(failed, now);
            return result(failed, false);
        }
        CompensationCase opening = CompensationCase.open(ids.next(), failed.tenantId(),
                CompensationKind.REFUND_RETRIES_EXHAUSTED, RESOURCE_REFUND, failed.refundId(), failed.amount(),
                "退款重试 " + failed.attempts() + " 次仍失败: " + reason + "，资金仍挂在待退科目", null,
                failed.traceId(), now);
        CompensationCaseRepository.OpenResult opened = cases.openIfAbsent(opening);
        RefundOrder escalated = refunds.save(failed.escalatedTo(opened.caseId(), now), failed.expectedVersion());
        if (opened.createdThisCall()) {
            events.publish(EventKind.LEDGER_COMPENSATION_REQUIRED, ids.next(), opened.caseId(), failed.tenantId(), now,
                    failed.traceId(), new MoneyEventPayloads.CompensationRequired(opened.caseId(),
                            CompensationKind.REFUND_RETRIES_EXHAUSTED, RESOURCE_REFUND, failed.refundId(),
                            failed.amount(), opening.detail(), now));
        }
        return result(escalated, false);
    }

    /** 人工/后台触发的重试：与 worker 走同一条路径，不额外开放任何改余额入口。 */
    public RefundResult retryRefund(PublicId refundId, PublicId operatorId) {
        RefundOrder refund = refunds.requireById(refundId);
        Objects.requireNonNull(operatorId, "operatorId");
        if (refund.state() == RefundState.SUCCEEDED) {
            throw ErrorCode.REFUND_ALREADY_FINAL.of("退款 " + refundId + " 已成功，不可重跑");
        }
        if (refund.state() == RefundState.FAILED && refund.underCompensation()) {
            throw ErrorCode.REFUND_ALREADY_FINAL
                    .of("退款 " + refundId + " 已由补偿工单 " + refund.compensationCaseId() + " 接管，需先结单");
        }
        if (ledger.postingOf(refund.reserveBusinessEventId()).isEmpty()) {
            // 受理分录缺失说明资金还没锁定，先补一次划转（幂等键固定，不会重复划）。
            ledger.post(refund.reserveBusinessEventId(), refund.tenantId(), reserveLegs(refund), operatorId);
        }
        // 排队与审计同提交；外呼（submitToChannel）刻意留在边界之外。
        unitOfWork.inTransaction(() -> {
            jobs.schedule(new DurableJobPort.DurableJob(ids.next(), DurableJobPort.Kind.CHANNEL_CREATE_REFUND,
                    DurableJobPort.Kind.CHANNEL_CREATE_REFUND.name() + ":" + refund.refundId() + ":manual:"
                            + refund.attempts(), refund.tenantId(), refund.refundId(), time.now(), refund.attempts(),
                    refund.traceId()));
            audit(RESOURCE_REFUND, refund.tenantId(), "REFUND_RETRY_QUEUED", refund.refundId(), "OK",
                    "operator=" + operatorId, refund.traceId(), time.now());
            return null;
        });
        return submitToChannel(refundId);
    }

    /**
     * 工单裁决"不再退"时，把挂在待退科目的资金红冲划回来源账户。
     *
     * <p>这是退款链路上唯一的资金回退通道，必须由已接工单的退款单 + 人工操作者触发，
     * 幂等键固定为 {@code refund:<id>:restore}，重复调用只落一次反向分录。
     */
    public RefundResult releaseReservation(PublicId refundId, PublicId operatorId, String reason) {
        return unitOfWork.inTransaction(() -> releaseReservationInTx(refundId, operatorId, reason));
    }

    private RefundResult releaseReservationInTx(PublicId refundId, PublicId operatorId, String reason) {
        RefundOrder refund = refunds.requireById(refundId);
        Objects.requireNonNull(operatorId, "operatorId");
        if (!refund.underCompensation()) {
            throw ErrorCode.CONFLICT.of("退款 " + refundId + " 未绑定补偿工单，禁止直接释放资金");
        }
        if (refund.state() != RefundState.FAILED) {
            throw ErrorCode.REFUND_ALREADY_FINAL
                    .of("退款 " + refundId + " 状态 " + refund.state() + " 不可释放资金");
        }
        Instant now = time.now();
        LedgerApplicationService.PostResult restored = ledger.reverse(refund.reserveBusinessEventId(),
                refund.restoreBusinessEventId(), operatorId);
        audit(RESOURCE_REFUND, refund.tenantId(), "REFUND_RESERVATION_RELEASED", refund.refundId(), "OK",
                "case=" + refund.compensationCaseId() + " reason=" + reason
                        + " reversal=" + restored.posting().businessEventId(), refund.traceId(), now);
        return result(refund, false);
    }

    public RefundOrder requireRefund(PublicId refundId) {
        return refunds.requireById(refundId);
    }

    /**
     * 对外读取退款单（{@code GET /refunds/{id}}）：跨租户与不存在同答 404。
     *
     * <p>与 {@code requireRefund} 的分工照支付侧：后者是内部编排（回调、worker、管理端）用的
     * "必须存在"读取，前者是带租户归属的公开读取。租户比对写在用例里，REST 层不得自己比。
     */
    public RefundOrder findForTenant(long tenantId, PublicId refundId) {
        Objects.requireNonNull(refundId, "refundId");
        RefundOrder refund = refunds.requireById(refundId);
        if (refund.tenantId() != tenantId) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("退款单不存在: " + refundId);
        }
        return refund;
    }

    /** Refund ownership follows the originating payment, not the caller of an internal refund workflow. */
    public RefundOrder findForOwner(long tenantId, PublicId userId, PublicId refundId) {
        Objects.requireNonNull(userId, "userId");
        RefundOrder refund = findForTenant(tenantId, refundId);
        PaymentOrder order = orders.requireById(refund.paymentOrderId());
        if (order.tenantId() != tenantId || !order.userId().equals(userId)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("退款单不存在: " + refundId);
        }
        return refund;
    }

    /** 支付详情冷启动读取：先收敛支付单归属，再有界查询该单最新退款。 */
    public Optional<RefundOrder> findLatestForOwner(long tenantId, PublicId userId, PublicId paymentOrderId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        PaymentOrder order = orders.requireById(paymentOrderId);
        if (order.tenantId() != tenantId || !order.userId().equals(userId)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + paymentOrderId);
        }
        return refunds.findLatestForPaymentOwner(tenantId, userId, paymentOrderId);
    }

    public List<RefundOrder> refundsOfOrder(PublicId paymentOrderId) {
        return refunds.findByPaymentOrder(paymentOrderId);
    }

    public Money refundedTotal(PublicId paymentOrderId) {
        PaymentOrder order = orders.requireById(paymentOrderId);
        return refunds.findByPaymentOrder(paymentOrderId).stream()
                .filter(refund -> refund.state() == RefundState.SUCCEEDED)
                .map(RefundOrder::amount)
                .reduce(Money.ofMinor(0L, order.amount().currency()), Money::add);
    }

    /** 在最新版本上累加订单已退金额；版本被并发推进时重读重试，守卫条件每次都基于最新余额重算。 */
    private PaymentOrder recordRefundOnPaymentOrder(RefundOrder refund, Instant now) {
        V2Exception lastConflict = null;
        for (int attempt = 0; attempt < MAX_CAS_ATTEMPTS; attempt++) {
            PaymentOrder order = orders.requireById(refund.paymentOrderId());
            try {
                return orders.save(order.recordRefundSettled(refund.amount(), now), order.expectedVersion());
            } catch (V2Exception ex) {
                if (ex.errorCode() != ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                    throw ex;
                }
                lastConflict = ex;
            }
        }
        throw lastConflict;
    }

    /** 借：来源账户（钱包/担保户余额减少）；贷：待退科目（平台应退负债增加）。 */
    private List<LedgerLeg> reserveLegs(RefundOrder refund) {
        LedgerAccount suspense = ledger.platformAccount(refund.tenantId(), LedgerAccountType.REFUND_SUSPENSE,
                AccountNature.LIABILITY);
        suspense.requireCurrency(refund.amount().currency());
        List<LedgerLeg> legs = new ArrayList<>(2);
        legs.add(new LedgerLeg(refund.fundingAccountId(), ledger.account(refund.fundingAccountId()).nature()
                .decreasesOn(), LedgerBalanceSlot.AVAILABLE, refund.amount(), LedgerSourceType.REFUND,
                refund.refundId(), null));
        legs.add(new LedgerLeg(suspense.accountId(), suspense.nature().increasesOn(), LedgerBalanceSlot.AVAILABLE,
                refund.amount(), LedgerSourceType.REFUND, refund.refundId(), null));
        return legs;
    }

    /** 借：待退科目（负债冲销）；贷：备付金（资金真实出金）。 */
    private List<LedgerLeg> payoutLegs(RefundOrder refund, PaymentOrder order) {
        LedgerAccount suspense = ledger.platformAccount(refund.tenantId(), LedgerAccountType.REFUND_SUSPENSE,
                AccountNature.LIABILITY);
        LedgerAccount cash = ledger.platformAccount(refund.tenantId(), LedgerAccountType.USER_WALLET,
                AccountNature.ASSET);
        cash.requireCurrency(order.amount().currency());
        List<LedgerLeg> legs = new ArrayList<>(2);
        legs.add(new LedgerLeg(suspense.accountId(), suspense.nature().decreasesOn(), LedgerBalanceSlot.AVAILABLE,
                refund.amount(), LedgerSourceType.REFUND, refund.refundId(), null));
        legs.add(new LedgerLeg(cash.accountId(), cash.nature().decreasesOn(), LedgerBalanceSlot.AVAILABLE,
                refund.amount(), LedgerSourceType.REFUND, refund.refundId(), null));
        return legs;
    }

    private PublicId raiseShortfallCase(PaymentOrder order, RefundOrder refund, String detail, Instant now,
                                        PublicId operatorId) {
        CompensationCase opening = CompensationCase.open(ids.next(), order.tenantId(),
                CompensationKind.REFUND_FUNDING_SHORTFALL, RESOURCE_PAYMENT_ORDER, order.orderId(), refund.amount(),
                "退款 " + refund.refundId() + " 无法从 " + refund.fundingAccountId() + " 划入待退科目: " + detail,
                operatorId, refund.traceId(), now);
        CompensationCaseRepository.OpenResult opened = cases.openIfAbsent(opening);
        if (opened.createdThisCall()) {
            events.publish(EventKind.LEDGER_COMPENSATION_REQUIRED, ids.next(), opened.caseId(), order.tenantId(), now,
                    order.traceId(), new MoneyEventPayloads.CompensationRequired(opened.caseId(),
                            CompensationKind.REFUND_FUNDING_SHORTFALL, RESOURCE_PAYMENT_ORDER, order.orderId(),
                            refund.amount(), opening.detail(), now));
        }
        return opened.caseId();
    }

    /**
     * durable worker 入口：查询渠道退款结果并推进本地状态（{@code CHANNEL_QUERY_REFUND}）。
     *
     * <p>退款停在 PROCESSING 时这是唯一的收敛手段（回调可能永远不来）。查询是只读外呼，
     * 状态推进走 {@code confirmSuccess}/{@code confirmFailure} 的既有幂等路径——
     * 与回调到达时的落账完全同源，不产生第二真相。
     */
    public RefundResult queryRefundFromChannel(PublicId refundId) {
        RefundOrder refund = refunds.requireById(refundId);
        if (refund.state().isFinal()) {
            return result(refund, true);
        }
        if (refund.state() == RefundState.FAILED) {
            // FAILED 的重投由 CHANNEL_CREATE_REFUND 驱动（submitToChannel），查询对它没有意义。
            return result(refund, true);
        }
        // 传整张退款单：退款单自带渠道事实，多渠道路由网关据此定位渠道（单渠道网关忽略渠道）。
        PaymentGatewayPort.RefundReceipt receipt = gateway.queryRefund(refund);
        return switch (receipt.outcome()) {
            case SUCCEEDED -> confirmSuccess(refundId, receipt.channelRefundId());
            case FAILED -> confirmFailure(refundId,
                    receipt.rawCode() == null ? "渠道查询确认退款失败" : receipt.rawCode());
            case PROCESSING, UNKNOWN -> result(refund, false);
        };
    }

    private boolean scheduleQuery(RefundOrder refund, Instant now) {
        return jobs.schedule(new DurableJobPort.DurableJob(ids.next(), DurableJobPort.Kind.CHANNEL_QUERY_REFUND,
                DurableJobPort.Kind.CHANNEL_QUERY_REFUND.name() + ":" + refund.refundId(), refund.tenantId(),
                refund.refundId(), now, 0, refund.traceId()));
    }

    /**
     * 收敛扫描：给久停在 PROCESSING 的退款重排渠道查询任务。
     *
     * <p>查询任务用固定业务键，预算耗尽转 FAILED 后没有任何自动重排入口——渠道抖动超过
     * 一个预算窗口（约 16 分钟）后，退款会永久停在 PROCESSING、资金挂在待退科目。
     * 调度器按固定节拍调这里；同键任务仍在排队时 {@code schedule} 返回 false，不会叠加。
     */
    public int requeueStuckQueries(Instant updatedBefore, int limit) {
        Objects.requireNonNull(updatedBefore, "updatedBefore");
        if (limit < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("退款收敛扫描批次必须为正");
        }
        int scheduled = 0;
        for (RefundOrder refund : refunds.findProcessingUpdatedBefore(updatedBefore, limit)) {
            if (scheduleQuery(refund, time.now())) {
                scheduled++;
            }
        }
        return scheduled;
    }

    private void scheduleRetry(RefundOrder refund, Instant now) {
        Instant runAfter = now.plus(policy.retryBackoff(refund.attempts()));
        jobs.schedule(new DurableJobPort.DurableJob(ids.next(), DurableJobPort.Kind.CHANNEL_CREATE_REFUND,
                DurableJobPort.Kind.CHANNEL_CREATE_REFUND.name() + ":" + refund.refundId() + ":" + refund.attempts(),
                refund.tenantId(), refund.refundId(), runAfter, refund.attempts(), refund.traceId()));
    }

    private RefundResult result(RefundOrder refund, boolean replayed) {
        return new RefundResult(refund.refundId(), refund.paymentOrderId(), refund.state(), refund.amount(), replayed,
                refund.compensationCaseId(), refund.channelRefundId());
    }

    private void audit(String resourceType, long tenantId, String action, PublicId resourceId, String outcome,
                       String detail, String traceId, Instant at) {
        audit.record(AuditTrailPort.AuditFact.system(ids.next(), tenantId, action, resourceType, resourceId, outcome,
                detail, traceId, at));
    }

    /** 供上层查询"是否已有占着待退科目的退款"，避免重复发起。 */
    public Optional<RefundOrder> findInFlight(PublicId paymentOrderId) {
        return refunds.findByPaymentOrder(paymentOrderId).stream()
                .filter(this::holdsSuspenseFunds)
                .findFirst();
    }

    /**
     * 资金是否仍挂在该笔退款的待退科目上（fullaudit-20261006 D-FA-010）：
     * 旧实现只认 REQUESTED/PROCESSING——FAILED 不算在途，但 {@link #confirmFailure} 的设计口径
     * 是失败<b>不红冲</b>、资金继续挂账（防重试二次划转与用户间隙消费），直到人工
     * {@link #releaseReservation} 红冲划回。而 release 不改退款单状态，行永远停在 FAILED，
     * 所以"是否仍挂账"只能看红冲分录（{@code restoreBusinessEventId}）是否已落。
     * SUCCEEDED 的资金已随 payout 出金，不算在途。
     */
    private boolean holdsSuspenseFunds(RefundOrder refund) {
        return switch (refund.state()) {
            case REQUESTED, PROCESSING -> true;
            case FAILED -> ledger.postingOf(refund.restoreBusinessEventId()).isEmpty();
            case SUCCEEDED -> false;
        };
    }
}

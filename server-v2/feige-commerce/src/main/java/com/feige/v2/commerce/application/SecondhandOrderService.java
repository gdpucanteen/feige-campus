package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.application.TradeApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.TradeApplicationService.CancelOrder;
import com.feige.v2.commerce.application.TradeApplicationService.CloseOrder;
import com.feige.v2.commerce.application.TradeApplicationService.CompletedPayload;
import com.feige.v2.commerce.application.TradeApplicationService.ConfirmReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.RefundFinalPayload;
import com.feige.v2.commerce.application.TradeApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.RefundRejection;
import com.feige.v2.commerce.application.TradeApplicationService.RejectRefund;
import com.feige.v2.commerce.application.TradeApplicationService.Reprice;
import com.feige.v2.commerce.application.TradeApplicationService.RepriceResult;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.application.TradeApplicationService.ReturnGoods;
import com.feige.v2.commerce.application.TradeApplicationService.SettlementReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.SettlementRequestedPayload;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ShippedPayload;
import com.feige.v2.commerce.application.TradeApplicationService.TimeoutTask;
import com.feige.v2.commerce.application.TradeApplicationService.WithdrawRefund;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown;
import com.feige.v2.commerce.domain.policy.SecondhandFeeCalculator;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.PriceChange;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandSourceInvalidationPort;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手订单生命周期写路径（R-14 第二刀：从 {@link TradeApplicationService} 抽出）。
 *
 * <p><b>边界</b>：本类只承载"已经在工作单元里"的方法体（{@code *InTx}）与其私有辅助；**事务边界仍在
 * 门面** {@link TradeApplicationService} 的 public 方法上（{@code unitOfWork.inTransaction(...)}），
 * 本类不引用 {@code UnitOfWork}，因此不会出现"新类自己开事务"的语义漂移。
 *
 * <p><b>共享辅助</b>：{@link #load}/{@link #commit}/{@link #notify}/{@link #notifyBoth}/
 * {@link #publish}/{@link #submit}/{@link #supervisionFor}/{@link #reason}/{@link #requireApproval}
 * 为包内共享（仲裁服务 {@link SecondhandArbitrationService} 复用），可见性从 private 降为包内，
 * 方法体逐行未变。类本身是门面包内装配的非 Spring 协作者，避免代理语义变化。
 */
final class SecondhandOrderService {

    static final String ACTION_PLACE = "secondhand.place";
    static final String ACTION_RESERVE = "secondhand.reserve";
    static final String ACTION_PAYMENT = "secondhand.payment-consumed";
    /** 支付成功但订单已终态（孤儿到账）：动作名单独一条，运营据此从 {@code trade_order_move} 捞单退款。 */
    static final String ACTION_PAYMENT_ORPHAN = "secondhand.payment-orphan";
    static final String ACTION_SHIP = "secondhand.ship";
    static final String ACTION_RETURN = "secondhand.return";
    static final String ACTION_RECEIPT = "secondhand.confirm-receipt";
    static final String ACTION_REFUND_REQUEST = "secondhand.refund-request";
    static final String ACTION_REFUND_APPROVE = "secondhand.refund-approve";
    static final String ACTION_REFUND_REJECT = "secondhand.refund-reject";
    static final String ACTION_REFUND_WITHDRAW = "secondhand.refund-withdraw";
    static final String ACTION_REFUND_RECEIPT = "secondhand.refund-receipt";
    static final String ACTION_RELEASE = "secondhand.escrow-release";
    static final String ACTION_SETTLEMENT_RECEIPT = "secondhand.settlement-receipt";
    static final String ACTION_CANCEL = "secondhand.cancel";
    static final String ACTION_CLOSE = "secondhand.close";
    static final String ACTION_REPRICE = "secondhand.reprice";

    private final SecondhandOrderRepository orders;
    private final ReservationRepository reservations;
    private final SettlementCommandPort settlements;
    private final PaymentQueryPort payments;
    private final NotificationPort notifications;
    private final IdempotentCommandRepository idempotency;
    private final DomainEventPublisher events;
    private final AuditTrailPort audit;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    private final CommercePolicy policy;
    private final StudentVerificationSnapshotPort verifications;
    private final SecondhandGlobalSettingRepository secondhandSettings;
    private final SecondhandMembershipEntitlementRepository memberships;
    private final SecondhandFeeSnapshotRepository feeSnapshots;
    private final SecondhandListingRepository listings;

    /**
     * 平台垫付查询（V172，可空后置注入）：卖家包邮时平台已经替卖家把这一趟运费付给骑手了，
     * 结算放款必须扣回；{@code null} = 不扣（历史装配与纯单测行为不变）。
     */
    volatile com.feige.v2.commerce.port.ErrandAdvancePort errandAdvances;

    /** 售后冻结（V173）：确认收货后货款先冻、到期解冻；缺省不冻结，保持旧行为。 */
    volatile SecondhandPayoutHoldService payoutHolds;

    /** 生产装配后置注入：{@code null} 会让"卖家包邮"的垫付永远收不回来，所以必须显式给。 */
    void setErrandAdvances(com.feige.v2.commerce.port.ErrandAdvancePort port) {
        this.errandAdvances = port;
    }

    /** 卖家售后欠款台账（V177）：退款被拒时记账，退款成交时冲销。未接线 = 不记账（旧行为）。 */
    private SecondhandSellerDebtService sellerDebts;

    void setSellerDebts(SecondhandSellerDebtService service) {
        this.sellerDebts = service;
    }

    void setPayoutHolds(SecondhandPayoutHoldService service) {
        this.payoutHolds = service;
    }

    /**
     * 交易节点时限（V183）：兜底放款等待按租户读。未接线（{@code null}）= 沿用原固定 7 天，
     * 保证既有装配与单测行为不变。
     */
    volatile SecondhandTradeNodeSettingsService nodeSettings;

    void setTradeNodeSettings(SecondhandTradeNodeSettingsService service) {
        this.nodeSettings = service;
    }

    /**
     * 跑腿取货判据（未收货取消窗口）：缺省 {@code null} = 只认 {@code NOT_SHIPPED}，保持旧行为。
     */
    volatile com.feige.v2.commerce.port.SecondhandErrandPickupPort errandPickup;

    void setErrandPickup(com.feige.v2.commerce.port.SecondhandErrandPickupPort port) {
        this.errandPickup = port;
    }

    /** 这单叫的跑腿是否"还没取货"；没接线/没叫过跑腿一律 false，快递发货不受影响。 */
    private boolean goodsNotYetHandedOver(SecondhandOrder order) {
        if (errandPickup == null || goodsHandedOverToRider(order)) {
            // 取货事实一旦成立，就不再算"还没取货"——与卖家有没有点发货无关。
            return false;
        }
        return order.shippingState().shippedOrLater()
                && errandPickup.notYetHandedOver(order.tenantId(), order.orderId());
    }

    /** 货是否已交到骑手手上（取货及之后）；没接线/没叫过跑腿一律 false。 */
    private boolean goodsHandedOverToRider(SecondhandOrder order) {
        return errandPickup != null && errandPickup.handedOverToRider(order.tenantId(), order.orderId());
    }

    /**
     * 可退上限（owner 2026-11-14「退款按骑手取货切」）：
     * <ul>
     *   <li>没取货：可退余额全额，【整票取消且未取货】才把运费一起退；</li>
     *   <li>已取货：运费已经是骑手这一趟的成本，留在担保户里等骑手结算，
     *       退款上限 = 可退余额 − 冻结运费（扣到 0 为止，不制造负退款）。</li>
     * </ul>
     *
     * <p>运费只认<b>创建时冻结</b>的 {@code SecondhandFeeSnapshot#errandFee()}；历史无快照、
     * 卖家包邮垫付、或本就没让买家付运费的单都是 0，上限即原可退余额。
     * 部分退款先退掉的钱不在运费这一段里重复保护（运费永远排在被退队列的最后）。
     *
     * <p>管理端仲裁队列也用它显示"最多可退"，避免运营判全额退款时才发现超上限——这里必须是
     * 与 {@code approveRefundInTx}/{@code cancelInTx} 同一个实现，不能在控制器里另算一遍。
     */
    public Money refundCeiling(SecondhandOrder order) {
        Money refundable = order.refundable();
        if (!refundable.isPositive() || !goodsHandedOverToRider(order) || feeSnapshots == null) {
            return refundable;
        }
        Money freight = feeSnapshots.find(order.tenantId(), order.orderId())
                .map(com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot::errandFee)
                .orElse(Money.ZERO_CNY);
        if (!freight.isPositive()) {
            return refundable;
        }
        if (freight.isGreaterThan(refundable)) {
            return new Money(0L, refundable.currency());
        }
        return refundable.subtract(freight);
    }

    /**
     * 售后退款的出款账户（V176）：货款已落进卖家钱包的单 → 卖家收款钱包；其余 → {@code null}（仍走担保户）。
     *
     * <p>判据只有一条：<b>结算已成功（{@code SETTLED}）并且冻结台账里记着这单的钱包</b>。不能只看台账——
     * 台账在"放款命令已投递"时就写了，命令失败/在途时钱还在担保户，那时按钱包出款会把一条本来能退的
     * 退款卡成余额不足。也不能只看结算态——钱包账户只记在台账里，没有台账就拼不出出款账户。
     */
    PublicId refundFundingAccount(SecondhandOrder order) {
        if (payoutHolds == null || order.settlementState() != SettlementState.SETTLED) {
            return null;
        }
        return payoutHolds.releasedWalletOf(order.tenantId(), order.orderId()).orElse(null);
    }

    /**
     * 按"这单放没放过款"生成退款命令的唯一口子：应用层只决定资金来源，退款金额、收款方与幂等键
     * 仍由聚合把门（换账户不允许换键）。
     */
    SettlementCommand refundCommand(SecondhandOrder order, PublicId ticketId, Money amount, Instant at,
                                    String traceId) {
        PublicId funding = refundFundingAccount(order);
        return funding == null
                ? order.escrowRefundCommand(ticketId, amount, at, traceId)
                : order.refundCommandFrom(funding, ticketId, amount, at, traceId);
    }

    /**
     * 一批订单的到账期截止时刻（V179 只读投影）：订单列表/详情拿它回答"卖家什么时候能提现"。
     *
     * <p>没接线（纯交易单测、未启用二手）返回空表，视图就缺席这一格，不猜时间。
     */
    public java.util.Map<PublicId, java.time.Instant> payoutHoldUntilOf(long tenantId,
                                                                        java.util.Collection<PublicId> orderIds) {
        return payoutHolds == null ? java.util.Map.of() : payoutHolds.holdUntilOf(tenantId, orderIds);
    }

    /**
     * 确认收货后的仲裁是否还在售后窗口内（窗口 = 这单货款的冻结核销期）。
     *
     * <p>没接线/没冻结（0 天）一律 {@code false}：没有窗口就没有收货后的追偿通道，只认发货前的争议。
     */
    boolean afterSaleOpen(SecondhandOrder order, Instant now) {
        return payoutHolds != null && payoutHolds.afterSaleOpen(order.tenantId(), order.orderId(), now);
    }

    /** 可选（退款申请结果埋点）：默认 noop，纯交易单测环境零感知；装配期由门面转发注入。 */
    private volatile V2Metrics metrics = V2Metrics.noop();

    // 成长体系积分/信用分接线（2026-10-25）：默认 noop，纯交易单测零感知；装配期由门面转发注入。
    volatile com.feige.v2.kernel.growth.GrowthEventPort growth =
            com.feige.v2.kernel.growth.GrowthEventPort.NOOP;

    SecondhandOrderService(SecondhandOrderRepository orders,
                           ReservationRepository reservations,
                           SettlementCommandPort settlements,
                           PaymentQueryPort payments,
                           NotificationPort notifications,
                           IdempotentCommandRepository idempotency,
                           DomainEventPublisher events,
                           AuditTrailPort audit,
                           OrderNumberGenerator identifiers,
                           TimeProvider time,
                           CommercePolicy policy,
                           StudentVerificationSnapshotPort verifications,
                           SecondhandGlobalSettingRepository secondhandSettings,
                           SecondhandMembershipEntitlementRepository memberships,
                           SecondhandFeeSnapshotRepository feeSnapshots,
                           SecondhandListingRepository listings) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.reservations = Objects.requireNonNull(reservations, "reservations");
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.events = Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.secondhandSettings = secondhandSettings;
        this.memberships = memberships;
        this.feeSnapshots = feeSnapshots;
        this.listings = listings;
    }

    void setMetrics(V2Metrics metrics) {
        this.metrics = metrics == null ? V2Metrics.noop() : metrics;
    }

    /**
     * 来源失效联动（V155）：默认 {@link ErrandSourceInvalidationPort#NOOP}，交易单测零感知；
     * 装配期由 {@code CommerceConfiguration} 用跑腿应用服务的 {@code invalidateSource} 注入。
     */
    volatile ErrandSourceInvalidationPort errandInvalidation = ErrandSourceInvalidationPort.NOOP;

    void setErrandInvalidation(ErrandSourceInvalidationPort port) {
        this.errandInvalidation = port == null ? ErrandSourceInvalidationPort.NOOP : port;
    }

    // ------------------------------------------------------------------ 下单与支付

    void requireCertifiedBuyer(ActiveTenant actor) {
        SecondhandCertificationGuard.requireCertifiedBuyer(verifications, actor, "buying secondhand item");
    }

    /** 下单整链（幂等占有 + 订单 + 库存预占 + 两次 CAS + 审计）一个工作单元。 */
    SecondhandOrder placeOrderInTx(PlaceSecondhandOrder command, ActiveTenant actor,
                                   IdempotencyKey idempotencyKey) {
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PLACE);
        // 只取客户端提交的字段：卖家/标题/价格是服务端按商品事实派生的快照，
        // 卖家改标题不应让同一把幂等键的弱网重试变成 409。
        String fingerprint = RequestFingerprint.of(command.tenantId(), command.listingId(),
                command.buyerId(), command.price(), command.quantity(),
                command.pickupAddress(), command.remark());
        Instant now = time.now();
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                    "同一幂等键的下单仍在执行中，请稍后以同一键重试");
            RequestFingerprint.requireSame(existing.get(), fingerprint);
            return load(existing.get().tenantId(), existing.get().resultId());
        }
        PublicId orderId = identifiers.nextPublicId();
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                        command.tenantId(), ACTION_PLACE, orderId, now, null, fingerprint)),
                ErrorCode.CONFLICT, "下单请求正在处理中，请以同一幂等键重试");

        // 合票（owner 2026-11-09）：买家承担时把预估跑腿费并进"这张票"的买家实付，
        // 于是 order.price()（= buyerTotal）就是支付意图金额，下单页"商品 + 预估运费"一次付清。
        SecondhandFeeBreakdown fees = calculateFees(command, now).withErrandFee(command.errandFee());
        SecondhandOrder created = SecondhandOrder.open(new SecondhandOrder.NewOrder(orderId, command.tenantId(),
                identifiers.nextOrderNo(command.tenantId(), OrderNumberGenerator.Channel.SECONDHAND, now),
                command.listingId(), command.sellerId(), command.buyerId(), command.itemTitle(),
                fees.buyerTotal(), now, command.pickupAddress(), command.remark()));
        Supervision buyer = Supervision.byParty(actor.actorId(), actor.role(), "买家下单", now);
        if (!orders.insert(created)) {
            // 唯一键冲突说明同一订单已被其他实例落库，直接返回既有事实而不是重复执行。
            SecondhandOrder concurrent = load(command.tenantId(), orderId);
            idempotency.complete(scopedKey, concurrent.orderId(), time.now());
            return concurrent;
        }
        audit.record(StateMove.of(ACTION_PLACE, created, created, buyer, command.traceId()));
        freezeFees(command.tenantId(), created.orderId(), fees, now);

        Optional<ReservationRepository.Reservation> held = reservations.hold(new ReservationRepository.Ticket(
                command.listingId(), orderId, command.tenantId(), command.quantity(), scopedKey));
        if (held.isEmpty()) {
            SecondhandOrder closed = created.close(buyer, TradeOrderState.CREATED, created.version());
            commit(created, closed, ACTION_CLOSE, buyer, command.traceId());
            reservations.release(command.listingId(), orderId, "库存预占失败");
            idempotency.abandon(scopedKey);
            throw ErrorCode.QUOTA_EXCEEDED.of("商品库存已被抢完，请稍后重试");
        }
        SecondhandOrder reserved = created.reserve(TradeOrderState.CREATED, created.version(), now);
        commit(created, reserved, ACTION_RESERVE, buyer, command.traceId());
        idempotency.complete(scopedKey, reserved.orderId(), time.now());
        lockListingOnReservation(reserved);
        notify(reserved.sellerId(), reserved, "secondhand.order.created");
        return reserved;
    }

    /**
     * 只登记事实、不迁移任何状态：同一 {@code messageId} 重投不会刷出第二条审计（按 messageId 占键）。
     * 不在此处自动退款——退款金额与工单口径由运营裁决，回调私自发起退款会绕过退款闸与仲裁态约束。
     */
    SecondhandOrder recordOrphanedPayment(PaymentSucceededNotice notice, SecondhandOrder order) {
        String scopedKey = ACTION_PAYMENT + ":" + notice.messageId();
        String fingerprint = RequestFingerprint.of(notice.messageId(), notice.tenantId(), notice.orderId(),
                notice.paymentId(), notice.paidAmount());
        Optional<IdempotentCommandRepository.Claim> seen = idempotency.lookup(scopedKey);
        if (seen.isPresent()) {
            RequestFingerprint.requireSame(seen.get(), fingerprint);
            return order;
        }
        if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, notice.paymentId(),
                order.tenantId(), ACTION_PAYMENT_ORPHAN, order.orderId(), time.now(), null, fingerprint))) {
            return order;
        }
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                "payment.succeeded:" + notice.messageId(), notice.messageId(), time.now());
        audit.record(StateMove.of(ACTION_PAYMENT_ORPHAN, order, order, channel, notice.traceId()));
        idempotency.complete(scopedKey, order.orderId(), time.now());
        return order;
    }

    /** 支付事件消费整链（幂等占有 + 事实复核 + 状态 CAS + 预占消耗 + 审计）一个工作单元。 */
    SecondhandOrder consumePaymentSucceededInTx(PaymentSucceededNotice notice) {
        SecondhandOrder order = load(notice.tenantId(), notice.orderId());
        String scopedKey = ACTION_PAYMENT + ":" + notice.messageId();
        String fingerprint = RequestFingerprint.of(notice.messageId(), notice.tenantId(), notice.orderId(),
                notice.paymentId(), notice.paidAmount());
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.EVENT_ALREADY_CONSUMED,
                    "同一支付事件正在被其他消费者处理");
            RequestFingerprint.requireSame(existing.get(), fingerprint);
            return load(order.tenantId(), order.orderId());
        }
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, notice.paymentId(),
                        order.tenantId(), ACTION_PAYMENT, order.orderId(), time.now(), null, fingerprint)),
                ErrorCode.EVENT_ALREADY_CONSUMED, "支付事件正在被其他消费者处理");

        PaymentQueryPort.PaymentFacts facts = payments.findPayment(notice.paymentId())
                .orElseThrow(() -> ErrorCode.PAYMENT_CALLBACK_UNKNOWN_ORDER
                        .of("支付事实不存在: " + notice.paymentId()));
        Invariant.check(facts.tenantId() == order.tenantId(), ErrorCode.TENANT_MISMATCH, "支付事实与订单不属于同一学校");
        Invariant.check(facts.orderId().equals(order.orderId()), ErrorCode.PAYMENT_CALLBACK_UNKNOWN_ORDER,
                "支付事实所属订单与通知不一致");
        Invariant.check(facts.paidAmount().equals(notice.paidAmount()), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "通知金额 " + notice.paidAmount() + " 与支付事实 " + facts.paidAmount() + " 不一致");

        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                "payment.succeeded:" + notice.messageId(), notice.messageId(), time.now());
        SecondhandOrder paid = order.confirmPayment(new SecondhandOrder.PaymentConfirmation(facts.paymentId(),
                facts.paidAmount(), facts.payerAccountId(), facts.holdingAccountId(), facts.succeededAt()),
                channel, order.orderState(), order.version());
        commit(order, paid, ACTION_PAYMENT, channel, notice.traceId());
        if (!reservations.consume(order.listingId(), order.orderId())) {
            // 预约已失效：钱到账但不能履约，立刻转入待退款，资金不得悬空。
            // 登记工单并投命令——此前这里只翻标记、没有生成退款命令，钱就此卡在担保户（P0-F 顺带修）。
            SecondhandOrder cancelled = paid.cancel(paid.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                    channel, TradeOrderState.PAID, paid.version());
            commit(paid, cancelled, ACTION_CANCEL, channel, notice.traceId());
            reservations.release(order.listingId(), order.orderId(), "预约失效转退款");
            submitRefundOfRegisteredTicket(cancelled, notice.traceId());
            idempotency.complete(scopedKey, cancelled.orderId(), time.now());
            return cancelled;
        }
        idempotency.complete(scopedKey, paid.orderId(), time.now());
        notify(paid.sellerId(), paid, "secondhand.order.paid");
        return paid;
    }

    // ------------------------------------------------------------------ 履约

    /** 发货整链（CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    SecondhandOrder shipInTx(ShipOrder command, ActiveTenant actor) {
        // 模式判据（EXPRESS 必须有运单号；当面交付/校内自取允许无单号）是交易域的交付口径，
        // 留在应用服务：领域 ShipmentProof 只认"方式必有、单号可选"，不认识模式词表。
        if ("EXPRESS".equals(command.carrierCode())
                && (command.trackingNo() == null || command.trackingNo().isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("EXPRESS 发货必须提供运单号（快递单号）");
        }
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, "卖家发货", command.approvalRef());
        SecondhandOrder shipped = order.markShipped(new SecondhandOrder.ShipmentProof(command.carrierCode(),
                command.trackingNo(), command.note(), time.now()), supervision, order.orderState(), order.version());
        commit(order, shipped, ACTION_SHIP, supervision, command.traceId());
        publish(EventKind.SECONDHAND_SHIPPED, shipped, command.traceId(),
                new ShippedPayload(shipped.orderId(), shipped.buyerId(), shipped.sellerId(), shipped.trackingNo()));
        // NT-03 单事件单出口：shipped 通知由 secondhand.shipped 事件扇出（TradeOrderNotificationHandler）
        // 唯一承担，这里不再直写 notification 行——两条路 dedupe 基准不同（templateKey vs eventId），
        // 同事件会落两行、未读翻倍。该事件的通知由消费者按幂等键落一行，不丢通知。
        return shipped;
    }

    /** 确认收货整链（CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    SecondhandOrder confirmReceiptInTx(ConfirmReceipt command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "买家确认收货"),
                command.approvalRef());
        SecondhandOrder received = order.confirmReceipt(supervision, order.orderState(), order.version());
        commit(order, received, ACTION_RECEIPT, supervision, command.traceId());
        markListingSold(received);
        publish(EventKind.SECONDHAND_COMPLETED, received, command.traceId(),
                new CompletedPayload(received.orderId(), received.buyerId(), received.sellerId(),
                        received.heldBalance().minor()));
        // NT-03 单事件单出口：completed 通知由 secondhand.completed 事件扇出（TradeOrderNotificationHandler）
        // 唯一承担（超时自动确认路径本来就没有直写，两条路径行为对齐），这里不再直写。
        onSecondhandCompleted(received);
        return received;
    }

    /**
     * 二手成交成长体系接线：确认收货（人工或自动）→ 卖家 +10 积分。
     *
     * <p>状态机 CAS 保证订单只会从 SHIPPED 迁到 COMPLETED 一次；重放/重复确认由领域层拒绝，
     * 不在这里做额外幂等键。放款（release）是资金动作不是成交事件，不重复加分。
     * 注：原"二手成交 +1 信用分"随 user_credit（V115）整体下线，这里只保留积分接线。
     */
    private void onSecondhandCompleted(SecondhandOrder order) {
        growth.awardPoints(order.sellerId(), "SECONDHAND_DEAL", "secondhand:" + order.orderId().value());
    }

    /** 退货登记整链（CAS + 审计）一个工作单元。 */
    SecondhandOrder returnGoodsInTx(ReturnGoods command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, "卖家确认收到退货", command.approvalRef());
        SecondhandOrder returned = order.markReturned(supervision, order.orderState(), order.version());
        commit(order, returned, ACTION_RETURN, supervision, command.traceId());
        return returned;
    }

    /** 用户订单视图的费用快照（只读；历史无快照返回 empty，不按当前费率补算）。 */
    java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot> feeSnapshot(
            long tenantId, com.feige.v2.kernel.id.PublicId orderId) {
        if (feeSnapshots == null) return java.util.Optional.empty();
        return feeSnapshots.find(tenantId, orderId);
    }

    // ------------------------------------------------------------------ 退款

    /** 退款申请整链（CAS + 审计 + 通知）一个工作单元。 */
    SecondhandOrder requestRefundInTx(RequestRefund command, ActiveTenant actor) {
        try {
            SecondhandOrder order = load(command.tenantId(), command.orderId());
            Invariant.check(!goodsHandedOverToRider(order), ErrorCode.TRADE_ALREADY_SHIPPED,
                    "骑手已取货，货已在路上：不能再按取消/退款拿走运费，只能等跑腿单结案或走仲裁");
            Supervision supervision = supervisionFor(actor, reason(command.reason(), "买家申请退款"),
                    command.approvalRef());
            SecondhandOrder requested = order.requestRefund(new SecondhandOrder.RefundTicket(command.ticketId(),
                    command.amount(), reason(command.reason(), "买家申请退款")), supervision, order.orderState(),
                    order.version(), goodsNotYetHandedOver(order));
            commit(order, requested, ACTION_REFUND_REQUEST, supervision, command.traceId());
            notify(requested.sellerId(), requested, "secondhand.refund.requested");
            metrics.refundRequest("success");
            return requested;
        } catch (RuntimeException ex) {
            // 订单不存在/状态机拒绝/乐观锁冲突等一律 failure，与发帖/评论埋点同口径。
            metrics.refundRequest("failure");
            throw ex;
        }
    }

    /** 退款审核整链（CAS + 审计 + 命令投递 + Outbox 事件 + 通知）一个工作单元。 */
    SettlementSubmission approveRefundInTx(ApproveRefund command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Invariant.check(!goodsHandedOverToRider(order), ErrorCode.TRADE_ALREADY_SHIPPED,
                "骑手已取货，运费不参与退款：审核通道已关闭，请走仲裁按「商品款可退、运费不退」处置");
        Instant now = time.now();
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "退款审核通过"),
                command.approvalRef());
        SecondhandOrder approved = order.approveRefund(new SecondhandOrder.RefundTicket(command.ticketId(),
                command.amount(), reason(command.reason(), "退款审核通过")), supervision, order.orderState(),
                order.version(), goodsNotYetHandedOver(order));
        commit(order, approved, ACTION_REFUND_APPROVE, supervision, command.traceId());
        SettlementSubmission submission = submit(refundCommand(approved, command.ticketId(), command.amount(),
                now, command.traceId()), command.traceId(), approved);
        notify(approved.buyerId(), approved, "secondhand.refund.approved");
        return submission;
    }

    /**
     * 卖家拒绝退款申请（CAS + 审计 + 通知买家）一个工作单元。
     *
     * <p>拒绝后订单回到"已付款待发货"：钱从未离开担保户，因此不产生任何退款命令；
     * 超时自动审批按付款态扫描，落库后再也看不到这条申请。买家可改金额重提或发起仲裁。
     */
    SecondhandOrder rejectRefundInTx(RejectRefund command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "卖家拒绝退款申请"), null);
        SecondhandOrder rejected = order.rejectRefund(command.reason(), supervision, order.orderState(),
                order.version());
        commit(order, rejected, ACTION_REFUND_REJECT, supervision, command.traceId());
        notify(rejected.buyerId(), rejected, "secondhand.refund.rejected");
        return rejected;
    }

    /** 买家撤销退款申请（CAS + 审计 + 通知卖家）一个工作单元；已投出的退款命令不可撤销。 */
    SecondhandOrder withdrawRefundInTx(WithdrawRefund command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, "买家撤销退款申请", null);
        SecondhandOrder withdrawn = order.withdrawRefund(null, supervision, order.orderState(), order.version());
        commit(order, withdrawn, ACTION_REFUND_WITHDRAW, supervision, command.traceId());
        notify(withdrawn.sellerId(), withdrawn, "secondhand.refund.withdrawn");
        return withdrawn;
    }

    /** 退款回执整链（幂等占有 + CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    SecondhandOrder confirmRefundInTx(RefundReceipt receipt) {
        SecondhandOrder order = load(receipt.tenantId(), receipt.orderId());
        if (order.paymentState() != PaymentState.REFUND_REQUESTED) {
            return order;
        }
        String scopedKey = ACTION_REFUND_RECEIPT + ":" + receipt.messageId();
        String fingerprint = RequestFingerprint.of(receipt.messageId(), receipt.tenantId(), receipt.orderId(),
                receipt.ticketId(), receipt.refundedAmount());
        Optional<IdempotentCommandRepository.Claim> seen = idempotency.lookup(scopedKey);
        if (seen.isPresent()) {
            RequestFingerprint.requireSame(seen.get(), fingerprint);
            return order;
        }
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey,
                        policy.systemOperatorId(), order.tenantId(), ACTION_REFUND_RECEIPT, order.orderId(),
                        time.now(), null, fingerprint)),
                ErrorCode.EVENT_ALREADY_CONSUMED, "退款回执正在被其他消费者处理");
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                "refund.succeeded:" + receipt.messageId(), receipt.messageId(), time.now());
        SecondhandOrder refunded = order.confirmRefund(new SecondhandOrder.RefundTicket(receipt.ticketId(),
                receipt.refundedAmount(), "退款到账回执"), channel, order.orderState(), order.version());
        commit(order, refunded, ACTION_REFUND_RECEIPT, channel, receipt.traceId());
        idempotency.complete(scopedKey, refunded.orderId(), time.now());
        // V177：这一笔退款真的到账了 → 之前记的"卖家欠买家"随之冲销（没有台账行是空操作）。
        if (sellerDebts != null) {
            sellerDebts.settleOnRefundSuccess(order.tenantId(), order.orderId(), receipt.refundedAmount(),
                    time.now());
        }
        // 全额退款意味着交易不再履行：把商品从 LOCKED 放回在售并释放预占。
        // 取消/关闭路径早已这么做；退款路径此前漏了，卖家会永久失去这件商品。
        // 与取消/关闭同一出口，保证三态（取消/关闭/全额退款）行为一致。
        if (refunded.orderState() == TradeOrderState.CANCELLED
                && refunded.paymentState() == PaymentState.REFUNDED_FULL) {
            returnReservation(order, "退款完成");
            releaseListingToOnSale(refunded);
        }
        publish(EventKind.SECONDHAND_REFUND_FINAL, refunded, receipt.traceId(),
                new RefundFinalPayload(refunded.orderId(), refunded.buyerId(), refunded.paymentState().name(),
                        refunded.refundedAmount().minor()));
        // NT-03 单事件单出口：refundFinal 通知由 secondhand.refundFinal 事件扇出
        // （TradeOrderNotificationHandler）唯一承担，这里不再直写。
        return refunded;
    }

    /**
     * 退款被资金侧拒绝的回执（V179：不再记"卖家欠款"）。
     *
     * <p><b>口径变更（2026-11-11 PM 复核 §10.24）</b>：平台只在货款到账期（放款后的冻结期）内承担强制退款——
     * 这期间钱冻在卖家钱包里，退款一定付得出；冻结期一过卖家可自由提现，平台不再从卖家口袋追款
     * （行业同口径：转转调处规范第三十条"卖家账户余额不足…由买卖双方自行协商或通过其他途径解决"）。
     *
     * <p>因此这里只剩"通知"：让卖家和运营知道这笔退款没付出去，由人工重投/冲正/线下处理。
     * 台账 {@code secondhand_seller_debt} 与提现、发布两处闸门保留——历史行仍会被拦截、仍能随退款成交冲销，
     * 但 V179 起不再产生新行。
     */
    SecondhandOrder refundRejectedInTx(RefundRejection rejection) {
        SecondhandOrder order = load(rejection.tenantId(), rejection.orderId());
        notify(order.sellerId(), order, "secondhand.refund.failed");
        return order;
    }

    // ------------------------------------------------------------------ 放款与结算回执

    /** 放款（先申请担保放款，必要时追加平台佣金收入腿）；供门面 releaseEscrow 与超时任务复用。 */
    Release release(SecondhandOrder order, Supervision supervision, String traceId) {
        Invariant.check(!order.settlementState().alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                "担保资金已放款成功，重复放款被拒绝");
        SecondhandOrder requested = order;
        if (order.settlementState() == SettlementState.NOT_SETTLED
                || order.settlementState() == SettlementState.SETTLEMENT_FAILED) {
            SecondhandOrder moved = order.settlementState() == SettlementState.SETTLEMENT_FAILED
                    ? order.retrySettlement(supervision, order.orderState(), order.version())
                    : order.requestEscrowRelease(supervision, order.orderState(), order.version());
            commit(order, moved, ACTION_RELEASE, supervision, traceId);
            requested = moved;
        }
        Money payout;
        if (feeSnapshots == null) {
            payout = policy.sellerPayout(requested.heldBalance());
        } else {
            Optional<SecondhandFeeSnapshot> feeSnapshot = feeSnapshots.find(requested.tenantId(), requested.orderId());
            Invariant.check(feeSnapshot.isPresent(), ErrorCode.VALIDATION_FAILED,
                    "fee snapshot missing for settlement: " + requested.orderId());
            // V172 卖家包邮：平台先垫的那一趟从卖家净额扣回（扣到 0 为止，差额记平台售后成本）。
            // 取"垫了多少"要先于 payout 计算，因为它是放款额的减项。
            Money advance = errandAdvances == null ? Money.ZERO_CNY
                    : errandAdvances.advanceForSource(requested.tenantId(), requested.orderId());
            // V50 语义：费率冻结于创建时，放款按未退款比例切冻结的卖家净额（买家服务费不进卖家账户）
            payout = feeSnapshot.get().payoutOn(requested.heldBalance(), advance);
        }
        // 平台佣金确认收入：担保持有 = 买家实付（货款+买家服务费），卖家应得 = sellerNet，
        // 差额（买家服务费 + 卖家佣金）必须从担保负债转成平台收入，否则永久挂在担保户里：
        // 收入少计、负债虚高，四方对账也发现不了。与放款拆成两条幂等命令——佣金腿失败时
        // 订单进入可重试的 SETTLEMENT_FAILED，下一轮 release() 会按同一幂等键重投两条命令。
        // 只有费快照路径才有"平台佣金"这一事实；旧的 policy.sellerPayout 口径（无快照）保持原行为。
        // 合票（V170）后担保余额含代收的跑腿费：佣金腿必须扣掉那一段（`platformFeeOn`），
        // 否则骑手的钱被记成平台收入。跑腿费本身留在担保户当负债，待骑手结算时从担保持有转出。
        // 佣金腿仍按 platformFeeOn(held) 走，绝不把垫付的钱记成平台佣金收入；
        // 担保余额里因此正好留下这笔垫付，抵掉平台在骑手结算时从担保池付出的钱。
        Money held = requested.heldBalance();
        Money platformFee = feeSnapshots == null
                ? held.subtract(payout)
                : feeSnapshots.find(requested.tenantId(), requested.orderId())
                        .map(snapshot -> snapshot.platformFeeOn(held))
                        .orElse(held.subtract(payout));
        if (feeSnapshots != null && platformFee.isPositive()) {
            SettlementSubmission feeSubmission = submit(
                    requested.secondhandPlatformFeeCommand(platformFee, time.now(), traceId), traceId, requested);
            if (feeSubmission.outcome() == SettlementCommandPort.Outcome.REJECTED) {
                SecondhandOrder failed = requested.failSettlement(feeSubmission.command().businessEventId(),
                        supervision, requested.orderState(), requested.version());
                commit(requested, failed, ACTION_RELEASE, supervision, traceId);
                return new Release(failed, feeSubmission);
            }
        }
        // 卖家收款账户"缺才开"（P0-3 同根）：全仓开户调用只在付款方路径，首次卖家的第一笔
        // 放款在旧口径下必然 RESOURCE_NOT_FOUND → 整个放款事务回滚、担保资金卡死。
        PublicId sellerAccount = payments.ensureSettlementAccount(requested.tenantId(), requested.sellerId(),
                PaymentQueryPort.SettlementPurpose.WALLET, payout.currency());
        SettlementCommand command = requested.escrowReleaseCommand(sellerAccount, payout, time.now(), traceId);
        SettlementSubmission submission = submit(command, traceId, requested);
        if (submission.outcome() == SettlementCommandPort.Outcome.REJECTED) {
            // 资金上下文拒绝：立刻退回可重试态，否则订单会永远停在"申请中"，钱既不放也不退。
            SecondhandOrder failed = requested.failSettlement(command.businessEventId(), supervision,
                    requested.orderState(), requested.version());
            commit(requested, failed, ACTION_RELEASE, supervision, traceId);
            return new Release(failed, submission);
        }
        // 放款成功即冻结（V173）：钱进卖家钱包，但在售后窗口内不许提。
        // 必须放在"资金上下文已接受"之后——被拒的放款指令不能占住卖家的可提现额度。
        if (payoutHolds != null) {
            payoutHolds.hold(requested.tenantId(), requested.orderId(), requested.sellerId(), sellerAccount,
                    payout, time.now());
        }
        return new Release(requested, submission);
    }

    /** 结算回执（CAS 推进 + 审计）一个工作单元：失败退回可重试态必须与回执同提交。 */
    SecondhandOrder recordSettlementResultInTx(SettlementReceipt receipt) {
        SecondhandOrder order = load(receipt.tenantId(), receipt.orderId());
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                reason(receipt.reason(), "结算回执"), receipt.businessEventId(), time.now());
        SecondhandOrder next = receipt.success()
                ? order.confirmSettlement(receipt.businessEventId(), channel, order.orderState(), order.version())
                : order.failSettlement(receipt.businessEventId(), channel, order.orderState(), order.version());
        commit(order, next, ACTION_SETTLEMENT_RECEIPT, channel, receipt.traceId());
        if (receipt.success()) {
            markListingSold(next);
            publish(EventKind.SECONDHAND_COMPLETED, next, receipt.traceId(),
                    new CompletedPayload(next.orderId(), next.buyerId(), next.sellerId(), next.heldBalance().minor()));
        }
        notify(next.sellerId(), next, receipt.success() ? "secondhand.escrow.released" : "secondhand.escrow.failed");
        return next;
    }

    // ------------------------------------------------------------------ 取消 / 关闭 / 改价

    /** 取消整链（CAS + 审计 + 库存归还 + 在途退款命令投递）一个工作单元。 */
    SecondhandOrder cancelInTx(CancelOrder command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        // 取货线（owner 2026-11-14）：骑手一旦取走，取消窗口就关了——哪怕卖家忘了点发货也不能靠
        // shippingState 蒙过去；此时全额退款会把骑手这一趟的成本甩给平台。
        Invariant.check(!goodsHandedOverToRider(order), ErrorCode.TRADE_ALREADY_SHIPPED,
                "骑手已取货，货已在路上：不能再取消订单，请等跑腿单结案或走仲裁");
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "取消订单"), command.approvalRef());
        SecondhandOrder cancelled = order.cancel(order.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                supervision, order.orderState(), order.version());
        commit(order, cancelled, ACTION_CANCEL, supervision, command.traceId());
        returnReservation(order, "订单取消");
        releaseListingToOnSale(cancelled);
        submitRefundOfRegisteredTicket(cancelled, command.traceId());
        return cancelled;
    }

    /** 关闭整链（CAS + 审计 + 库存归还）一个工作单元。 */
    SecondhandOrder closeInTx(CloseOrder command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "关闭未成交订单"),
                command.approvalRef());
        SecondhandOrder closed = order.close(supervision, order.orderState(), order.version());
        commit(order, closed, ACTION_CLOSE, supervision, command.traceId());
        returnReservation(order, "订单关闭");
        releaseListingToOnSale(closed);
        return closed;
    }

    /** 改价整链（CAS + 审计 + 费用快照重算 + 降价通知）一个工作单元。 */
    RepriceResult repriceInTx(Reprice command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Instant now = time.now();
        Supervision supervision = supervisionFor(actor, "卖家降价", null);
        SecondhandOrder reprised = order.reprice(command.newPrice(), supervision, order.orderState(),
                order.version());
        commit(order, reprised, ACTION_REPRICE, supervision, command.traceId());
        // 降价只允许在付款前发生：同事务按新价重算费用快照，否则放款按旧快照比例切款，卖家少收。
        if (feeSnapshots != null) {
            // 降价只动商品款：已冻结的跑腿费原样带过去，不能被"按新价重算"顺手抹成 0。
            Money errandFee = feeSnapshots.find(reprised.tenantId(), reprised.orderId())
                    .map(SecondhandFeeSnapshot::errandFee)
                    .orElse(Money.ZERO_CNY);
            SecondhandFeeBreakdown fees = calculateFees(reprised.price(), reprised.tenantId(),
                    reprised.buyerId(), now).withErrandFee(errandFee);
            SecondhandFeeSnapshot refreshed = SecondhandFeeSnapshot.of(reprised.tenantId(), reprised.orderId(),
                    fees, now);
            Invariant.check(feeSnapshots.update(refreshed), ErrorCode.CONFLICT,
                    "降价重算费用快照失败：快照不存在或已被并发改写: " + reprised.orderId());
        }
        PriceChange change = new PriceChange(identifiers.nextPublicId(), order.orderId(), order.tenantId(),
                order.price(), reprised.price(), actor.actorId(), now);
        notify(reprised.buyerId(), reprised, "secondhand.price.dropped");
        return new RepriceResult(reprised, change);
    }

    // ------------------------------------------------------------------ 超时处理

    /**
     * 超时处理整链（条件复核 + CAS + 审计 + 库存/退款/放款侧写）一个工作单元：
     * 人工推进过则干净跳过，绝不把调度器的迟到处理覆盖到新状态上。
     */
    Optional<SecondhandOrder> applyTimeoutInTx(TimeoutTask task, String traceId) {
        SecondhandOrder order = load(task.tenantId(), task.orderId());
        Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                "timeout:" + task.kind().name(), task.kind().name() + ":" + order.orderId().value(), time.now());
        OrderTimeoutPolicy timeouts = policy.timeouts();
        return switch (task.kind()) {
            // 支付超时同源修正（2026-11-13）：与 SHIPMENT/AUTO_CONFIRM 同一写法——扫描已经按热值算出 deadline 就认它，
            // 只有 deadline 为空（历史任务/无热值上下文）才回落静态窗口。此前这里只读静态 policy.timeouts()，
            // 于是后台把支付超时改成 10 分钟时：扫描 10 分钟就把单挑出来，这里按 30 分钟判"还没到"，静默放过，
            // 调度器每轮重试直到 30 分钟才真关——页面播 10 分钟、实际 30 分钟关单（与 V186 跑腿侧同一个毛病）。
            case PAYMENT_TIMEOUT -> order.orderState().awaitingPayment()
                    && (task.deadline() == null
                    ? timeouts.paymentExpired(order.createdAt(), time)
                    : !time.now().isBefore(task.deadline()))
                    ? Optional.of(closeTimeout(order, system, traceId)) : Optional.empty();
            case SHIPMENT_OVERDUE -> order.orderState() == TradeOrderState.PAID
                    && (task.deadline() == null
                    ? timeouts.shipmentOverdue(order.paidAt(), time)
                    : !time.now().isBefore(task.deadline()))
                    ? Optional.of(cancelTimeout(order, system, traceId)) : Optional.empty();
            case AUTO_CONFIRM -> order.orderState() == TradeOrderState.SHIPPED
                    && (task.deadline() == null
                    ? timeouts.autoConfirmDue(order.shippedAt(), time)
                    : !time.now().isBefore(task.deadline()))
                    ? Optional.of(confirmReceiptTimeout(order, system, traceId)) : Optional.empty();
            // 退款自动通过（V187）：与扫描同源——扫描按热值窗口算出 deadline 就认它，
            // 只有 deadline 为空（历史任务/未接线）才不再复判时钟。
            // 此前这条只判"申请状态 + 是否已发货"，不看时间：运营把窗口从 10 分钟改成 2 小时后，
            // 扫描确实 2 小时才挑出来，但一条 2 小时前的旧任务进来仍会被立刻通过——两段不同源。
            case REFUND_AUTO_APPROVAL -> !order.shippingState().shippedOrLater() && order.refundApprovable()
                    && (task.deadline() == null || !time.now().isBefore(task.deadline()))
                    ? Optional.of(approveRefundTimeout(order, system, traceId)) : Optional.empty();
            // 退款在途时放款命令必然被领域层拒绝（毛额会两头出账）：这里必须跳过而不是抛出去，
            // 否则调度器每个周期对同一条单记一次异常——与 REFUND_AUTO_APPROVAL 那条是同一件事的两半。
            case SETTLEMENT_SUBMIT -> (order.settlementState() == SettlementState.SETTLEMENT_REQUESTED
                    || order.settlementState() == SettlementState.SETTLEMENT_FAILED)
                    && !order.refundInFlight()
                    ? Optional.of(release(order, system, traceId).order()) : Optional.empty();
            case AUTO_RELEASE -> order.orderState() == TradeOrderState.COMPLETED
                    && order.escrowState() == TradeEscrowState.RELEASE_READY
                    && order.settlementState() == SettlementState.NOT_SETTLED
                    && order.receivedAt() != null
                    && !time.now().isBefore(order.receivedAt().plus(releaseGrace(order.tenantId())))
                    && !order.refundInFlight()
                    ? Optional.of(release(order, system, traceId).order()) : Optional.empty();
        };
    }

    /**
     * 兜底放款等待（V183）：按租户配置读当前值；未接线或未配置回落 7 天。
     *
     * <p>这是所有租户共用的扫描任务里的最后一关，必须在这里按订单租户精判——扫描候选窗是
     * 「最小等待 1 天」的超集（见 {@code SecondhandListingReadService#dueTimeouts}），
     * 拿某一家的等待天数去判别家的单一定会出错。
     */
    private java.time.Duration releaseGrace(long tenantId) {
        SecondhandTradeNodeSettingsService service = this.nodeSettings;
        return service == null
                ? com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings.DEFAULTS.autoReleaseGrace()
                : service.settings(tenantId).autoReleaseGrace();
    }

    // ------------------------------------------------------------------ 私有辅助

    /** 放款结果：推进后的订单与投递结果，供超时任务与 HTTP 适配器分别使用。 */
    record Release(SecondhandOrder order, SettlementSubmission submission) {
    }

    private SecondhandFeeBreakdown calculateFees(PlaceSecondhandOrder command, Instant now) {
        return calculateFees(command.price(), command.tenantId(), command.buyerId(), now);
    }

    /**
     * 按给定货款价重算费用快照。下单与降价共用同一口径（费率政策 + 买家会员身份）——
     * 降价只允许发生在付款前，此时还没有资金按旧快照流出，必须同事务把快照刷新到新价，
     * 否则后续放款按旧价比例切款，卖家少收、平台多截留。
     */
    private SecondhandFeeBreakdown calculateFees(Money price, long tenantId, PublicId buyerId, Instant now) {
        if (feeSnapshots == null) {
            return new SecondhandFeeBreakdown(price, Money.ZERO_CNY, Money.ZERO_CNY,
                    price, price, Money.ZERO_CNY);
        }
        SecondhandGlobalSettings settings = secondhandSettings.find(tenantId)
                .map(SecondhandGlobalSettingRepository.Saved::settings)
                .orElseGet(SecondhandGlobalSettings::defaults);
        boolean member = memberships.findActive(tenantId, buyerId, now).isPresent();
        return SecondhandFeeCalculator.calculate(price, member, settings.feePolicy());
    }

    private void freezeFees(long tenantId, PublicId orderId, SecondhandFeeBreakdown fees, Instant now) {
        if (feeSnapshots == null) {
            return;
        }
        boolean inserted = feeSnapshots.insert(SecondhandFeeSnapshot.of(tenantId, orderId, fees, now));
        if (!inserted) {
            SecondhandFeeSnapshot existing = feeSnapshots.find(tenantId, orderId)
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("费用快照写入冲突但读取不到既有行: " + orderId));
            Invariant.check(existing.buyerTotal().equals(fees.buyerTotal())
                    && existing.sellerNet().equals(fees.sellerNet()), ErrorCode.CONFLICT,
                    "费用快照与既有记录不一致: " + orderId);
        }
    }

    // ------------------------------------------------------------------ 商品状态被动迁移
    //
    // 商品 state 是展示口径（ON_SALE/LOCKED/SOLD），订单状态机是权威事实。这些迁移在订单事务内
    // 同提交，CAS 失败（并发被卖家下架/另一单抢先）不抛错：订单已经成立/完成，商品展示态的一次
    // 并发漂移不应让资金状态机回滚。幂等——目标态已是终态或非期望态时直接跳过。

    /** 下单预占成功：ON_SALE → LOCKED，把商品从校内浏览收起直到付款/取消。 */
    private void lockListingOnReservation(SecondhandOrder order) {
        if (listings == null) {
            return;
        }
        listings.findByIdInTenant(order.listingId(), order.tenantId()).ifPresent(listing -> {
            if (listing.state() != SecondhandListing.State.ON_SALE) {
                return;
            }
            SecondhandListing locked = listing.lock(listing.state(), listing.version());
            listings.compareAndSet(locked, listing.state(), listing.version());
        });
    }

    /**
     * 订单终止时的库存归还：未付款/未消费走 {@code release}；付款后预约已 CONSUMED，
     * 走 {@code restoreConsumed}。两者都是状态 CAS，重复调用不会重复加库存。
     *
     * <p>只归还库存还不够：{@link #releaseListingToOnSale} 负责把 LOCKED 商品放回在售，
     * 两者必须同一出口调用，否则会出现"在售但库存 0"或"库存 1 但商品不可见"的半修状态。
     */
    private void returnReservation(SecondhandOrder order, String reason) {
        if (!reservations.release(order.listingId(), order.orderId(), reason)) {
            reservations.restoreConsumed(order.listingId(), order.orderId(), reason);
        }
    }

    /** 订单取消/关闭/未付款超时：LOCKED → ON_SALE，商品重新放回在售列表。 */
    private void releaseListingToOnSale(SecondhandOrder order) {
        if (listings == null) {
            return;
        }
        listings.findByIdInTenant(order.listingId(), order.tenantId()).ifPresent(listing -> {
            if (listing.state() != SecondhandListing.State.LOCKED) {
                return;
            }
            SecondhandListing released = listing.releaseToOnSale(listing.state(), listing.version());
            listings.compareAndSet(released, listing.state(), listing.version());
        });
    }

    /** 订单成交（确认收货或结算成功）：ON_SALE/LOCKED → SOLD，商品不再出现在在售列表。 */
    private void markListingSold(SecondhandOrder order) {
        if (listings == null) {
            return;
        }
        listings.findByIdInTenant(order.listingId(), order.tenantId()).ifPresent(listing -> {
            if (listing.state() != SecondhandListing.State.ON_SALE
                    && listing.state() != SecondhandListing.State.LOCKED) {
                return;
            }
            SecondhandListing sold = listing.markSold(listing.state(), listing.version());
            listings.compareAndSet(sold, listing.state(), listing.version());
        });
    }

    private SecondhandOrder closeTimeout(SecondhandOrder order, Supervision system, String traceId) {
        SecondhandOrder closed = order.close(system, order.orderState(), order.version());
        commit(order, closed, ACTION_CLOSE, system, traceId);
        returnReservation(order, "未付款超时关闭");
        releaseListingToOnSale(closed);
        notify(closed.sellerId(), closed, "secondhand.order.closed");
        return closed;
    }

    private SecondhandOrder cancelTimeout(SecondhandOrder order, Supervision system, String traceId) {
        SecondhandOrder cancelled = order.cancel(order.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                system, order.orderState(), order.version());
        commit(order, cancelled, ACTION_CANCEL, system, traceId);
        returnReservation(order, "卖家发货超时取消");
        releaseListingToOnSale(cancelled);
        submitRefundOfRegisteredTicket(cancelled, traceId);
        return cancelled;
    }

    private SecondhandOrder confirmReceiptTimeout(SecondhandOrder order, Supervision system, String traceId) {
        SecondhandOrder received = order.confirmReceipt(system, order.orderState(), order.version());
        commit(order, received, ACTION_RECEIPT, system, traceId);
        markListingSold(received);
        publish(EventKind.SECONDHAND_COMPLETED, received, traceId,
                new CompletedPayload(received.orderId(), received.buyerId(), received.sellerId(),
                        received.heldBalance().minor()));
        onSecondhandCompleted(received);
        return received;
    }

    private SecondhandOrder approveRefundTimeout(SecondhandOrder order, Supervision system, String traceId) {
        // 按买家申请额退，而不是毛额：requestRefund 已把主张额冻结进 pendingRefundAmount。
        // 历史行/仲裁派生单该列为 NULL 时兜底退毛额（与旧行为一致），绝不超过可退余额。
        Money requested = order.pendingRefundAmount() != null
                ? order.pendingRefundAmount()
                : order.refundable();
        Money remaining = order.refundable();
        Money approvedAmount = requested.isGreaterThan(remaining) ? remaining : requested;
        if (!approvedAmount.isPositive()) {
            return order;
        }
        PublicId ticketId = identifiers.nextPublicId();
        SecondhandOrder approved = order.approveRefund(new SecondhandOrder.RefundTicket(ticketId, approvedAmount,
                "卖家未响应退款申请，系统自动通过"), system, order.orderState(), order.version(),
                goodsNotYetHandedOver(order));
        commit(order, approved, ACTION_REFUND_APPROVE, system, traceId);
        submit(refundCommand(approved, ticketId, approvedAmount, time.now(), traceId), traceId, approved);
        return approved;
    }

    /**
     * 为聚合已登记的在途退款投递命令：取消派生的退款没有"人工审核"那一步，工单号在 {@code cancel}
     * 迁移时就写进聚合了，命令只按登记的那张工单取——没有登记就不投，避免凭空多出一条退款。
     */
    private void submitRefundOfRegisteredTicket(SecondhandOrder order, String traceId) {
        PublicId ticketId = order.pendingRefundTicket();
        Money remaining = order.refundable();
        if (ticketId == null || !remaining.isPositive()) {
            return;
        }
        submit(refundCommand(order, ticketId, remaining, time.now(), traceId), traceId, order);
    }

    /** 投递结算命令：只有首次受理才广播 {@code settlement.requested}，重放不得产生第二条事件。 */
    SettlementSubmission submit(SettlementCommand command, String traceId, SecondhandOrder order) {
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(), command.amount().minor()));
        }
        return new SettlementSubmission(command, outcome);
    }

    SecondhandOrder load(long tenantId, PublicId orderId) {
        return orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + orderId));
    }

    /**
     * 条件更新 + version CAS + 审计的唯一出口：期望态与期望版本取自调用方读到的那份快照，
     * 影响行数为 0 即并发失败，绝不退化成读—改—写。
     */
    SecondhandOrder commit(SecondhandOrder before, SecondhandOrder next, String action, Supervision actor,
                           String traceId) {
        if (!orders.compareAndSet(next, before.orderState(), before.version())) {
            SecondhandOrder current = load(next.tenantId(), next.orderId());
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(action + " 条件更新失败，订单已被并发修改: "
                    + current.orderState() + "/v" + current.version());
        }
        audit.record(StateMove.of(action, before, next, actor, traceId));
        if (!before.paymentState().fullyRefunded() && next.paymentState().fullyRefunded()) {
            // 钱已经全退给买家 ⇒ 这笔交易的货不必再送：收口"还没开始跑"的跑腿单（V155）。
            // 已接单的单不在这一步处理，理由见 ErrandSettlementService#invalidateSource。
            errandInvalidation.invalidateSource(next.tenantId(), next.orderId(), traceId);
        }
        return next;
    }

    void publish(EventKind kind, SecondhandOrder order, String traceId, Object payload) {
        events.publish(DomainEventEnvelope.of(kind, identifiers.nextPublicId().value(), order.orderId().value(),
                order.tenantId(), time.now(), traceId, payload));
    }

    void notify(PublicId recipient, SecondhandOrder order, String templateKey) {
        notifications.notify(new NotificationPort.Notice(order.tenantId(), recipient, templateKey, order.orderId(),
                Map.of("orderNo", order.orderNo()), time.now()));
    }

    void notifyBoth(SecondhandOrder order, String templateKey) {
        notify(order.buyerId(), order, templateKey);
        notify(order.sellerId(), order, templateKey);
    }

    Supervision supervisionFor(ActiveTenant actor, String reason, String approvalRef) {
        Instant now = time.now();
        return actor.role().administrative()
                ? new Supervision(actor.actorId(), actor.role(), reason, requireApproval(approvalRef), now)
                : Supervision.byParty(actor.actorId(), actor.role(), reason, now);
    }

    static String reason(String provided, String fallback) {
        return provided == null || provided.isBlank() ? fallback : provided;
    }

    static String requireApproval(String approvalRef) {
        return Invariant.requireText(approvalRef, ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                "管理员强制操作必须携带审批引用");
    }
}

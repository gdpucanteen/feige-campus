package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.ReservationState;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown;
import com.feige.v2.commerce.domain.policy.SecondhandFeeCalculator;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandChannelFeeEstimate;
import com.feige.v2.commerce.domain.policy.SecondhandPaymentRoute;
import com.feige.v2.commerce.domain.policy.SecondhandOrderImageRetentionSettings;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.PriceChange;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOffer;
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
import com.feige.v2.commerce.port.SecondhandOrderTermsPort;
import com.feige.v2.commerce.port.SecondhandOrderListingSnapshotRepository;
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
    private SecondhandOrderTermsPort orderTerms;
    private SecondhandOrderListingSnapshotRepository listingSnapshots;
    private java.util.function.LongFunction<SecondhandOrderImageRetentionSettings> imageRetentionSettings =
            tenantId -> SecondhandOrderImageRetentionSettings.DEFAULTS;
    private SecondhandMeetingService meetings;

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

    private com.feige.v2.commerce.port.SecondhandOfferRepository offers;

    void setSecondhandOffers(com.feige.v2.commerce.port.SecondhandOfferRepository offers) {
        this.offers = Objects.requireNonNull(offers, "offers");
    }

    void setOrderTerms(SecondhandOrderTermsPort orderTerms) {
        this.orderTerms = Objects.requireNonNull(orderTerms, "orderTerms");
    }

    void setListingSnapshots(SecondhandOrderListingSnapshotRepository listingSnapshots) {
        this.listingSnapshots = Objects.requireNonNull(listingSnapshots, "listingSnapshots");
    }

    void setImageRetentionSettings(
            java.util.function.LongFunction<SecondhandOrderImageRetentionSettings> settings) {
        this.imageRetentionSettings = Objects.requireNonNull(settings, "settings");
    }

    void setSecondhandMeetings(SecondhandMeetingService meetings) {
        this.meetings = Objects.requireNonNull(meetings, "meetings");
    }

    List<SecondhandOrderTermsPort.Evidence> currentOrderTerms() {
        if (orderTerms == null) throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("订单条款未装配");
        return orderTerms.currentOrderTerms().stream().map(term -> new SecondhandOrderTermsPort.Evidence(
                term, orderTerms.currentTermsContent(term), null, null)).toList();
    }

    List<SecondhandOrderTermsPort.Evidence> orderTerms(SecondhandOrder order) {
        if (orderTerms == null) throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("订单条款未装配");
        return orderTerms.findForOrder(order.tenantId(), order.orderId());
    }

    Optional<SecondhandOrderListingSnapshotRepository.Snapshot> listingSnapshot(SecondhandOrder order) {
        return listingSnapshots == null ? Optional.empty() : listingSnapshots.find(order.tenantId(), order.orderId());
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
    private volatile SecondhandCheckoutQuoteSigner checkoutQuoteSigner;
    private volatile SecondhandCampaignSubsidyService campaignSubsidies;
    private volatile SecondhandCampusService campaignCampuses;

    void setCampaignSubsidies(SecondhandCampaignSubsidyService service) {
        this.campaignSubsidies = Objects.requireNonNull(service, "service");
    }

    void setCampaignCampuses(SecondhandCampusService campuses) {
        this.campaignCampuses = Objects.requireNonNull(campuses, "campuses");
    }

    void setCheckoutQuoteSigner(SecondhandCheckoutQuoteSigner signer) {
        this.checkoutQuoteSigner = Objects.requireNonNull(signer, "signer");
    }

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
     * 售后退款的出款账户：放款腿实际到账后只能从卖家钱包回冲。0 天冻结不会写台账，
     * 因此台账缺失时严格读取既有卖家钱包，不能再把已放款订单误判为担保户出款。
     */
    PublicId refundFundingAccount(SecondhandOrder order) {
        boolean payoutArrived = order.settlementState() == SettlementState.SETTLED
                || settlementLegSucceeded(order, SettlementCommand.SettlementKind.ESCROW_RELEASE);
        if (!payoutArrived) {
            return null;
        }
        if (payoutHolds != null) {
            Optional<PublicId> heldWallet = payoutHolds.releasedWalletOf(order.tenantId(), order.orderId());
            if (heldWallet.isPresent()) {
                return heldWallet.get();
            }
        }
        return payments.settlementAccountOf(order.tenantId(), order.sellerId());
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
    private volatile com.feige.v2.commerce.port.SecondhandOrderConversationLinkPort orderConversationLinks =
            com.feige.v2.commerce.port.SecondhandOrderConversationLinkPort.NOOP;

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

    void setOrderConversationLinks(
            com.feige.v2.commerce.port.SecondhandOrderConversationLinkPort links) {
        this.orderConversationLinks = links == null
                ? com.feige.v2.commerce.port.SecondhandOrderConversationLinkPort.NOOP : links;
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

    TradeApplicationService.CheckoutQuote quoteCheckout(ActiveTenant buyer, SecondhandListing listing,
            SecondhandOffer offer, Money errandFee, Integer errandPricingRevision, SecondhandPaymentRoute paymentRoute) {
        Invariant.check(listing.purchasable() && !listing.anonymous(), ErrorCode.CONFLICT, "商品当前不可下单");
        Invariant.check(!listing.sellerId().equals(buyer.actorId()), ErrorCode.VALIDATION_FAILED,
                "不能购买自己发布的商品");
        Instant now = time.now();
        if (offer != null) {
            Invariant.check(offer.tenantId() == buyer.tenantId() && offer.listingId().equals(listing.listingId())
                            && offer.buyerId().equals(buyer.actorId()) && offer.sellerId().equals(listing.sellerId()),
                    ErrorCode.VALIDATION_FAILED, "还价与本次下单的商品/买家不一致");
            offer.requireListingVersion(listing.version());
            Invariant.check(offer.state() == SecondhandOffer.State.ACCEPTED && !offer.expired(now),
                    ErrorCode.CONFLICT, "还价当前不可用于下单，请刷新");
        }
        int convertingUnits = exclusiveForCheckout(listing, buyer.actorId(), offer, 1, now) != null ? 1 : 0;
        Money price = offer == null ? listing.price() : offer.amount();
        var config = checkoutSettings(buyer.tenantId());
        if (config.isPresent()) {
            var policy = config.get().settings().operational();
            if (price.isZero()) policy.freeGiftPolicy().requireAllowed(listing.category());
            SecondhandBuyerReservations.requireCapacity(orders, offers, buyer.tenantId(), buyer.actorId(),
                    1 - convertingUnits, policy.buyerReservationLimit(), now);
            SecondhandBuyerReservations.requireCooldown(orders, offers, buyer.tenantId(), buyer.actorId(),
                    listing.listingId(), policy.buyerCancellationCooldownMinutes(), now);
        }
        var pricing = withCampaignSubsidy(checkoutPricing(price, buyer.tenantId(), buyer.actorId(), now,
                errandFee, paymentRoute, config), listing, buyer.tenantId(), buyer.actorId(), now, config, false);
        var fees = pricing.fees();
        String facts = checkoutFacts(buyer.tenantId(), buyer.actorId(), listing.listingId(),
                listing.version(), offer == null ? null : offer.id(), errandPricingRevision, pricing, paymentRoute);
        Instant expiresAt = now.plus(tradeNodeSettings(buyer.tenantId()).checkoutQuoteWindow());
        if (offer != null && offer.expiresAt().isBefore(expiresAt)) expiresAt = offer.expiresAt();
        expiresAt = Instant.ofEpochSecond(expiresAt.getEpochSecond());
        Invariant.check(time.now().isBefore(expiresAt), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "下单报价已过期，请重新确认");
        return new TradeApplicationService.CheckoutQuote(listing.version(), fees.itemAmount(),
                fees.buyerServiceFee(), fees.errandFee(), fees.buyerTotal(),
                requireCheckoutQuoteSigner().sign(facts, expiresAt), expiresAt,
                pricing.campaignKey(), fees.subsidyDiscount(), pricing.subsidySettingsRevision());
    }

    /** 下单整链（幂等占有 + 订单 + 库存预占 + 两次 CAS + 审计）一个工作单元。 */
    SecondhandOrder placeOrderInTx(PlaceSecondhandOrder command, ActiveTenant actor,
                                   IdempotencyKey idempotencyKey) {
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PLACE);
        String fingerprint = orderFingerprint(command.tenantId(), command.listingId(), command.buyerId(),
                command.price(), command.quantity(), command.pickupAddress(), command.remark(),
                command.consentedAgreementRevisionIds(), command.confirmedListingVersion(), command.offerId(),
                command.quoteFingerprint(), command.meeting());
        Instant now = time.now();
        var existing = lookupPlacedOrder(scopedKey, command.tenantId(), fingerprint);
        if (existing.isPresent()) return existing.get();
        var config = command.price().isZero() && secondhandSettings != null
                ? secondhandSettings.findForShare(command.tenantId()) : checkoutSettings(command.tenantId());
        int reservationLimit = config.map(row -> row.settings().operational().buyerReservationLimit()).orElse(0);
        int cooldownMinutes = config.map(row -> row.settings().operational().buyerCancellationCooldownMinutes()).orElse(0);
        if (reservationLimit > 0 || cooldownMinutes > 0) {
            orders.lockBuyerReservations(command.tenantId(), command.buyerId());
            // 等待买家锁期间，另一个实例可能已提交同一幂等请求。
            var replay = lookupPlacedOrder(scopedKey, command.tenantId(), fingerprint);
            if (replay.isPresent()) return replay.get();
        }
        String category = null;
        SecondhandListing listing = null;
        SecondhandOffer exclusive = null;
        if (listings != null) {
            var lockedListing = listings.findByIdInTenantForUpdate(command.listingId(), command.tenantId());
            if (offers != null || lockedListing.isEmpty() || !lockedListing.get().purchasable()) {
                // 同键首单可能刚在商品锁释放之前提交，优先返回已成立的订单。
                var replay = lookupPlacedOrder(scopedKey, command.tenantId(), fingerprint);
                if (replay.isPresent()) return replay.get();
            }
            listing = lockedListing.orElseThrow(
                    () -> ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在"));
            Invariant.check(listing.sellerId().equals(command.sellerId()), ErrorCode.CONFLICT,
                    "订单卖家与商品归属不一致");
            now = time.now();
            category = listing.category();
            Invariant.check(!listing.anonymous(), ErrorCode.CONFLICT,
                    "历史匿名商品不可下单，请卖家重新实名发布");
            Invariant.check(listing.state() != SecondhandListing.State.LOCKED, ErrorCode.QUOTA_EXCEEDED,
                    "商品库存已被抢完，请稍后重试");
            Invariant.check(listing.purchasable(), ErrorCode.CONFLICT, "商品当前不可下单: " + listing.state());
            if (listing.categoryDisclosure().templateVersion() > 0 && command.confirmedListingVersion() == null) {
                var replay = lookupPlacedOrder(scopedKey, command.tenantId(), fingerprint);
                if (replay.isPresent()) return replay.get();
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("下单前请查看并确认当前商品披露");
            }
            // HTTP 适配器有读到的商品版本，覆盖议价与交付条件。直接下单的调用方须核对货款价。
            Long expectedVersion = command.confirmedListingVersion() != null
                    ? command.confirmedListingVersion() : command.observedListingVersion();
            boolean unchanged = expectedVersion == null
                    ? listing.price().equals(command.price())
                    : listing.version() == expectedVersion;
            if (!unchanged) {
                var replay = lookupPlacedOrder(scopedKey, command.tenantId(), fingerprint);
                if (replay.isPresent()) return replay.get();
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("商品信息已更新，请刷新并重新确认");
            }
            SecondhandOffer selected = offers == null || command.offerId() == null ? null
                    : offers.findById(command.tenantId(), command.offerId())
                            .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("还价不存在"));
            if (selected != null) {
                Invariant.check(selected.amount().equals(command.price())
                                && selected.buyerId().equals(command.buyerId())
                                && selected.sellerId().equals(command.sellerId())
                                && selected.listingId().equals(command.listingId()),
                        ErrorCode.VALIDATION_FAILED, "还价与本次下单不一致");
                if (command.quoteFingerprint() != null && selected.expired(now)) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("下单报价已过期，请重新确认");
                }
                selected.requireListingVersion(listing.version());
                Invariant.check(selected.state() == SecondhandOffer.State.ACCEPTED && !selected.expired(now),
                        ErrorCode.CONFLICT, "还价当前不可用于下单，请刷新");
            }
            exclusive = exclusiveForCheckout(listing, command.buyerId(), selected, command.quantity(), now);
        }
        SecondhandBuyerReservations.requireCapacity(orders, offers, command.tenantId(), command.buyerId(),
                command.quantity() - (exclusive == null ? 0 : 1), reservationLimit, now);
        if (command.price().isZero() && config.isPresent()) {
            config.get().settings().operational().freeGiftPolicy().requireAllowed(category);
        }
        SecondhandBuyerReservations.requireCooldown(orders, offers, command.tenantId(), command.buyerId(),
                command.listingId(), cooldownMinutes, now);
        List<SecondhandOrderTermsPort.Term> applicableTerms =
                orderTerms == null ? List.of() : orderTerms.lockCurrentOrderTerms();
        Set<String> acceptedAgreementRevisions =
                SecondhandOrderAgreementGuard.validate(applicableTerms, command.consentedAgreementRevisionIds());
        Invariant.check(acceptedAgreementRevisions.isEmpty() || actor.actorId().equals(command.buyerId()),
                ErrorCode.ACCESS_DENIED, "只能以本人身份同意订单条款");
        var pricing = checkoutPricing(command.price(), command.tenantId(), command.buyerId(), now,
                command.errandFee(), command.paymentRoute(), config);
        if (listing != null) {
            pricing = withCampaignSubsidy(pricing, listing, command.tenantId(), command.buyerId(), now, config, true);
        }
        var fees = pricing.fees();
        if (pricing.subsidyDiscount().isPositive()) {
            Invariant.check(command.quoteFingerprint() != null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "订单含校园专题优惠，请先获取并确认最新报价");
        }
        com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Snapshot meeting = null;
        if (command.meeting() != null) {
            Invariant.check(meetings != null && listing != null, ErrorCode.CAPABILITY_NOT_CONFIGURED,
                    "面交预约服务尚未接入");
            Invariant.check(command.pickupAddress() == null || command.pickupAddress().isBlank(), ErrorCode.VALIDATION_FAILED,
                    "请选择公共面交地点或填写自取地点其中一种");
            meeting = meetings.prepare(command.tenantId(), listing, command.meeting());
        }
        if (command.quoteFingerprint() != null) {
            String currentFacts = checkoutFacts(command.tenantId(), command.buyerId(), command.listingId(),
                    command.observedListingVersion(), command.offerId(), command.errandPricingRevision(), pricing,
                    command.paymentRoute());
            Invariant.check(requireCheckoutQuoteSigner().valid(command.quoteFingerprint(), currentFacts, time.now()),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "下单报价已过期或计价条件已变化，请重新确认");
        }
        PublicId orderId = identifiers.nextPublicId();
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                        command.tenantId(), ACTION_PLACE, orderId, now, null, fingerprint)),
                ErrorCode.CONFLICT, "下单请求正在处理中，请以同一幂等键重试");

        // 合票（owner 2026-11-09）：买家承担时把预估跑腿费并进"这张票"的买家实付，
        // 于是 order.price()（= buyerTotal）就是支付意图金额，下单页"商品 + 预估运费"一次付清。
        SecondhandOrder created = SecondhandOrder.open(new SecondhandOrder.NewOrder(orderId, command.tenantId(),
                identifiers.nextOrderNo(command.tenantId(), OrderNumberGenerator.Channel.SECONDHAND, now),
                command.listingId(), command.sellerId(), command.buyerId(),
                listing == null ? command.itemTitle() : listing.title(),
                fees.buyerTotal(), now, command.pickupAddress(), command.remark(),
                fees.itemAmount().isZero(),
                fees.itemAmount().isZero() ? now.plus(giftClaimWindow(command.tenantId())) : null));
        Supervision buyer = Supervision.byParty(actor.actorId(), actor.role(), "买家下单", now);
        if (!orders.insert(created)) {
            // 唯一键冲突说明同一订单已被其他实例落库，直接返回既有事实而不是重复执行。
            SecondhandOrder concurrent = load(command.tenantId(), orderId);
            idempotency.complete(scopedKey, concurrent.orderId(), time.now());
            return concurrent;
        }
        if (listingSnapshots != null) {
            SecondhandOrderImageRetentionSettings imageRetention = imageRetentionSettings.apply(created.tenantId());
            listingSnapshots.freeze(created.orderId(), Objects.requireNonNull(listing, "locked listing"),
                    imageRetention.releaseAfter(created.createdAt()));
        }
        if (meeting != null) meetings.attach(created, meeting);
        if (orderTerms != null) {
            orderTerms.bindToOrder(created.tenantId(), created.orderId(), created.buyerId(), applicableTerms,
                    List.copyOf(acceptedAgreementRevisions), now);
        }
        orderConversationLinks.bindOrderToExistingConversation(command.tenantId(), created.orderId());
        audit.record(StateMove.of(ACTION_PLACE, created, created, buyer, command.traceId()));
        if (pricing.subsidyDiscount().isPositive()) {
            SecondhandCampaignSubsidyService subsidyService = requireCampaignSubsidies();
            subsidyService.reserve(command.tenantId(), pricing.campaignKey(), pricing.subsidySettingsRevision(),
                    orderId, command.buyerId(), pricing.subsidyDiscount(),
                    pricing.campaign().subsidy().perBuyerCapMinor() == 0 ? Money.ZERO_CNY
                            : Money.ofCnyMinor(pricing.campaign().subsidy().perBuyerCapMinor()),
                    "secondhand.subsidy.reserve:" + orderId.value());
        }
        freezeFees(command.tenantId(), created.orderId(), fees, now, command.errandPricingRevision(),
                command.paymentRoute(), pricing.channelFeeEstimate(), pricing.campaignKey(),
                pricing.subsidySettingsRevision());

        Optional<ReservationRepository.Reservation> held = reservations.hold(new ReservationRepository.Ticket(
                command.listingId(), orderId, command.tenantId(), command.quantity(), scopedKey));
        if (held.isEmpty()) {
            SecondhandOrder closed = created.close(buyer, TradeOrderState.CREATED, created.version());
            commit(created, closed, ACTION_CLOSE, buyer, command.traceId());
            reservations.release(command.listingId(), orderId, "库存预占失败");
            idempotency.abandon(scopedKey);
            throw ErrorCode.QUOTA_EXCEEDED.of("商品库存已被抢完，请稍后重试");
        }
        if (exclusive != null) {
            Invariant.check(offers.update(exclusive.consume(orderId, time.now()), exclusive.version(),
                    SecondhandOffer.State.ACCEPTED), ErrorCode.CONFLICT, "独占购买窗口已释放，请刷新后重试");
        }
        SecondhandOrder reserved = created.reserve(TradeOrderState.CREATED, created.version(), now);
        commit(created, reserved, ACTION_RESERVE, buyer, command.traceId());
        idempotency.complete(scopedKey, reserved.orderId(), time.now());
        lockListingOnReservation(reserved);
        notify(reserved.sellerId(), reserved, "secondhand.order.created");
        return reserved;
    }

    Optional<SecondhandOrder> replayPlacedOrder(ActiveTenant actor, IdempotencyKey key, PublicId listingId,
            Money submittedPrice, String pickupAddress, String remark, List<String> consentedRevisionIds,
            Long confirmedListingVersion, PublicId offerId, String quoteFingerprint,
            com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Selection meeting) {
        String fingerprint = orderFingerprint(actor.tenantId(), listingId, actor.actorId(), submittedPrice,
                1, pickupAddress, remark, consentedRevisionIds, confirmedListingVersion, offerId, quoteFingerprint, meeting);
        return lookupPlacedOrder(key.scopedTo(actor.actorId(), ACTION_PLACE), actor.tenantId(), fingerprint);
    }

    private Optional<SecondhandOrder> lookupPlacedOrder(String scopedKey, long tenantId, String fingerprint) {
        return idempotency.lookup(scopedKey).map(claim -> {
            Invariant.check(claim.tenantId() == tenantId, ErrorCode.IDEMPOTENT_KEY_REUSED, "同一幂等键不能跨学校复用");
            Invariant.check(claim.completed(), ErrorCode.CONFLICT,
                    "同一幂等键的下单仍在执行中，请稍后以同一键重试");
            RequestFingerprint.requireSame(claim, fingerprint);
            return load(tenantId, claim.resultId());
        });
    }

    private static String orderFingerprint(long tenantId, PublicId listingId, PublicId buyerId, Money price,
            int quantity, String pickupAddress, String remark, List<String> consentedRevisionIds,
            Long confirmedListingVersion, PublicId offerId, String quoteFingerprint,
            com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Selection meeting) {
        String base = RequestFingerprint.of(tenantId, listingId, buyerId, price, quantity, pickupAddress, remark);
        if (consentedRevisionIds != null && !consentedRevisionIds.isEmpty()) {
            base = RequestFingerprint.of(base, consentedRevisionIds.stream().sorted().toList());
        }
        if (confirmedListingVersion != null) {
            base = RequestFingerprint.of(base, confirmedListingVersion);
        }
        if (quoteFingerprint != null) base = RequestFingerprint.of(base, offerId, quoteFingerprint);
        return meeting == null ? base : RequestFingerprint.of(base, meeting.placeCode(), meeting.policyVersion(), meeting.at());
    }

    private SecondhandCheckoutQuoteSigner requireCheckoutQuoteSigner() {
        var signer = checkoutQuoteSigner;
        if (signer == null) throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("下单报价服务未装配");
        return signer;
    }

    private static String checkoutFacts(long tenantId, PublicId buyerId, PublicId listingId, Long listingVersion,
                                           PublicId offerId, Integer errandPricingRevision,
                                           CheckoutPricing pricing, SecondhandPaymentRoute paymentRoute) {
        var fees = pricing.fees();
        String fingerprint = RequestFingerprint.of("secondhand-checkout", tenantId, buyerId, listingId, listingVersion,
                offerId, errandPricingRevision, fees.itemAmount(), fees.buyerServiceFee(), fees.errandFee(),
                fees.buyerTotal(), fees.sellerNet(), fees.platformRevenue(), fees.subsidyDiscount(),
                pricing.campaignKey(), pricing.subsidySettingsRevision(), pricing.feePolicyVersion());
        if (paymentRoute == null) return fingerprint;
        var estimate = pricing.channelFeeEstimate();
        return RequestFingerprint.of(fingerprint, paymentRoute.channel(), paymentRoute.merchantId(),
                estimate == null ? null : estimate.settingsVersion(),
                estimate == null ? null : estimate.amounts());
    }

    /**
     * 孤儿到账先落可查询审计；自动原路退款由支付事件处理器在同一工作单元内调用
     * {@code RefundApplicationService.initiateRefundInTx}，本类不绕过资金域账本/渠道退款链。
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
        redeemCampaignSubsidy(paid, notice.messageId());
        if (!reservations.consume(order.listingId(), order.orderId())) {
            // 预约已失效：钱到账但不能履约，立刻转入待退款，资金不得悬空。
            // 登记工单并投命令——此前这里只翻标记、没有生成退款命令，钱就此卡在担保户（P0-F 顺带修）。
            SecondhandOrder cancelled = paid.cancel(paid.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                    channel, TradeOrderState.PAID, paid.version());
            commit(paid, cancelled, ACTION_CANCEL, channel, notice.traceId());
            reservations.release(order.listingId(), order.orderId(), "预约失效转退款");
            // 库存归还必须与商品放回在售同一出口（returnReservation javadoc 的不变量）：
            // 此前漏放 LOCKED → ON_SALE，商品停在 LOCKED——浏览不可见、库存已归还，
            // 卖家不能下架（remove 拒绝 LOCKED）、relist 只收 REMOVED，用户侧无任何恢复路径。
            releaseListingToOnSale(cancelled);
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
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        if (order.freeGift() && !"CAMPUS_PICKUP".equals(command.carrierCode())
                && !"IN_PERSON".equals(command.carrierCode())) {
            throw ErrorCode.VALIDATION_FAILED.of("免费赠送订单仅支持校内自取或当面交付");
        }
        if ("EXPRESS".equals(command.carrierCode())
                && (command.trackingNo() == null || command.trackingNo().isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("EXPRESS 发货必须提供运单号（快递单号）");
        }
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
        return onSecondhandCompleted(received);
    }

    /**
     * 二手成交成长体系接线：确认收货（人工或自动）→ 卖家 +10 积分。
     *
     * <p>状态机 CAS 保证订单只会从 SHIPPED 迁到 COMPLETED 一次；重放/重复确认由领域层拒绝，
     * 不在这里做额外幂等键。放款（release）是资金动作不是成交事件，不重复加分。
     * 注：原"二手成交 +1 信用分"随 user_credit（V115）整体下线，这里只保留积分接线。
     */
    private SecondhandOrder onSecondhandCompleted(SecondhandOrder order) {
        SecondhandOrder completed = order;
        if (!order.freeGift() && !order.paymentRequired() && hasFrozenSubsidy(order)) {
            completed = disburseZeroPayCampaignSubsidy(order);
        }
        growth.awardPoints(completed.sellerId(), "SECONDHAND_DEAL", "secondhand:" + completed.orderId().value());
        return completed;
    }

    /** 全额优惠使商品实付为零时，签收即完成交付，不等待不存在的渠道担保回执。 */
    private SecondhandOrder disburseZeroPayCampaignSubsidy(SecondhandOrder order) {
        var reservation = requireCampaignSubsidies().reservationForOrder(order.tenantId(), order.orderId());
        if (reservation.state() == ReservationState.RESERVED) {
            campaignSubsidies.redeem(order.tenantId(), reservation.id(),
                    "secondhand.subsidy.redeem:zero-pay:" + order.orderId().value());
        }
        PublicId sellerWallet = payments.ensureSettlementAccount(order.tenantId(), order.sellerId(),
                PaymentQueryPort.SettlementPurpose.WALLET, Money.CNY);
        String eventId = orderSubsidyPayoutEventId(order);
        disburseCampaignSubsidy(order, sellerWallet, "zero-pay:" + order.orderId().value());
        Supervision accounting = Supervision.bySystem(policy.systemOperatorId(), "全额专题补贴拨付", eventId,
                time.now());
        SecondhandOrder settled = order.confirmSubsidySettlement(eventId, accounting, order.orderState(),
                order.version());
        return commit(order, settled, "secondhand.subsidy.settled", accounting, eventId);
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
        // Source errand placement takes the same source-row lock before checking/creating an
        // in-flight errand. Keep this lock through the refund CAS and synchronous invalidation.
        SecondhandOrder order = orders.findByIdInTenantForUpdate(receipt.orderId(), receipt.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + receipt.orderId()));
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
        reverseCampaignSubsidy(refunded, receipt.messageId());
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
        // 命令 ACCEPTED 只代表入队，不代表资金到账；冻结台账改由放款 APPLIED 回执激活。
        return new Release(requested, submission);
    }

    /** 结算回执：分腿成功事实、失败回退与整体完成在同一工作单元收敛。 */
    SecondhandOrder recordSettlementResultInTx(SettlementReceipt receipt) {
        SecondhandOrder order = load(receipt.tenantId(), receipt.orderId());
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                reason(receipt.reason(), "结算回执"), receipt.businessEventId(), time.now());
        boolean platformFeeLeg = order.secondhandPlatformFeeEventId().equals(receipt.businessEventId());
        boolean payoutLeg = order.escrowReleaseEventId().equals(receipt.businessEventId());
        Invariant.check(platformFeeLeg || payoutLeg, ErrorCode.VALIDATION_FAILED,
                "结算回执幂等键与订单不匹配: " + receipt.businessEventId());
        if (!receipt.success()) {
            SecondhandOrder failed = order.failSettlement(receipt.businessEventId(), channel,
                    order.orderState(), order.version());
            commit(order, failed, ACTION_SETTLEMENT_RECEIPT, channel, receipt.traceId());
            notify(failed.sellerId(), failed, "secondhand.escrow.failed");
            return failed;
        }

        boolean recordedNow = recordSettlementLegSuccess(order, receipt, platformFeeLeg);
        if (payoutLeg && recordedNow && payoutHolds != null) {
            Invariant.check(receipt.amount() != null && receipt.payeeAccountId() != null,
                    ErrorCode.VALIDATION_FAILED, "放款到账回执缺少实际金额或收款账户，拒绝激活冻结");
            payoutHolds.hold(order.tenantId(), order.orderId(), order.sellerId(), receipt.payeeAccountId(),
                    receipt.amount(), time.now());
        }
        boolean feeRequired = platformFeeLegRequired(order);
        boolean subsidyRequired = subsidyLegRequired(order);
        boolean payoutSucceeded = settlementLegSucceeded(order, SettlementCommand.SettlementKind.ESCROW_RELEASE);
        boolean feeSucceeded = !feeRequired
                || settlementLegSucceeded(order, SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE);
        if (payoutSucceeded && feeSucceeded && subsidyRequired) {
            PublicId sellerWallet = payments.ensureSettlementAccount(order.tenantId(), order.sellerId(),
                    PaymentQueryPort.SettlementPurpose.WALLET, Money.CNY);
            disburseCampaignSubsidy(order, sellerWallet, receipt.traceId());
        }
        boolean subsidySucceeded = !subsidyRequired || settlementLegSucceeded(orderSubsidyPayoutEventId(order));
        if (!payoutSucceeded || !feeSucceeded || !subsidySucceeded) {
            // 单腿成功只落幂等事实；佣金未到时不得提前释放担保/发布完成事件。
            return order;
        }

        SecondhandOrder settled = order.confirmSettlement(order.escrowReleaseEventId(), channel,
                order.orderState(), order.version());
        commit(order, settled, ACTION_SETTLEMENT_RECEIPT, channel, receipt.traceId());
        markListingSold(settled);
        publish(EventKind.SECONDHAND_COMPLETED, settled, receipt.traceId(),
                new CompletedPayload(settled.orderId(), settled.buyerId(), settled.sellerId(),
                        settled.heldBalance().minor()));
        notify(settled.sellerId(), settled, "secondhand.escrow.released");
        return settled;
    }

    private static String settlementLegKey(String businessEventId) {
        return "secondhand.settlement-leg:" + businessEventId;
    }

    /** 无迁移复用 idempotent_command 固化成功腿；同键不同金额/收款账户显式 409。 */
    private boolean recordSettlementLegSuccess(SecondhandOrder order, SettlementReceipt receipt,
            boolean platformFeeLeg) {
        String kind = platformFeeLeg
                ? SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE.name()
                : SettlementCommand.SettlementKind.ESCROW_RELEASE.name();
        return recordSettlementLegSuccess(order, receipt.businessEventId(), kind, receipt.amount(),
                receipt.payeeAccountId());
    }

    private boolean recordSettlementLegSuccess(SecondhandOrder order, String businessEventId,
            String kind, Money amount, PublicId payeeAccountId) {
        String scopedKey = settlementLegKey(businessEventId);
        String fingerprint = RequestFingerprint.of(order.tenantId(), order.orderId(), businessEventId,
                kind, amount, payeeAccountId);
        Optional<IdempotentCommandRepository.Claim> seen = idempotency.lookup(scopedKey);
        if (seen.isPresent()) {
            RequestFingerprint.requireSame(seen.get(), fingerprint);
            Invariant.check(seen.get().completed(), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                        "结算腿成功事实仍在处理中: " + businessEventId);
            return false;
        }
        Instant now = time.now();
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey,
                        policy.systemOperatorId(), order.tenantId(), "secondhand.settlement-leg-succeeded",
                        order.orderId(), now, null, fingerprint)),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "结算腿成功事实正在处理中: " + businessEventId);
        idempotency.complete(scopedKey, order.orderId(), now);
        return true;
    }

    private boolean settlementLegSucceeded(SecondhandOrder order, SettlementCommand.SettlementKind kind) {
        String eventId = kind == SettlementCommand.SettlementKind.ESCROW_RELEASE
                ? order.escrowReleaseEventId() : order.secondhandPlatformFeeEventId();
        return idempotency.lookup(settlementLegKey(eventId))
                .filter(IdempotentCommandRepository.Claim::completed)
                .isPresent();
    }

    private boolean settlementLegSucceeded(String eventId) {
        return idempotency.lookup(settlementLegKey(eventId))
                .filter(IdempotentCommandRepository.Claim::completed)
                .isPresent();
    }

    private static String orderSubsidyPayoutEventId(SecondhandOrder order) {
        return order.orderId().value() + ":SECONDHAND_SUBSIDY_PAYOUT";
    }

    private boolean platformFeeLegRequired(SecondhandOrder order) {
        return feeSnapshots != null && feeSnapshots.find(order.tenantId(), order.orderId())
                .map(snapshot -> snapshot.platformFeeOn(order.heldBalance()).isPositive())
                .orElse(false);
    }

    private boolean subsidyLegRequired(SecondhandOrder order) {
        return feeSnapshots != null && feeSnapshots.find(order.tenantId(), order.orderId())
                .map(snapshot -> snapshot.subsidyPayoutOn(order.heldBalance()).isPositive())
                .orElse(false);
    }

    private void redeemCampaignSubsidy(SecondhandOrder order, String paymentEventId) {
        if (!hasFrozenSubsidy(order)) return;
        var reservation = requireCampaignSubsidies().reservationForOrder(order.tenantId(), order.orderId());
        if (reservation.state() == ReservationState.RESERVED) {
            campaignSubsidies.redeem(order.tenantId(), reservation.id(),
                    "secondhand.subsidy.redeem:" + paymentEventId);
        }
    }

    private void reverseCampaignSubsidy(SecondhandOrder order, String refundEventId) {
        SecondhandFeeSnapshot snapshot = frozenSubsidy(order);
        if (snapshot == null) return;
        Money cumulativeReversal = snapshot.subsidyReversalOn(order.refundedAmount());
        if (!cumulativeReversal.isPositive()) return;
        var reservation = requireCampaignSubsidies().reservationForOrder(order.tenantId(), order.orderId());
        if (cumulativeReversal.isGreaterThan(reservation.reversedAmount())) {
            campaignSubsidies.reverseRefund(order.tenantId(), reservation.id(), cumulativeReversal,
                    "secondhand.subsidy.refund:" + refundEventId);
        }
    }

    private void disburseCampaignSubsidy(SecondhandOrder order, PublicId sellerWalletId, String traceId) {
        SecondhandFeeSnapshot snapshot = frozenSubsidy(order);
        if (snapshot == null) return;
        Money amount = snapshot.subsidyPayoutOn(order.heldBalance());
        if (!amount.isPositive()) return;
        String eventId = orderSubsidyPayoutEventId(order);
        var reservation = requireCampaignSubsidies().reservationForOrder(order.tenantId(), order.orderId());
        campaignSubsidies.disburseToSeller(order.tenantId(), reservation.id(), sellerWalletId, amount,
                "secondhand.subsidy.payout:" + eventId);
        recordSettlementLegSuccess(order, eventId, "SECONDHAND_SUBSIDY_PAYOUT", amount, sellerWalletId);
    }

    private boolean hasFrozenSubsidy(SecondhandOrder order) {
        return frozenSubsidy(order) != null;
    }

    private SecondhandFeeSnapshot frozenSubsidy(SecondhandOrder order) {
        return feeSnapshots == null ? null : feeSnapshots.find(order.tenantId(), order.orderId())
                .filter(snapshot -> snapshot.subsidyDiscount().isPositive()).orElse(null);
    }

    // ------------------------------------------------------------------ 取消 / 关闭 / 改价

    /** 取消整链（CAS + 审计 + 库存归还 + 在途退款命令投递）一个工作单元。 */
    SecondhandOrder cancelInTx(CancelOrder command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        if (order.orderState().awaitingPayment() && order.buyerId().equals(actor.actorId())
                && order.tenantId() == actor.tenantId() && !actor.role().administrative()
                && checkoutSettings(order.tenantId()).map(config ->
                        config.settings().operational().buyerCancellationCooldownMinutes() > 0).orElse(false)) {
            orders.lockBuyerReservations(order.tenantId(), order.buyerId());
        }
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
        SecondhandOrder order = orders.findByIdInTenantForUpdate(command.orderId(), command.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + command.orderId()));
        Invariant.check(!payments.hasLiveSecondhandPayment(order.tenantId(), order.orderId()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单已有进行中的支付单，不能降价");
        Instant now = time.now();
        Supervision supervision = supervisionFor(actor, "卖家降价", null);
        SecondhandFeeSnapshot previousSnapshot = feeSnapshots == null ? null
                : feeSnapshots.find(order.tenantId(), order.orderId())
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("降价缺少原订单费用快照: " + order.orderId()));
        Invariant.check(previousSnapshot == null || previousSnapshot.channelFeeEstimate() == null,
                ErrorCode.CONFLICT, "订单已冻结渠道费用估算，请取消未付款订单后重新报价");
        Invariant.check(previousSnapshot == null || previousSnapshot.subsidyDiscount().isZero(),
                ErrorCode.CONFLICT, "已冻结专题补贴的订单不可原位改价，请取消后重新报价");
        Money oldItemPrice = previousSnapshot == null ? order.price() : previousSnapshot.itemAmount();
        Invariant.check(command.newPrice().isLessThan(oldItemPrice), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "商品价只允许下调: " + oldItemPrice + " → " + command.newPrice());
        Money errandFee = previousSnapshot == null ? Money.ZERO_CNY : previousSnapshot.errandFee();
        SecondhandFeeBreakdown fees = calculateFees(command.newPrice(), order.tenantId(),
                order.buyerId(), now).withErrandFee(errandFee);
        SecondhandOrder reprised = order.reprice(fees.buyerTotal(), supervision, order.orderState(),
                order.version());
        commit(order, reprised, ACTION_REPRICE, supervision, command.traceId());
        // 订单价是买家总应付；快照与订单必须在同一事务使用同一个重算结果。
        if (feeSnapshots != null) {
            SecondhandFeeSnapshot refreshed = SecondhandFeeSnapshot.of(reprised.tenantId(), reprised.orderId(),
                    fees, now, previousSnapshot.errandPricingRevision(), previousSnapshot.paymentRoute());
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
            case PAYMENT_TIMEOUT -> order.paymentRequired() && order.orderState().awaitingPayment()
                    && (task.deadline() == null
                    ? timeouts.paymentExpired(order.createdAt(), time)
                    : !time.now().isBefore(task.deadline()))
                    ? Optional.of(closeTimeout(order, system, traceId)) : Optional.empty();
            case FREE_GIFT_CLAIM_TIMEOUT -> order.freeGift() && order.orderState().awaitingPayment()
                    && order.giftClaimDeadlineAt() != null
                    && (task.deadline() == null
                    ? !time.now().isBefore(order.giftClaimDeadlineAt())
                    : task.deadline().equals(order.giftClaimDeadlineAt())
                            && !time.now().isBefore(order.giftClaimDeadlineAt()))
                    ? Optional.of(closeTimeout(order, system, traceId)) : Optional.empty();
            case SHIPMENT_OVERDUE -> order.orderState() == TradeOrderState.PAID
                    // 与人工取消同源（2026-11-14 取货线口径）：骑手已取货的单不得走超时取消/全额退款，
                    // 否则货在骑手手上、买家既拿退款又收货，运费这趟成本甩给平台。命中则干净跳过
                    // （与人工通道的 TRADE_ALREADY_SHIPPED 同一判据），交给跑腿结案或仲裁处置。
                    && !goodsHandedOverToRider(order)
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
                    // 与人工审批同源（2026-11-14 取货线口径）：骑手已取货后人工同意退款会撞
                    // TRADE_ALREADY_SHIPPED，超时自动通过不得绕过同一道闸——否则买家在取货前
                    // 申请的全额退款（含运费）会在取货后被系统自动放行，绕过 refundCeiling 保护。
                    && !goodsHandedOverToRider(order)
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

    private java.time.Duration giftClaimWindow(long tenantId) {
        return tradeNodeSettings(tenantId).giftClaimWindow();
    }

    private com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings tradeNodeSettings(long tenantId) {
        SecondhandTradeNodeSettingsService service = this.nodeSettings;
        return service == null
                ? com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings.DEFAULTS
                : service.settings(tenantId);
    }

    // ------------------------------------------------------------------ 私有辅助

    /** 放款结果：推进后的订单与投递结果，供超时任务与 HTTP 适配器分别使用。 */
    record Release(SecondhandOrder order, SettlementSubmission submission) {
    }

    /**
     * 按给定货款价重算费用快照。下单与降价共用同一口径（费率政策 + 买家会员身份）——
     * 降价只允许发生在付款前，此时还没有资金按旧快照流出，必须同事务把快照刷新到新价，
     * 否则后续放款按旧价比例切款，卖家少收、平台多截留。
     */
    private SecondhandFeeBreakdown calculateFees(Money price, long tenantId, PublicId buyerId, Instant now) {
        return checkoutPricing(price, tenantId, buyerId, now, Money.ZERO_CNY, null, checkoutSettings(tenantId)).fees();
    }

    private record CheckoutPricing(SecondhandFeeBreakdown fees, SecondhandChannelFeeEstimate channelFeeEstimate,
            long feePolicyVersion, String campaignKey, long subsidySettingsRevision,
            com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign campaign,
            Money subsidyDiscount) {
    }

    private Optional<SecondhandGlobalSettingRepository.Saved> checkoutSettings(long tenantId) {
        return secondhandSettings == null ? Optional.empty() : secondhandSettings.find(tenantId);
    }

    private SecondhandOffer exclusiveForCheckout(SecondhandListing listing, PublicId buyerId,
            SecondhandOffer selected, int quantity, Instant now) {
        if (offers == null) return null;
        var active = offers.activeExclusive(listing.tenantId(), listing.listingId(), now).orElse(null);
        if (selected != null && selected.exclusiveReservation()) {
            Invariant.check(active != null && active.id().equals(selected.id()) && active.buyerId().equals(buyerId),
                    ErrorCode.CONFLICT, "独占购买窗口已释放，请刷新后重试");
            Invariant.check(quantity == 1, ErrorCode.VALIDATION_FAILED, "独占议价仅适用于一件商品");
            return active;
        }
        if (active != null) {
            Invariant.check(reservations.availableStock(listing.listingId(), listing.tenantId()) > quantity,
                    ErrorCode.CONFLICT, "最后一件商品正在议价保留中，请稍后再试");
        }
        return null;
    }

    private CheckoutPricing checkoutPricing(Money price, long tenantId, PublicId buyerId, Instant now,
                                            Money errandFee, SecondhandPaymentRoute route,
                                            Optional<SecondhandGlobalSettingRepository.Saved> saved) {
        if (feeSnapshots == null) {
            Invariant.check(route == null, ErrorCode.CAPABILITY_NOT_CONFIGURED, "订单费用快照未装配");
            return new CheckoutPricing(new SecondhandFeeBreakdown(price, Money.ZERO_CNY, Money.ZERO_CNY,
                    price, price, Money.ZERO_CNY).withErrandFee(errandFee), null, 0,
                    null, 0, null, Money.ZERO_CNY);
        }
        var settings = saved.map(SecondhandGlobalSettingRepository.Saved::settings)
                .orElseGet(SecondhandGlobalSettings::defaults);
        boolean member = memberships.findActive(tenantId, buyerId, now).isPresent();
        var fees = SecondhandFeeCalculator.calculate(price, member, settings.feePolicy()).withErrandFee(errandFee);
        var estimate = route == null || saved.isEmpty() ? null : settings.feePolicy().channelFeeRules().stream()
                .filter(rule -> rule.enabled() && rule.channel().equals(route.channel()))
                .findFirst()
                .map(rule -> SecondhandChannelFeeEstimate.calculate(saved.orElseThrow().version(), rule, fees))
                .orElse(null);
        return new CheckoutPricing(fees, estimate, saved.map(SecondhandGlobalSettingRepository.Saved::version)
                .orElse(0L), null, 0, null, Money.ZERO_CNY);
    }

    private CheckoutPricing withCampaignSubsidy(CheckoutPricing pricing, SecondhandListing listing,
            long tenantId, PublicId buyerId, Instant at,
            Optional<SecondhandGlobalSettingRepository.Saved> saved, boolean forShare) {
        if (saved.isEmpty()) return pricing;
        var campaign = saved.orElseThrow().settings().campaignSchedule().activeAt(at).stream()
                .filter(row -> row.subsidy().enabled())
                .filter(row -> row.acceptsCampus(listing.campusId()))
                .filter(row -> row.acceptsKind(pricing.fees().itemAmount().isZero()))
                .filter(row -> row.listingIds().contains(listing.listingId())
                        || listing.category() != null && row.categoryCodes().contains(listing.category()))
                .sorted(java.util.Comparator
                        .comparing((com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign row) ->
                                !row.listingIds().contains(listing.listingId()))
                        .thenComparing(com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign::key))
                .filter(row -> row.campusId() == null || campaignCampuses != null
                        && campaignCampuses.isEnabled(tenantId, row.campusId(), forShare))
                .findFirst().orElse(null);
        if (campaign == null) return pricing;

        SecondhandCampaignSubsidyService service = requireCampaignSubsidies();
        long revision = saved.orElseThrow().version();
        var budget = service.quoteBudget(tenantId, campaign.key(), buyerId);
        Money discount = com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyQuote.calculate(
                campaign.subsidy(), pricing.fees().itemAmount(), pricing.fees().sellerNet(), budget);
        if (discount.isZero()) return pricing;
        return new CheckoutPricing(pricing.fees().withSubsidyDiscount(discount),
                pricing.channelFeeEstimate(), pricing.feePolicyVersion(), campaign.key(), revision, campaign,
                discount);
    }

    private SecondhandCampaignSubsidyService requireCampaignSubsidies() {
        SecondhandCampaignSubsidyService service = campaignSubsidies;
        if (service == null) throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("专题补贴服务尚未装配");
        return service;
    }

    private void freezeFees(long tenantId, PublicId orderId, SecondhandFeeBreakdown fees, Instant now,
            Integer errandPricingRevision, SecondhandPaymentRoute paymentRoute,
            SecondhandChannelFeeEstimate channelFeeEstimate, String subsidyCampaignKey,
            long subsidySettingsRevision) {
        if (feeSnapshots == null) {
            return;
        }
        boolean inserted = feeSnapshots.insert(SecondhandFeeSnapshot.of(tenantId, orderId, fees, now,
                errandPricingRevision, paymentRoute, channelFeeEstimate, subsidyCampaignKey,
                subsidySettingsRevision));
        if (!inserted) {
            SecondhandFeeSnapshot existing = feeSnapshots.find(tenantId, orderId)
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("费用快照写入冲突但读取不到既有行: " + orderId));
            Invariant.check(existing.buyerTotal().equals(fees.buyerTotal())
                    && existing.sellerNet().equals(fees.sellerNet())
                    && existing.subsidyDiscount().equals(fees.subsidyDiscount())
                    && Objects.equals(existing.subsidyCampaignKey(), subsidyCampaignKey)
                    && existing.subsidySettingsRevision() == subsidySettingsRevision
                    && Objects.equals(existing.paymentRoute(), paymentRoute)
                    && Objects.equals(existing.channelFeeEstimate(), channelFeeEstimate), ErrorCode.CONFLICT,
                    "费用快照与既有记录不一致: " + orderId);
        }
    }

    // ------------------------------------------------------------------ 商品状态被动迁移
    //
    // 商品 state 是展示口径（ON_SALE/LOCKED/SOLD），订单状态机是权威事实。这些迁移在订单事务内
    // 同提交，CAS 失败（并发被卖家下架/另一单抢先）不抛错：订单已经成立/完成，商品展示态的一次
    // 并发漂移不应让资金状态机回滚。幂等——目标态已是终态或非期望态时直接跳过。

    /** 最后一件库存预占成功：ON_SALE → LOCKED，等待成交或库存归还。 */
    private void lockListingOnReservation(SecondhandOrder order) {
        if (listings == null || reservations.availableStock(order.listingId(), order.tenantId()) > 0) {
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
        SecondhandFeeSnapshot snapshot = frozenSubsidy(order);
        if (snapshot != null && order.paymentState() != PaymentState.PAID
                && order.paymentState() != PaymentState.REFUND_REQUESTED) {
            var subsidyReservation = requireCampaignSubsidies().reservationForOrder(order.tenantId(), order.orderId());
            if (subsidyReservation.state() == ReservationState.RESERVED) {
                campaignSubsidies.release(order.tenantId(), subsidyReservation.id(),
                        "secondhand.subsidy.release:" + reason + ":" + order.orderId().value());
            }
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
            if (reservations.availableStock(order.listingId(), order.tenantId()) <= 0) return;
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
            if (reservations.availableStock(order.listingId(), order.tenantId()) > 0
                    || reservations.activeReservations(order.listingId(), order.tenantId()) > 0) return;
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
        return onSecondhandCompleted(received);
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

    /** Serialize new disputes on terminal orders with listing expiry and offline sale. */
    void lockListingForHistoricalArbitration(SecondhandOrder order) {
        if (listings != null) {
            // Keep existing order remedies available after the listing is hidden or deleted.
            listings.findByIdInTenantForUpdate(order.listingId(), order.tenantId());
        }
    }

    void requirePaymentAmountMatchesSnapshot(SecondhandOrder order) {
        if (!order.paymentRequired()) {
            return;
        }
        Invariant.check(feeSnapshots != null, ErrorCode.CAPABILITY_NOT_CONFIGURED,
                "二手费用快照仓储未装配，不能创建支付单");
        SecondhandFeeSnapshot snapshot = feeSnapshots.find(order.tenantId(), order.orderId())
                .orElseThrow(() -> ErrorCode.CONFLICT.of("订单缺少费用快照，不能创建支付单: " + order.orderId()));
        Invariant.check(order.price().equals(snapshot.buyerTotal()), ErrorCode.CONFLICT,
                "订单应付与费用快照不一致，不能创建支付单: " + order.orderId());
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

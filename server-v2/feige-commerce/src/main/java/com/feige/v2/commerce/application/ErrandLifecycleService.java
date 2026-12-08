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
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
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
 * 跑腿应用服务「lifecycle」簇（R-14 拆分，行为不变）。
 * <p>非 Spring Bean：由 {@link ErrandApplicationService} 构造器内部装配；
 * 事务/幂等/状态机/事件/异常码与拆分前逐字一致，公开方法由门面同名委托。
 */
final class ErrandLifecycleService extends ErrandServiceSupport {

    private final ErrandApplicationService owner;

    ErrandLifecycleService(ErrandApplicationService owner) {
        super(owner);
        this.owner = owner;
    }


    public ErrandOrder placeOrder(PlaceErrandOrder command, ActiveTenant actor, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        try {
            var previous = completedPlacement(command.request(), actor, idempotencyKey);
            if (previous.isPresent()) return previous.get();
            owner.assertPublishAllowed(command, actor);
            // 所有跑腿费先守正数与平台绝对上限。来源单的费用稍后必须匹配服务端的
            // 合票快照或卖家重量档价；它不属于普通跑腿悬赏区间。
            Invariant.check(command.fee() != null && command.fee().isPositive(), ErrorCode.VALIDATION_FAILED,
                    "跑腿费必须为正");
            Invariant.check(command.fee().minor() <= MAX_FEE_MINOR, ErrorCode.VALIDATION_FAILED,
                    "跑腿费超过平台绝对上限 ¥" + MAX_FEE_MINOR / 100);
            boolean hasSecondhandSource = command.sourceKind() != null || command.sourceOrderId() != null;
            if (!hasSecondhandSource) {
                // 普通悬赏优先使用本校发布区间；旧命令缺省时仍退回平台迁移值。
                long minFeeMinor = command.minFeeMinor() != null ? command.minFeeMinor() : MIN_FEE_MINOR;
                long configuredMaxFeeMinor = command.maxFeeMinor() != null
                        ? command.maxFeeMinor() : MAX_FEE_MINOR;
                long maxFeeMinor = Math.min(configuredMaxFeeMinor, MAX_FEE_MINOR);
                Invariant.check(command.fee().minor() >= minFeeMinor, ErrorCode.VALIDATION_FAILED,
                        "跑腿费低于起送价 ¥" + minFeeMinor / 100);
                Invariant.check(command.fee().minor() <= maxFeeMinor, ErrorCode.VALIDATION_FAILED,
                        "跑腿费超过上限 ¥" + maxFeeMinor / 100);
            }
            // 价值声明校级上限（V147）：控制器按本校发布配置携带；null = 旧命令形态，只受平台上限约束；
            // 0 = 本校不收价值声明。
            Long itemValueCeiling = command.itemValueCeilingMinor();
            if (itemValueCeiling != null && command.itemValueMinor() != null
                    && command.itemValueMinor() > itemValueCeiling) {
                throw ErrorCode.VALIDATION_FAILED.of(itemValueCeiling == 0 ? "本校未开放物品价值声明"
                        : "价值声明超过本校上限 ¥" + itemValueCeiling / 100 + "（贵重物品请勿委托配送）");
            }

            // 来源事实在进事务前解析：只读来源单，不进工作单元（失败时不会留下半张单）。
            // V171：解析结果同时带上"这笔运费是否已随商品款收进担保户"，下单落库时一次登记到位。
            SourceResolution resolution = resolveSource(command, actor);
            ErrandOrder.ErrandSource source = resolution.source();
            ErrandOrder result = unitOfWork.inTransaction(() -> placeOrderInTx(command, actor, idempotencyKey,
                    resolution));
            owner.metrics.errandOrderCreate("success");
            // 来源渗透率的分子与分母都在这一条上：成功发单才计数，NONE 也要发，
            // 否则只能看到"二手来源叫了多少单"，看不到"占全部单的多少"。
            owner.metrics.errandSourceOrder(source == null ? "NONE" : source.kind());
            return result;
        } catch (RuntimeException ex) {
            owner.metrics.errandOrderCreate("failure");
            throw ex;
        }
    }


    /**
     * 来源事实解析（V154）：客户端只声明「类型 + 来源单号」，对手方与服务端事实全部由这里读出来。
     *
     * <p>不让客户端传对手方是刻意的：接单拦截依赖它，客户端可伪造的值等于没有拦截。
     * 归属与状态也在这里判——不是"发布人自己在表单里说了算"，而是来源单的真实买卖双方。
     */
    private SourceResolution resolveSource(PlaceErrandOrder command, ActiveTenant actor) {
        if (command.sourceKind() == null && command.sourceOrderId() == null) {
            return SourceResolution.none();
        }
        Invariant.check(command.sourceKind() != null && command.sourceOrderId() != null,
                ErrorCode.VALIDATION_FAILED, "来源类型与来源单号必须同时提供");
        Invariant.check(ErrandOrder.ErrandSource.SECONDHAND_ORDER.equals(command.sourceKind()),
                ErrorCode.VALIDATION_FAILED, "当前只支持「二手订单配送」来源");
        SecondhandOrder trade = secondhandOrders.findByIdInTenant(command.sourceOrderId(), command.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("来源二手订单不存在"));
        // 只认"已付款待发货"：未付款交易未成立，叫跑腿没有任何可配送的标的；已发货/已完结
        // 说明交付已经发生，再叫一次就是把同一件商品搬第二遍。
        Invariant.check(trade.orderState() == TradeOrderState.PAID, ErrorCode.VALIDATION_FAILED,
                "只有「已付款待发货」的二手订单可以叫跑腿配送");
        boolean buyer = actor.actorId().equals(trade.buyerId());
        boolean seller = actor.actorId().equals(trade.sellerId());
        Invariant.check(buyer || seller, ErrorCode.ACCESS_DENIED, "只有该笔二手交易的买卖双方可以发起配送跑腿");
        // V164：不再有"买家入口开不开 / 自付封顶多少"这两道开关——谁付在发布商品时按商品选定，
        // 金额由后台重量档位价目表统一取价，买家侧没有独立入口也没有自付上限这一说。
        SourceCoverage coverage = coverageOf(command, trade);
        ErrandOrder.ErrandSource source = new ErrandOrder.ErrandSource(
                ErrandOrder.ErrandSource.SECONDHAND_ORDER, trade.orderId(),
                buyer ? trade.sellerId() : trade.buyerId(), coverage.pricingRevision());
        return SourceResolution.of(source, coverage);
    }

    /**
     * 合票代收判定（V171）：来源单冻结的跑腿费 &gt; 0 且钱确实已经收进担保持有时，本单不再自己收款。
     *
     * <p>三条口径：
     * <ul>
     *   <li>冻结运费为 0（卖家包邮/本不该有运费）→ 不代收，本单照旧独立收款；</li>
     *   <li>本次呼叫的金额与冻结金额不一致 → <b>拒绝</b>（409 同族）：冻结的那张票才是实收事实，
     *       拿错价位的呼叫不能让跑腿单替它背；</li>
     *   <li>来源单还没收到钱 → 拒绝（钱不在担保户，"已收妥"就是假的）。</li>
     * </ul>
     */
    private SourceCoverage coverageOf(PlaceErrandOrder command, SecondhandOrder trade) {
        if (owner.secondhandFeeSnapshots == null) {
            return SourceCoverage.none();
        }
        java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot> snapshot =
                owner.secondhandFeeSnapshots.find(trade.tenantId(), trade.orderId());
        Money errandFee = snapshot.map(com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot::errandFee)
                .orElse(Money.ZERO_CNY);
        if (!errandFee.isPositive()) {
            // 买家承担且没运费 → 没人收过钱。若卖家选了「包邮（我承担）」，这一趟由平台垫付、
            // 结算时从卖家净额扣；取价只认"承担方 + 商品重量 + 后台档位"，算不出价就不垫。
            if (owner.sellerAdvancePolicy == null) {
                return SourceCoverage.none();
            }
            java.util.Optional<SecondhandErrandPricingService.PricedFee> advance =
                    owner.sellerAdvancePolicy.advancePriceFor(trade.tenantId(), trade);
            if (advance.isEmpty()) {
                return SourceCoverage.none();
            }
            Money advanceFee = advance.get().fee();
            Invariant.check(trade.paymentState().capturesFunds(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "来源二手订单还没收到商品款，不能先垫运费");
            Invariant.check(advanceFee.equals(command.fee()),
                    com.feige.v2.kernel.error.ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                    "本趟「" + command.fee() + "」与后台档位价「" + advanceFee
                            + "」不一致：包邮的运费按后台计费规则取价，请刷新后按档位价重新呼叫");
            return new SourceCoverage(false, true, advanceFee, null, null, advance.get().revision());
        }
        Invariant.check(trade.paymentState().capturesFunds(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "来源二手订单还没收到商品款与运费，不能按「运费已收」发单");
        Invariant.check(errandFee.equals(command.fee()),
                com.feige.v2.kernel.error.ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "本次呼叫的跑腿费 " + command.fee() + " 与这笔订单冻结的运费 " + errandFee
                        + " 不一致：运费是可查的实收事实，请刷新后按冻结金额重新呼叫");
        return new SourceCoverage(true, false, errandFee, trade.payerAccountId(), trade.holdingAccountId(),
                snapshot.map(com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot::errandPricingRevision)
                        .orElse(null));
    }

    /** 一次下单解析出来的两件事：来源事实（谁的单）+ 这笔运费归谁收。 */
    private record SourceResolution(ErrandOrder.ErrandSource source, SourceCoverage coverage) {

        static SourceResolution none() {
            return new SourceResolution(null, SourceCoverage.none());
        }

        static SourceResolution of(ErrandOrder.ErrandSource source, SourceCoverage coverage) {
            return new SourceResolution(source, coverage);
        }
    }

    /**
     * 这笔运费归谁收：{@code covered} = 已随商品款代收（钱在担保户）；{@code advance} = 平台垫付、卖家结算扣回。
     * 两者互斥且都可为假（= 本单自己收款）。
     */
    private record SourceCoverage(boolean covered, boolean advance, Money fee,
                                  com.feige.v2.kernel.id.PublicId payerAccountId,
                                  com.feige.v2.kernel.id.PublicId holdingAccountId,
                                  Integer pricingRevision) {

        static SourceCoverage none() {
            return new SourceCoverage(false, false, Money.ZERO_CNY, null, null, null);
        }
    }

    /** 下单整链（幂等占有 + 订单 + 两次 CAS + 审计）一个工作单元。 */
    Optional<ErrandOrder> completedPlacement(ErrandApplicationService.PlacementRequest request,
            ActiveTenant actor, IdempotencyKey key) {
        actor.requireSameTenant(request.tenantId());
        return idempotency.lookup(key.scopedTo(actor.actorId(), ACTION_PLACE)).map(claim -> {
            Invariant.check(actor.actorId().equals(claim.actorId()) && actor.tenantId() == claim.tenantId()
                    && ACTION_PLACE.equals(claim.action()), ErrorCode.IDEMPOTENT_KEY_REUSED, "Placement key mismatch");
            Invariant.check(claim.completed(), ErrorCode.CONFLICT, "Placement is in progress");
            Invariant.check(claim.requestFingerprint() != null, ErrorCode.IDEMPOTENT_KEY_REUSED,
                    "Original request fingerprint unavailable");
            RequestFingerprint.requireSame(claim, request.fingerprint());
            ErrandOrder order = load(actor.tenantId(), claim.resultId());
            Invariant.check(order.publisherId().equals(actor.actorId()), ErrorCode.RESOURCE_NOT_FOUND, "Order not found");
            return order;
        });
    }

    private ErrandOrder placeOrderInTx(PlaceErrandOrder command, ActiveTenant actor,
                                       IdempotencyKey idempotencyKey, SourceResolution resolution) {
        SourceResolution currentResolution = resolution;
        if (resolution.source() != null) {
            // Serialize dependent placement with a source full-refund receipt. The request was
            // initially validated before the transaction; re-read all source facts only after
            // acquiring the source row lock so a refund committed while we were waiting cannot
            // leave an errand behind an already-invalidated trade order.
            SecondhandOrder lockedTrade = secondhandOrders.findByIdInTenantForUpdate(
                    resolution.source().sourceOrderId(), command.tenantId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("来源二手订单不存在"));
            Invariant.check(lockedTrade.orderState() == TradeOrderState.PAID, ErrorCode.VALIDATION_FAILED,
                    "只有「已付款待发货」的二手订单可以叫跑腿配送");
            boolean buyer = actor.actorId().equals(lockedTrade.buyerId());
            boolean seller = actor.actorId().equals(lockedTrade.sellerId());
            Invariant.check(buyer || seller, ErrorCode.ACCESS_DENIED,
                    "只有该笔二手交易的买卖双方可以发起配送跑腿");
            SourceCoverage coverage = coverageOf(command, lockedTrade);
            ErrandOrder.ErrandSource lockedSource = new ErrandOrder.ErrandSource(
                    ErrandOrder.ErrandSource.SECONDHAND_ORDER, lockedTrade.orderId(),
                    buyer ? lockedTrade.sellerId() : lockedTrade.buyerId(), coverage.pricingRevision());
            currentResolution = SourceResolution.of(lockedSource, coverage);
        }
        ErrandOrder.ErrandSource source = currentResolution.source();
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PLACE);
        var previous = completedPlacement(command.request(), actor, idempotencyKey);
        if (previous.isPresent()) return previous.get();
        String fingerprint = command.request().fingerprint();
        Instant now = time.now();
        // 同一来源只允许一张在途单；仅取货前取消可替换同项未履约配送，历史取货事实不因终止而释放。
        if (source != null) {
            java.util.Optional<ErrandOrder> active =
                    orders.findActiveBySource(command.tenantId(), source.kind(), source.sourceOrderId());
            if (active.isPresent()) {
                // 计数在抛错之前：被拦下的这一次请求是事实（拦截发生了），它随事务回滚消失才是错的。
                owner.metrics.errandSourceDuplicateBlocked();
                // 文案带上"是哪一张、卡在哪一步"：只回一句"你已经有单了"，用户下一步该做什么全靠猜，
                // 客服也只能再查一遍——这正是这条去重读数持续非零的成因。
                ErrandOrder blocker = active.get();
                throw ErrorCode.CONFLICT.of(String.format(
                        "该二手订单已有进行中的跑腿单（单号 %s，当前状态 %s），仅取货前取消且资金处置完成后可替换配送",
                        blocker.orderNo(), blocker.orderState().name()));
            }
            orders.findPickedUpBySource(command.tenantId(), source.kind(), source.sourceOrderId())
                    .ifPresent(blocker -> {
                        owner.metrics.errandSourceDuplicateBlocked();
                        throw ErrorCode.CONFLICT.of("该二手订单已有取货或完成的配送事实（单号 "
                                + blocker.orderNo() + "），不支持再次发起配送，请联系校方核实物品去向");
                    });
            orders.findUnresolvedRefundBySource(command.tenantId(), source.kind(), source.sourceOrderId())
                    .ifPresent(blocker -> {
                        owner.metrics.errandSourceDuplicateBlocked();
                        throw ErrorCode.CONFLICT.of("该二手订单的历史跑腿退款尚未完成（单号 "
                                + blocker.orderNo() + "），请等待退款到账后再替换配送");
                    });
        }
        PublicId orderId = identifiers.nextPublicId();
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                        command.tenantId(), ACTION_PLACE, orderId, now, null, fingerprint)),
                ErrorCode.CONFLICT, "下单请求正在处理中，请以同一幂等键重试");

        ErrandOrder created = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, command.tenantId(),
                identifiers.nextOrderNo(command.tenantId(), OrderNumberGenerator.Channel.ERRAND, now),
                actor.actorId(), command.campusId(), command.requiredRiderTier(), command.distanceMeters(),
                command.serviceWindowStart(), command.serviceWindowEnd(), command.pickUpPoint(),
                command.deliverToPoint(), command.itemType(), command.itemDescription(), command.itemValueMinor(),
                command.fee(), command.fulfillmentPolicy(), now, source));
        if (currentResolution.coverage().covered()) {
            // V171：钱已经在担保户里（随商品款一起收的），落库前就把"已收妥"登记到本单，
            // 骑手才有可能看到并抢这一单。审计单独一条，不与渠道支付的 errand.payment-consumed 混算。
            Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                    "合票代收：跑腿费随商品款一并收取",
                    // 审批引用用来源单 ID：这条迁移不是人工批的，但"凭哪张票收的钱"必须可追。
                    "COVERED-BY-SOURCE:" + resolution.source().sourceOrderId().value(), now);
            created = created.collectWithSource(currentResolution.coverage().fee(),
                    currentResolution.coverage().payerAccountId(),
                    currentResolution.coverage().holdingAccountId(), system, created.orderState(), created.version());
            audit.record(StateMove.of(ACTION_COVERED_PAYMENT, created, created, system, command.traceId()));
        } else if (currentResolution.coverage().advance()) {
            // V172：卖家包邮，平台先垫给骑手；二手结算时从卖家净额扣回。payer/holding 刻意留空——
            // 这里没有任何一笔真实收款，写上去就是伪造资金事实。
            Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                    "卖家包邮：跑腿费由平台垫付，结算从卖家净额扣回",
                    "ADVANCED-BY-PLATFORM:" + resolution.source().sourceOrderId().value(), now);
            created = created.advanceForSeller(currentResolution.coverage().fee(), system,
                    created.orderState(), created.version());
            audit.record(StateMove.of(ACTION_ADVANCED_PAYMENT, created, created, system, command.traceId()));
        }
        Supervision publisher = Supervision.byParty(actor.actorId(), actor.role(), "用户下单跑腿", now);
        if (!orders.insert(created)) {
            ErrandOrder concurrent = load(command.tenantId(), orderId);
            idempotency.complete(scopedKey, concurrent.orderId(), time.now());
            return concurrent;
        }
        audit.record(StateMove.of(ACTION_PLACE, created, created, publisher, command.traceId()));
        idempotency.complete(scopedKey, created.orderId(), time.now());
        return created;
    }


    public ErrandOrder consumePaymentSucceeded(PaymentSucceededNotice notice) {
        Objects.requireNonNull(notice, "notice");
        Invariant.requireText(notice.messageId(), ErrorCode.VALIDATION_FAILED, "支付事件缺少 messageId");
        ErrandOrder order = load(notice.tenantId(), notice.orderId());
        if (order.paymentState().capturesFunds() || order.terminal()) {
            // 终态订单收到迟到支付：钱已被渠道侧 capture 进担保户，但订单不会（也不该）复活。
            // 不落事实就等于让这笔钱在对账里凭空消失；镜像二手 recordOrphanedPayment，
            // 先留一条可查询的孤儿审计，人工/补偿任务据此退款。
            return unitOfWork.inTransaction(() -> recordOrphanedPayment(notice, order));
        }
        return unitOfWork.inTransaction(() -> consumePaymentSucceededInTx(notice));
    }


    /** 终态订单的迟到支付：幂等留痕，不推进订单状态。 */
    private ErrandOrder recordOrphanedPayment(PaymentSucceededNotice notice, ErrandOrder order) {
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
        Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                "payment.succeeded-orphan:" + notice.messageId(), notice.messageId(), time.now());
        audit.record(StateMove.of(ACTION_PAYMENT_ORPHAN, order, order, system, notice.traceId()));
        idempotency.complete(scopedKey, order.orderId(), time.now());
        return order;
    }

    /** 支付事件消费整链一个工作单元。 */
    private ErrandOrder consumePaymentSucceededInTx(PaymentSucceededNotice notice) {
        ErrandOrder order = load(notice.tenantId(), notice.orderId());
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
        ErrandOrder paid = order.confirmPayment(new ErrandOrder.PaymentConfirmation(facts.paymentId(),
                facts.paidAmount(), facts.payerAccountId(), facts.holdingAccountId(), facts.succeededAt()),
                channel, order.orderState(), order.version());
        commit(order, paid, ACTION_PAYMENT, channel, notice.traceId());
        idempotency.complete(scopedKey, paid.orderId(), time.now());
        notifyBroadcast(paid, "errand.order.paid");
        return paid;
    }


    // ------------------------------------------------------------------ 骑手履约

    /** 骑手抢单：资质复核 + 定位同意/首点门槛 + 条件更新，只有一名骑手能成功。 */
    public ErrandOrder accept(AcceptErrand command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> acceptInTx(command, actor));
    }


    /** 接单整链（资质复核 + 同意落库 + 条件更新 + 审计 + 事件 + 通知）一个工作单元。 */
    private ErrandOrder acceptInTx(AcceptErrand command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        // P2-37：按骑手串行。先锁该骑手的档案行（事务的第一条语句——InnoDB 的读视图在第一条
        // 【非锁定读】时才建立，先取锁保证其后的普通读看到竞争者已提交的接单事实）。
        // 不这样做时：同一骑手对两张不同订单并发接单会双双读到同一旧计数、双双通过配额判定、
        // 双双 CAS 成功（两笔落在不同订单行，谁都不冲突），"每日 N 单"的硬上限被整段绕过。
        riderEligibility.lockForAccept(actor.actorId());
        ErrandOrder order = load(command.tenantId(), command.orderId());
        if (order.riderId() != null) {
            throw ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已有骑手接单: " + order.orderId());
        }
        Instant now = time.now();
        // 校园服务区域闸（6.1）：接单时刻必须落在订单校园的任一开放时段内。
        // 未注入闸 = 不限制（测试台向后兼容）；注入后未配置区域的校园同样放行（向后兼容口径）。
        ErrandCampusZoneService zoneGate = owner.campusZones;
        if (zoneGate != null) {
            zoneGate.assertServiceableAt(order.tenantId(), order.campusId(), now);
        }
        Invariant.check(!order.serviceWindowEnd().isBefore(now), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "服务时段已结束（截止 " + order.serviceWindowEnd() + "，当前 " + now + "），不能再接单");
        // 当日接单量必须在本事务内、且在上述行锁之后统计：这是配额判定唯一的输入来源（P2-37）。
        RiderServiceDay day = RiderServiceDay.containing(now);
        int acceptedToday = orders.countAcceptedBetween(actor.tenantId(), actor.actorId(), day.from(), day.to());
        RiderEligibility eligibility = riderEligibility.evaluate(new RiderEligibilityPort.Request(
                actor.actorId(), order.orderId(), order.campusId(), order.tenantId(), order.requiredRiderTier(),
                order.distanceMeters(), order.serviceWindowStart(), order.serviceWindowEnd(), now,
                acceptedToday));
        // 接单时刻必须在资质凭证评估之后取证：凭证窗断言 paidAt ≤ evaluatedAt ≤ at——
        // 若先取 now 再评估，evaluatedAt 必然晚于 at，真实时钟下接单 100% 被拒（VC-157 实证）。
        Instant at = time.now();
        Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手接单", at);
        // 来源对手方拦截的观测面（V155）：这里只是**预判打点**，判定与抛错仍由领域不变量
        // （ErrandOrder#accept 的 source.counterpartyId 检查）负责——它才是唯一闸。
        // 两处条件若某天漂移，最坏结果是少记一次读数，不会放过一次非法接单。
        if (order.source() != null && actor.actorId().equals(order.source().counterpartyId())) {
            owner.metrics.errandSourceCounterpartyRejected();
        }
        ErrandOrder accepted = order.accept(new ErrandOrder.RiderAcceptance(actor.actorId(), at), eligibility,
                command.locationConsent(), rider, order.orderState(), order.version());
        if (!orders.compareAndSet(accepted, ErrandOrderState.PAID, order.version())) {
            // CAS 失败：重新读取，若已被他人抢走就给出准确语义，否则按并发冲突让调用方重试。
            ErrandOrder current = load(order.tenantId(), order.orderId());
            if (current.riderId() != null) {
                throw ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已被其他骑手抢先接单");
            }
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("接单条件更新失败，请重试: " + current.orderState()
                    + "/v" + current.version());
        }
        // 定位同意 + 首点在同一事务落轨迹表——必须在 CAS 胜出之后：
        // 轨迹行 PK 是 order_id，先落库会让落败骑手的同意占住它，胜出骑手的同意反而被
        // "已存在"短路跳过，接单门槛的事实就记错了人。
        locationService.persistConsent(order.tenantId(), order.orderId(), actor.actorId(),
                command.locationConsent());
        audit.record(StateMove.of(ACTION_ACCEPT, order, accepted, rider, command.traceId()));
        publish(EventKind.ERRAND_ACCEPTED, accepted, command.traceId(),
                new AcceptedPayload(accepted.orderId(), accepted.riderId(), accepted.publisherId(),
                        accepted.tenantId()));
        // NT-03 单事件单出口：accepted 通知由 errand.accepted 事件扇出（TradeOrderNotificationHandler）
        // 唯一承担，这里不再直写 notification 行——直写与扇出的 dedupe 基准不同，
        // 发布者会在收件箱看到同事件两行。
        return accepted;
    }


    /**
     * 骑手放弃接单（P2-31）：订单退回接单广场，发布者不必重新下单与付款。
     *
     * <p>修的是"接错单没有出口"：此前 {@code ACCEPTED} 对骑手是单向的——不能取消、不能自查违约，
     * 订单被冻结在 {@code ACCEPTED}、骑手当日配额被永久吃掉，而四类超时谓词都不覆盖这个态。
     *
     * <p>本方法只做三件事，且都在同一个事务里：改写订单（退回 {@code PAID}、清 {@code rider_id}）、
     * 作废本单定位事实、留审计与告知。**不碰资金**——钱仍在担保户，发布者没被退款，订单继续有效，
     * 这正是"放回池子"与"取消+退款"的区别；要退款得走管理员的取消/违约回退通道。
     */
    public ErrandOrder releaseByRider(ReleaseErrand command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            String reason = command.reason() == null || command.reason().isBlank()
                    ? "骑手放弃接单" : "骑手放弃接单：" + command.reason().trim();
            Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), reason, time.now());
            ErrandOrder released = order.releaseByRider(rider, order.orderState(), order.version());
            commit(order, released, ACTION_RELEASED, rider, command.traceId());
            // 定位事实随放弃一起作废（删行，不是擦坐标）：persistConsent 以"这一单已有轨迹行"
            // 判定同意已登记，留着行会让下一位骑手的同意与首点被整段跳过，轨迹的 rider_id
            // 会继续挂在已经离开的骑手名下。
            locationService.discardForReleasedOrder(order.tenantId(), order.orderId());
            notify(released.publisherId(), released, "errand.order.released");
            return released;
        });
    }


    public ErrandOrder markPickedUp(RecordPickup command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            Invariant.check(evidenceService.evaluate(command.tenantId(), command.orderId(),
                    ErrandEvidenceStage.PICKUP).transitionMayContinue(), ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED,
                    "取货证据未满足订单快照策略，不能推进");
            Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手取货", time.now());
            ErrandOrder pickedUp = order.markPickedUp(new ErrandOrder.DeliveryProof(command.evidenceReference(),
                    command.note(), time.now()), rider, order.orderState(), order.version());
            commit(order, pickedUp, ACTION_PICKED_UP, rider, command.traceId());
            notify(order.publisherId(), pickedUp, "errand.order.picked-up");
            return pickedUp;
        });
    }


    public ErrandOrder markDelivered(RecordDelivery command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            var evaluation = evidenceService.evaluate(command.tenantId(), command.orderId(),
                    ErrandEvidenceStage.DELIVERY);
            Invariant.check(evaluation.transitionMayContinue(), ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED,
                    "送达证据未满足订单快照策略（缺失 " + evaluation.missingCount() + " 张），不能送达");
            Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手送达", time.now());
            ErrandOrder delivered = order.markDelivered(new ErrandOrder.DeliveryProof(command.evidenceReference(),
                    command.note(), time.now()), rider, order.orderState(), order.version());
            commit(order, delivered, ACTION_DELIVERED, rider, command.traceId());
            // 送达即生成收货码（同事务）；实时定位采集停止（保留末点）；通知双方
            receiptCodes.generateFor(delivered);
            locationService.stopTracking(delivered.tenantId(), delivered.orderId());
            publish(EventKind.ERRAND_DELIVERED, delivered, command.traceId(),
                    new DeliveredPayload(delivered.orderId(), delivered.riderId(), command.evidenceReference()));
            notify(order.publisherId(), delivered, "errand.order.delivered");
            return delivered;
        });
    }


    /**
     * 骑手以本人身份抢单。定位同意与首点由调用方（控制器）从请求绑定后传入；
     * 当日接单量由 {@link #acceptInTx} 在持锁事务内统计（P2-37），本方法不再预读。
     */
    public ErrandOrder acceptOwnOrder(PublicId orderId, ErrandOrder.LocationConsent consent, ActiveTenant actor,
                                      String traceId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(actor, "actor");
        return accept(new AcceptErrand(actor.tenantId(), orderId, consent, traceId), actor);
    }
}

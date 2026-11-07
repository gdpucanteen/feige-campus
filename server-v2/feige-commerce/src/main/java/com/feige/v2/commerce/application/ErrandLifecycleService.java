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
            actor.requireSameTenant(command.tenantId());
            // 费用闸门（V98）：优先用本校发布配置的费用区间；旧 14 参命令（测试/遗留调用方）
            // 未携带时回落平台常量。生产控制器永远显式携带，缺省分支生产不可达。
            long minFeeMinor = command.minFeeMinor() != null ? command.minFeeMinor() : MIN_FEE_MINOR;
            long maxFeeMinor = command.maxFeeMinor() != null ? command.maxFeeMinor() : MAX_FEE_MINOR;
            Invariant.check(command.fee() != null && command.fee().isPositive(), ErrorCode.VALIDATION_FAILED,
                    "跑腿费必须为正");
            Invariant.check(command.fee().minor() >= minFeeMinor, ErrorCode.VALIDATION_FAILED,
                    "跑腿费低于起送价 ¥" + minFeeMinor / 100);
            Invariant.check(command.fee().minor() <= maxFeeMinor, ErrorCode.VALIDATION_FAILED,
                    "跑腿费超过上限 ¥" + maxFeeMinor / 100);
            // 价值声明校级上限（V147）：控制器按本校发布配置携带；null = 旧命令形态，只受平台上限约束；
            // 0 = 本校不收价值声明。
            Long itemValueCeiling = command.itemValueCeilingMinor();
            if (itemValueCeiling != null && command.itemValueMinor() != null
                    && command.itemValueMinor() > itemValueCeiling) {
                throw ErrorCode.VALIDATION_FAILED.of(itemValueCeiling == 0 ? "本校未开放物品价值声明"
                        : "价值声明超过本校上限 ¥" + itemValueCeiling / 100 + "（贵重物品请勿委托配送）");
            }

            ErrandOrder result = unitOfWork.inTransaction(() -> placeOrderInTx(command, actor, idempotencyKey));
            owner.metrics.errandOrderCreate("success");
            return result;
        } catch (RuntimeException ex) {
            owner.metrics.errandOrderCreate("failure");
            throw ex;
        }
    }


    /** 下单整链（幂等占有 + 订单 + 两次 CAS + 审计）一个工作单元。 */
    private ErrandOrder placeOrderInTx(PlaceErrandOrder command, ActiveTenant actor,
                                       IdempotencyKey idempotencyKey) {
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PLACE);
        String fingerprint = RequestFingerprint.of(command.tenantId(), command.campusId(),
                command.requiredRiderTier(), command.distanceMeters(), command.serviceWindowStart(),
                command.serviceWindowEnd(), command.pickUpPoint(), command.deliverToPoint(), command.itemType(),
                command.itemDescription(), command.itemValueMinor(), command.fee());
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

        ErrandOrder created = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, command.tenantId(),
                identifiers.nextOrderNo(command.tenantId(), OrderNumberGenerator.Channel.ERRAND, now),
                actor.actorId(), command.campusId(), command.requiredRiderTier(), command.distanceMeters(),
                command.serviceWindowStart(), command.serviceWindowEnd(), command.pickUpPoint(),
                command.deliverToPoint(), command.itemType(), command.itemDescription(), command.itemValueMinor(),
                command.fee(), command.fulfillmentPolicy(), now));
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
                "服务时段已结束，不能再接单");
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

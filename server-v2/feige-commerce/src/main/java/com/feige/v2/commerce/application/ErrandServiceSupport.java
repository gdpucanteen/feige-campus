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
import com.feige.v2.commerce.port.SecondhandOrderRepository;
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
 * 跑腿应用服务的共享基础设施（R-14 拆分）：持有全部仓储/端口依赖，承载跨簇的私有编排
 * （订单装载、CAS 提交、审计、事件、通知、结算命令投递、重放判定等）。行为与拆分前逐字一致。
 *
 * <p>三个 volatile 后置注入依赖（campusZones / slaTasks / metrics）也在本类；
 * 各簇通过 {@code owner} 读取 volatile 值，避免复制后注入不同步。
 */
abstract class ErrandServiceSupport {


    final ErrandOrderRepository orders;

    final SettlementCommandPort settlements;

    final PaymentQueryPort payments;

    final RiderEligibilityPort riderEligibility;

    final NotificationPort notifications;

    final IdempotentCommandRepository idempotency;

    final DomainEventPublisher events;

    final AuditTrailPort audit;

    final OrderNumberGenerator identifiers;

    final TimeProvider time;

    final CommercePolicy policy;

    final UnitOfWork unitOfWork;

    final ErrandEvidenceService evidenceService;

    final ErrandLocationService locationService;

    final ErrandReceiptCodeService receiptCodes;

    final ErrandDisputeRepository disputes;

    final ErrandPhoneWindowRepository phoneWindows;

    final RiderProfileRepository riderProfiles;

    /**
     * 来源联动（V154）：只在"下单时校验来源归属"这一处用到——不是跑腿聚合的依赖，
     * 更不参与状态机；装配层显式传入，单测传内存替身。
     */
    final SecondhandOrderRepository secondhandOrders;

    /**
     * 合票代收（V171）：下单时读来源单冻结的跑腿费，判定这笔运费是"已经随商品款收妥"还是"本单要自己收"。
     * <b>可空后置注入</b>：{@code null} = 不代收（本单照旧走渠道收款），存量装配与纯单测行为不变；
     * 生产装配在 {@code CommerceConfiguration#compose} 里显式注入。
     */
    volatile com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository secondhandFeeSnapshots;

    /**
     * 卖家包邮·平台垫付（V172）：按"承担方 + 商品重量 + 后台档位"算出这一趟该垫多少。
     * <b>可空后置注入</b>：{@code null} = 不垫付（卖家包邮的单照旧自己收款）。
     */
    volatile SecondhandSellerAdvancePolicy sellerAdvancePolicy;

    /**
     * 交易时限热供值（V186）：支付超时窗口是后台可配的同一个键 {@code commerce.trade.paymentWindowMinutes}，
     * 二手扫描早已改读热值，跑腿扫描此前仍读启动期 {@code CommercePolicy}——运营改数字只影响二手、跑腿静态不动。
     * <b>可空后置注入</b>：{@code null} = 未接线，回落 {@code CommercePolicy} 静态值（单测与纯领域上下文行为不变）。
     */
    volatile com.feige.v2.commerce.domain.support.TradeDeadlineSource tradeDeadlines;


    /**
     * 校园服务区域闸（6.1），<b>可空后置注入</b>：{@code null} = 不限制（测试台与存量装配的
     * 向后兼容口径——构造器签名不动，未配置区域闸的调用点行为不变）。生产装配
     * （V2CommerceConfiguration）在 compose 之后必须注入；一旦注入，接单时段判定即生效，
     * 没有区域配置的校园仍然放行（判据在 {@link ErrandCampusZoneService#assertServiceableAt}）。
     */
    volatile ErrandCampusZoneService campusZones;


    /**
     * SLA 救援任务服务（P1-15），<b>可空后置注入</b>：{@code DELIVERY_TIMEOUT} 只能靠它把
     * "货在骑手手上、钱在担保户"的单交给人工。构造器签名不动，未注入的调用点（单测）行为不变。
     *
     * <p>与校园区域闸不同的是：区域闸未注入 = 不限制（合理缺省），而本依赖未注入 =
     * 该告警无处可去。所以 {@code DELIVERY_TIMEOUT} 分支在未注入时**抛错**而不是静默跳过——
     * 宁可让调度每轮打一条 ERROR（配置缺失本来就该吵），也不接受"看起来处理过了"。
     */
    volatile ErrandSlaTaskService slaTasks;


    // 关键操作结果埋点（跑腿下单）：默认 noop，纯单测零感知；生产装配期由 bootstrap 注入。
    volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    // 成长体系积分/信用分接线（2026-10-25）：默认 noop，纯单测零感知；bootstrap 注入吞异常适配器。
    volatile com.feige.v2.kernel.growth.GrowthEventPort growth =
            com.feige.v2.kernel.growth.GrowthEventPort.NOOP;

    ErrandServiceSupport(
            ErrandOrderRepository orders,
            SettlementCommandPort settlements,
            PaymentQueryPort payments,
            RiderEligibilityPort riderEligibility,
            NotificationPort notifications,
            IdempotentCommandRepository idempotency,
            DomainEventPublisher events,
            AuditTrailPort audit,
            OrderNumberGenerator identifiers,
            TimeProvider time,
            CommercePolicy policy,
            UnitOfWork unitOfWork,
            ErrandEvidenceService evidenceService,
            ErrandLocationService locationService,
            ErrandReceiptCodeService receiptCodes,
            ErrandDisputeRepository disputes,
            ErrandPhoneWindowRepository phoneWindows,
            RiderProfileRepository riderProfiles,
            SecondhandOrderRepository secondhandOrders) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.riderEligibility = Objects.requireNonNull(riderEligibility, "riderEligibility");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.events = Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.evidenceService = Objects.requireNonNull(evidenceService, "evidenceService");
        this.locationService = Objects.requireNonNull(locationService, "locationService");
        this.receiptCodes = Objects.requireNonNull(receiptCodes, "receiptCodes");
        this.disputes = Objects.requireNonNull(disputes, "disputes");
        this.phoneWindows = Objects.requireNonNull(phoneWindows, "phoneWindows");
        this.riderProfiles = Objects.requireNonNull(riderProfiles, "riderProfiles");
        this.secondhandOrders = Objects.requireNonNull(secondhandOrders, "secondhandOrders");
    }

    ErrandServiceSupport(ErrandServiceSupport other) {
        this.orders = other.orders;
        this.settlements = other.settlements;
        this.payments = other.payments;
        this.riderEligibility = other.riderEligibility;
        this.notifications = other.notifications;
        this.idempotency = other.idempotency;
        this.events = other.events;
        this.audit = other.audit;
        this.identifiers = other.identifiers;
        this.time = other.time;
        this.policy = other.policy;
        this.unitOfWork = other.unitOfWork;
        this.evidenceService = other.evidenceService;
        this.locationService = other.locationService;
        this.receiptCodes = other.receiptCodes;
        this.disputes = other.disputes;
        this.phoneWindows = other.phoneWindows;
        this.riderProfiles = other.riderProfiles;
        this.secondhandOrders = other.secondhandOrders;
        this.campusZones = other.campusZones;
        this.slaTasks = other.slaTasks;
        this.metrics = other.metrics;
        this.growth = other.growth;
    }


    ActiveTenant systemViewer(long tenantId) {
        return new ActiveTenant(policy.systemOperatorId(), tenantId, tenantId,
                com.feige.v2.contracts.tenant.ActorRole.FINANCE_OPERATOR, 1L, java.util.Set.of());
    }


    String evidenceSummary(long tenantId, PublicId orderId) {
        int pickup = evidenceService.evaluate(tenantId, orderId, ErrandEvidenceStage.PICKUP).acceptedCount();
        int delivery = evidenceService.evaluate(tenantId, orderId, ErrandEvidenceStage.DELIVERY).acceptedCount();
        return "pickup=" + pickup + ",delivery=" + delivery;
    }


    /** 骑手净收益：抽成比例取本单下单时冻结的快照（V147），三种完成方式共用这一个算点。 */
    Money riderEarningOf(ErrandOrder order) {
        return policy.riderEarning(order.fee(), order.policy().platformCommissionBps());
    }


    /** 已取货后终止的骑手补偿：50% 应得收入、下限 2 元、上限本单全款（{@link CommercePolicy}）。 */
    Money riderPenaltyOf(ErrandOrder order) {
        return policy.riderBreachPenalty(order.fee(), order.policy().riderDefaultBps());
    }

    Money riderCompensationOf(ErrandOrder order) {
        return policy.riderCompensation(order.fee(), riderEarningOf(order));
    }


    /**
     * 骑手收款方账户"缺才开"（P0-3）：收益入账与违约扣款落在同一个"待结算收益"账户上。
     *
     * <p>旧口径直接解析 USER_WALLET，而全仓没有任何生产代码给骑手开过户——纯骑手的第一笔
     * 完成必然 {@code RESOURCE_NOT_FOUND}，整个完成/违约回退事务回滚（订单永停、资金永停）。
     * 账户由 {@code uk_ledger_account(kind, owner_id, currency)} 保证唯一，重复调用幂等。
     */
    PublicId riderSettlementAccount(ErrandOrder order) {
        return payments.ensureSettlementAccount(order.tenantId(), order.riderId(),
                PaymentQueryPort.SettlementPurpose.RIDER_EARNING, order.fee().currency());
    }


    /** 结算命令投递（幂等键 {@code <orderId>:RIDER_EARNING}）。资金上下文拒绝时立刻退回可重试态。 */
    SettlementSubmission submitEarning(ErrandOrder order, Supervision supervision, String traceId) {
        revalidateRiderBeforeSettlement(order);
        PublicId riderAccount = riderSettlementAccount(order);
        SettlementCommand command = order.earningCommand(riderAccount, time.now(), traceId);
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(),
                    command.amount().minor()));
        } else if (outcome == SettlementCommandPort.Outcome.REJECTED) {
            ErrandOrder failed = order.failSettlement(command.businessEventId(), supervision, order.orderState(),
                    order.version());
            commit(order, failed, ACTION_SETTLEMENT_SUBMIT, supervision, traceId);
        }
        return new SettlementSubmission(command, outcome);
    }


    /**
     * 补偿入账（owner 2026-11-14）：与正常结算同一账本、同一科目（{@code RIDER_EARNING}），
     * 只是幂等键换成 {@code <orderId>:RIDER_COMPENSATION}，不给现金、不手工转账。
     *
     * <p>钱从担保持有/平台垫付池出（{@code RIDER_EARNING} 的 payer 侧就是它），
     * 所以"买家出"与"平台出"在这一层是同一笔出账：两者差别只在退款端扣不扣这笔钱，
     * 终止链路里没有任何"找卖家追"的动作。
     */
    SettlementSubmission submitRiderCompensation(ErrandOrder order, Money amount, String traceId) {
        PublicId riderAccount = riderSettlementAccount(order);
        SettlementCommand command = new SettlementCommand(order.riderCompensationEventId(),
                SettlementCommand.SettlementKind.RIDER_EARNING, order.orderId(), "ERRAND_ORDER",
                order.tenantId(), null, riderAccount, amount, time.now(), traceId);
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(),
                    command.amount().minor()));
        }
        return new SettlementSubmission(command, outcome);
    }


    /**
     * 违约回退的载体（P1-15 抽出）：管理员判定与系统超时判定走**同一条链**，
     * 唯一差别是监督者（前者带审批引用，后者带超时任务身份）。
     *
     * <p>刻意不给系统侧复制一份实现：违约金比例、退款口径、扣款失败不回滚整链这些决定
     * 只允许有一个实现点，否则"超时自动违约"会慢慢长成与"人工判定违约"不同的第二套规则。
     */
    ErrandOrder applyRiderDefault(long tenantId, PublicId orderId, Supervision supervision,
                                          String traceId) {
        ErrandOrder order = load(tenantId, orderId);
        // 比例取本单下单时冻结的快照（V147）：骑手接单时认的是那一版规则，事后改配置不追溯。
        Money penalty = riderPenaltyOf(order);
        ErrandOrder expired = order.declareRiderDefault(penalty,
                order.abortsIntoRefund() ? identifiers.nextPublicId() : null, supervision, order.orderState(),
                order.version());
        commit(order, expired, ACTION_EXPIRE, supervision, traceId);
        submitRemainingRefund(expired, supervision, traceId);
        if (penalty.isPositive()) {
            // 扣款从骑手的待结算收益账户走（缺才开）：从未入账的骑手会是空账户，
            // 由资金侧按余额不足拒绝并落审计，绝不把整个违约回退（含用户退款）一起回滚。
            submit(expired.debitCommand(riderSettlementAccount(expired),
                    time.now(), traceId), supervision, expired, traceId);
        }
        notify(expired.publisherId(), expired, "errand.rider.defaulted");
        return expired;
    }


    /**
     * 为聚合已登记的在途退款投递命令。没有登记工单就不投：那笔钱要么还没被审核通过，
     * 要么本来就已经有一条命令在路上。
     */
    void submitRemainingRefund(ErrandOrder order, Supervision supervision, String traceId) {
        PublicId ticketId = order.pendingRefundTicket();
        Money remaining = order.refundable();
        if (ticketId == null || !remaining.isPositive()) {
            return;
        }
        submit(order.refundCommand(ticketId, remaining, time.now(), traceId), supervision, order, traceId);
    }


    /**
     * 退款 / 违约扣回的投递（P1-5 方向 1 + 方向 3 收口）。
     *
     * <p><b>为什么被拒必须逐类留痕</b>：此前只有 {@code RIDER_DEBIT} 写了审计，
     * {@code ESCROW_REFUND} 被拒是"一个字都不留"——订单停在 {@code REFUND_REQUESTED}，
     * SETTLEMENT_SUBMIT 扫描按节拍无限重投，而 {@code REJECTED} 是**正常返回**（不抛异常），
     * 于是 P1-4 那条"失败账 → 退避 → 死信 → 告警"的观测面**永远看不到它**
     * （那条面只收异常，不收业务拒绝）。结果是一笔被永久拒绝的退款：既没有订单级痕迹，
     * 也不会进任何读数，全过程只有扫描日志。这正是报告点名的那一处资损盲区。
     *
     * <p><b>窗口（{@code settlementRetryWindow}）在这里被接上，且刻意"只改记码、不改行为"</b>：
     * 以订单自身的事实基准起算（完成单 {@code completedAt}、中止单 {@code cancelledAt}，
     * 与 {@link #settlementReplayDeadline} 同一个源，避免"扫描一条钟、告警另一条钟"），
     * 超窗的重投被拒改用 {@link #ACTION_REFUND_REJECTED_OVER_WINDOW}。
     * 重投**不停**——账户冻结解冻后必须能自行生效，停掉会把一次可自愈的故障变成一张人工工单；
     * 可见性由记码 + 审计计数提供，而不是由"把单子挪出扫描谓词"提供。
     *
     * <p>这与收益侧 {@code submitEarning} 的形状不同并非疏漏：收益有 {@code SETTLEMENT_FAILED}
     * 这个真实终态可落，退款侧 {@code PaymentState} 没有失败态
     * （{@code canMoveTo(REFUND_REQUESTED)} 只允许 PAID / REFUNDED_*），
     * 硬造一个会与自动重投的终局判据分叉。
     */
    SettlementSubmission submit(SettlementCommand command, Supervision supervision, ErrandOrder order,
                                        String traceId) {
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(),
                    command.amount().minor()));
        } else if (outcome == SettlementCommandPort.Outcome.REJECTED) {
            // 违约扣回被拒不影响用户退款：退款命令已独立投递，这里只留下审计事实供人工跟进。
            // 退款被拒同样要留痕——两者共用这一条出口，只有记码不同。
            String action = command.kind() == SettlementCommand.SettlementKind.RIDER_DEBIT
                    ? ACTION_DEBIT
                    : overRetryWindow(order) ? ACTION_REFUND_REJECTED_OVER_WINDOW : ACTION_REFUND_REJECTED;
            audit.record(StateMove.of(action, order, order, supervision, traceId));
        }
        return new SettlementSubmission(command, outcome);
    }


    /**
     * 重投是否已超出 {@code settlementRetryWindow}（P1-5 方向 3）。
     *
     * <p>基准取订单自身的完成/中止时刻，与 SETTLEMENT_SUBMIT 扫描的
     * {@link #settlementReplayDeadline} 同源；两条事实都没有（既非完成也非中止）时返回
     * {@code false}——判不出来就不给"超窗"这个判词，宁可少报也不虚报。
     */
    boolean overRetryWindow(ErrandOrder order) {
        Instant base = order.completedAt() != null ? order.completedAt() : order.cancelledAt();
        return base != null && !time.now().isBefore(base.plus(policy.settlementRetryWindow()));
    }


    /**
     * 入账前再次核验骑手资质：被封禁的骑手不能靠历史消息补偿把收益刷进去。
     * 拒绝后订单保持 {@code SETTLEMENT_REQUESTED}，由超时任务持续重投，等待人工复核。
     */
    void revalidateRiderBeforeSettlement(ErrandOrder order) {
        revalidateRiderBeforeSettlement(order,false);
    }

    void revalidateRiderBeforeSettlement(ErrandOrder order, boolean locking) {
        Instant serviceAt = order.completedAt() == null ? time.now() : order.completedAt();
        var request = new RiderEligibilityPort.Request(
                order.riderId(), order.orderId(), order.campusId(), order.tenantId(), order.requiredRiderTier(),
                order.distanceMeters(), order.serviceWindowStart(), order.serviceWindowEnd(), serviceAt, 0);
        RiderEligibility revalidated = locking ? riderEligibility.evaluateForSettlement(request) : riderEligibility.evaluate(request);
        Invariant.check(!revalidated.blocksEarningSettlement(), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "骑手结算资质复核不通过：" + revalidated.describe());
    }


    ErrandOrder load(long tenantId, PublicId orderId) {
        return orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
    }


    ErrandOrder commit(ErrandOrder before, ErrandOrder next, String action, Supervision actor,
                               String traceId) {
        if (!orders.compareAndSet(next, before.orderState(), before.version())) {
            ErrandOrder current = load(next.tenantId(), next.orderId());
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(action + " 条件更新失败，订单已被并发修改: "
                    + current.orderState() + "/v" + current.version());
        }
        audit.record(StateMove.of(action, before, next, actor, traceId));
        return next;
    }


    void publish(EventKind kind, ErrandOrder order, String traceId, Object payload) {
        events.publish(DomainEventEnvelope.of(kind, identifiers.nextPublicId().value(), order.orderId().value(),
                order.tenantId(), time.now(), traceId, payload));
    }


    void notify(PublicId recipient, ErrandOrder order, String templateKey) {
        notifications.notify(new NotificationPort.Notice(order.tenantId(), recipient, templateKey, order.orderId(),
                Map.of("orderNo", order.orderNo()), time.now()));
    }


    void notifyBroadcast(ErrandOrder order, String templateKey) {
        notify(order.publisherId(), order, templateKey);
        if (order.riderId() != null) {
            notify(order.riderId(), order, templateKey);
        }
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


    /** 结算重放：先重试被拒绝的结算态，再按订单事实重建同一条命令投递。 */
    ErrandOrder replaySettlement(ErrandOrder order, Supervision system, String traceId) {
        ErrandOrder requested = order.settlementState() == SettlementState.SETTLEMENT_FAILED
                ? retrySettlement(order, system, traceId) : order;
        submitEarning(requested, system, traceId);
        return requested;
    }


    ErrandOrder retrySettlement(ErrandOrder order, Supervision system, String traceId) {
        ErrandOrder retried = order.retrySettlement(system, order.orderState(), order.version());
        commit(order, retried, ACTION_SETTLEMENT_SUBMIT, system, traceId);
        return retried;
    }


    /**
     * 在途退款重投（P1-5）：订单状态一个字节都不动，只是把聚合里登记的那张工单按同一幂等键
     * 再投一次。不 commit、不写审计——重放不改任何事实，"投递"本身也不是状态迁移；
     * 真正的落地由资金上下文的回执经 {@link #confirmRefund} 完成（回执一到，工单号释放、
     * 付款态落 REFUNDED_*，这条扫描就不再命中）。队列判 DUPLICATE 是正常路径而非异常。
     *
     * <p>复用 {@link #submitRemainingRefund} 而不是另起一条投递路径：金额、币种、工单归属三道
     * 校验（含"没有工单就不投"）都在那里，重投与首次投递必须是同一条咽喉。
     */
    ErrandOrder replayRefund(ErrandOrder order, Supervision system, String traceId) {
        submitRemainingRefund(order, system, traceId);
        return order;
    }
}

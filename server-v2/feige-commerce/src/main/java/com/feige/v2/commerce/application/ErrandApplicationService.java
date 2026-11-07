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


/**
 * 跑腿应用服务（V4）：接单（定位同意门槛）→ 证据化取货/送达 → 收货码/自动完结/管理员三种完成 →
 * 异议与售后 → 结算命令投递。
 *
 * <p>骑手收益的资金出口只有一个——{@link SettlementCommandPort}。三种完成方式都固化收益金额并
 * 投递同一条幂等键命令（{@code <orderId>:RIDER_EARNING}），重复完成、补偿重放、管理员重复操作
 * 最多产生同一条命令。完成事实（{@code errand_completion_fact}）在同一事务内写入且不可改写。
 *
 * <p>接单是并发最密集的动作：先复核骑手资质凭证与定位同意+首点，再由条件更新决定唯一胜出者。
 */
public class ErrandApplicationService extends ErrandServiceSupport {


    static final String ACTION_PLACE = "errand.place";

    static final String ACTION_PAYMENT = "errand.payment-consumed";
    static final String ACTION_PAYMENT_ORPHAN = "errand.payment-consumed-orphan";

    static final String ACTION_ACCEPT = "errand.accept";

    /** 骑手放弃接单（P2-31）：订单退回接单广场的审计动作名。 */
    static final String ACTION_RELEASED = "errand.released";

    static final String ACTION_PICKED_UP = "errand.picked-up";

    static final String ACTION_DELIVERED = "errand.delivered";

    static final String ACTION_COMPLETE = "errand.complete";

    static final String ACTION_SETTLEMENT_SUBMIT = "errand.settlement-submit";

    static final String ACTION_SETTLEMENT_RECEIPT = "errand.settlement-receipt";

    static final String ACTION_DEBIT = "errand.rider-debit";

    /** 退款/扣回命令被资金上下文拒绝（P1-5 方向 1）：订单级留痕，此前 {@code ESCROW_REFUND} 被拒一个字都不留。 */
    static final String ACTION_REFUND_REJECTED = "errand.refund-rejected";

    /**
     * 同上，但**已超出重投窗口**（P1-5 方向 3，消费 {@code settlementRetryWindow}）。
     *
     * <p>与 {@link #ACTION_REFUND_REJECTED} 分开记码而不是加一列：审计是"每次真实发生的事件"的记录，
     * 被拒本身每次都是真事件，重投窗口只是给这条事件加一个"已经很久了"的判词。
     * 分开记码让运维能用一次审计查询数出"超窗被拒"的量，同时**不改变重投行为**（见 {@code submit}）。
     */
    static final String ACTION_REFUND_REJECTED_OVER_WINDOW = "errand.refund-rejected-over-window";

    static final String ACTION_CANCEL = "errand.cancel";

    static final String ACTION_EXPIRE = "errand.expire";

    static final String ACTION_REFUND_APPROVE = "errand.refund-approve";

    static final String ACTION_REFUND_RECEIPT = "errand.refund-receipt";

    static final String ACTION_ESCROW_RELEASE = "errand.escrow-release";

    static final String ACTION_DISPUTE_OPEN = "errand.dispute-open";

    static final String ACTION_DISPUTE_RESOLVE = "errand.dispute-resolve";

    static final String ACTION_ADMIN_COMPLETE = "errand.admin-complete";

    static final String ACTION_AUTO_COMPLETE = "errand.auto-complete";

    static final String ACTION_RISK_MARK = "errand.risk-mark";


    /** 争议明细的 kind 词表（与 {@code errand_dispute.kind} 列同源）。 */
    static final String DISPUTE_KIND_AWAITING_CONFIRMATION = "AWAITING_CONFIRMATION";

    static final String DISPUTE_KIND_POST_SALE = "POST_SALE";


    private static final int MAX_SCAN_LIMIT = 200;


    /**
     * 后置注入校园服务区域闸（6.1）：只允许装配根在 compose 之后调用一次；
     * 传 {@code null} 显式关闭（与未注入同义，测试台向后兼容）。
     */
    public void setCampusZoneService(ErrandCampusZoneService campusZoneService) {
        this.campusZones = campusZoneService;
    }


    /** 后置注入 SLA 救援任务服务（P1-15）：装配根在 compose 之后调用一次。 */
    public void setSlaTaskService(ErrandSlaTaskService slaTaskService) {
        this.slaTasks = slaTaskService;
    }


    /** 业务指标端口：装配根在 compose 之后调用一次。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    /** 成长体系接线端口：装配根在 compose 之后调用一次；各完成簇通过 owner 读取。 */
    public void setGrowthEventPort(com.feige.v2.kernel.growth.GrowthEventPort growth) {
        this.growth = growth == null ? com.feige.v2.kernel.growth.GrowthEventPort.NOOP : growth;
    }

    /**
     * 跑腿发布/接单总开关（forum_setting errand.publishEnabled / errand.acceptEnabled）：
     * 缺省=允许（既有单测不注入时行为不变）。
     */
    private java.util.function.BooleanSupplier publishEnabled = () -> true;
    private java.util.function.BooleanSupplier acceptEnabled = () -> true;

    /** 跑腿发布/接单总开关注入（2026-10-28 backlog）：热读 forum_setting。 */
    public void setFeatureFlags(java.util.function.BooleanSupplier publishEnabled,
                               java.util.function.BooleanSupplier acceptEnabled) {
        this.publishEnabled = java.util.Objects.requireNonNull(publishEnabled, "publishEnabled");
        this.acceptEnabled = java.util.Objects.requireNonNull(acceptEnabled, "acceptEnabled");
    }


    // ------------------------------------------------------------------ 命令入参

    public record PlaceErrandOrder(
            long tenantId,
            PublicId campusId,
            int requiredRiderTier,
            int distanceMeters,
            Instant serviceWindowStart,
            Instant serviceWindowEnd,
            String pickUpPoint,
            String deliverToPoint,
            String itemType,
            String itemDescription,
            Long itemValueMinor,
            Money fee,
            ErrandFulfillmentPolicy fulfillmentPolicy,
            String traceId,
            Long minFeeMinor,
            Long maxFeeMinor,
            Long itemValueCeilingMinor) {

        public PlaceErrandOrder {
            fulfillmentPolicy = Objects.requireNonNull(fulfillmentPolicy,
                    "fulfillmentPolicy：开单必须冻结履约策略快照");
        }

        /**
         * 旧 14 参形态：费用区间缺省为 null = 生命周期层回落平台常量（¥2 起送 / ¥100000 上限）。
         * 生产控制器永远走全参形态，显式携带本校当前发布配置的费用区间（V98）与价值声明上限（V147）。
         */
        public PlaceErrandOrder(long tenantId, PublicId campusId, int requiredRiderTier, int distanceMeters,
                                Instant serviceWindowStart, Instant serviceWindowEnd, String pickUpPoint,
                                String deliverToPoint, String itemType, String itemDescription,
                                Long itemValueMinor, Money fee, ErrandFulfillmentPolicy fulfillmentPolicy,
                                String traceId) {
            this(tenantId, campusId, requiredRiderTier, distanceMeters, serviceWindowStart, serviceWindowEnd,
                    pickUpPoint, deliverToPoint, itemType, itemDescription, itemValueMinor, fee,
                    fulfillmentPolicy, traceId, null, null, null);
        }

        /** 旧 16 参形态（V98）：价值声明校级上限缺省为 null = 只受平台上限约束。 */
        public PlaceErrandOrder(long tenantId, PublicId campusId, int requiredRiderTier, int distanceMeters,
                                Instant serviceWindowStart, Instant serviceWindowEnd, String pickUpPoint,
                                String deliverToPoint, String itemType, String itemDescription,
                                Long itemValueMinor, Money fee, ErrandFulfillmentPolicy fulfillmentPolicy,
                                String traceId, Long minFeeMinor, Long maxFeeMinor) {
            this(tenantId, campusId, requiredRiderTier, distanceMeters, serviceWindowStart, serviceWindowEnd,
                    pickUpPoint, deliverToPoint, itemType, itemDescription, itemValueMinor, fee,
                    fulfillmentPolicy, traceId, minFeeMinor, maxFeeMinor, null);
        }
    }


    public record PaymentSucceededNotice(long tenantId, PublicId orderId, PublicId paymentId, Money paidAmount,
                                         String messageId, String traceId) {
    }


    /**
     * 接单命令。当日已接单量<b>不进命令</b>：它由 {@link #acceptInTx} 在持骑手档案行锁的事务内
     * 现算（P2-37），杜绝"读在事务外、用在事务内"的 TOCTOU，也杜绝任何调用方自报计数。
     */
    public record AcceptErrand(long tenantId, PublicId orderId,
                               ErrandOrder.LocationConsent locationConsent, String traceId) {
    }


    public record RecordPickup(long tenantId, PublicId orderId, String evidenceReference, String note,
                               String traceId) {
    }


    /** 骑手放弃接单（P2-31）：只有接单骑手本人、只有 ACCEPTED 态；订单退回 PAID 池。 */
    public record ReleaseErrand(long tenantId, PublicId orderId, String reason, String traceId) {
    }


    public record RecordDelivery(long tenantId, PublicId orderId, String evidenceReference, String note,
                                 String traceId) {
    }


    public record CancelErrand(long tenantId, PublicId orderId, ErrandCloseKind closeKind, String approvalRef,
                               String reason, String traceId) {
    }


    public record DeclareRiderDefault(long tenantId, PublicId orderId, String approvalRef, String reason,
                                      String traceId) {
    }


    public record ApproveRefund(long tenantId, PublicId orderId, PublicId ticketId, Money amount, String approvalRef,
                                String reason, String traceId) {
    }


    /** 管理员对已完成订单强制放款骑手收益（跑腿侧的 FORCE_RELEASE_ESCROW 用例）。 */
    public record ReleaseEarning(long tenantId, PublicId orderId, String approvalRef, String reason,
                                 String traceId) {
    }


    public record RefundReceipt(long tenantId, PublicId orderId, PublicId ticketId, Money refundedAmount,
                                String messageId, String traceId) {
    }


    public record SettlementReceipt(long tenantId, PublicId orderId, String businessEventId, boolean success,
                                    String reason, String traceId) {
    }


    /** 收货码完成入口：{@link #finishReceiptCodeCompletion}（原码只在该方法的核验参数中出现）。 */
    public record CompleteByReceiptCode(long tenantId, PublicId orderId, String traceId) {
    }


    public record OpenDispute(long tenantId, PublicId orderId, String category, String description,
                              String traceId) {
    }


    public record ResolveDispute(long tenantId, PublicId orderId, boolean upholdUser, String resolutionNote,
                                 String approvalRef, String reason, String traceId) {
    }


    public record AdminComplete(long tenantId, PublicId orderId, boolean capabilityOk, String approvalRef,
                                String reason, String traceId) {
    }


    public record MarkRisk(long tenantId, PublicId orderId, ErrandRiskLevel risk, String approvalRef,
                           String reason, String traceId) {
    }


    public record ScanQuery(String cursor, int limit) {

        public ScanQuery {
            if (limit <= 0 || limit > MAX_SCAN_LIMIT) {
                throw ErrorCode.VALIDATION_FAILED.of("扫描批量必须落在 1~" + MAX_SCAN_LIMIT + " 之间: " + limit);
            }
        }
    }


    public enum TimeoutKind {
        /** 未付款超时过期。 */
        PAYMENT_TIMEOUT,
        /** 无人接单超时：过期并退款。 */
        ACCEPTANCE_TIMEOUT,
        /**
         * 接单后不取货超时（P1-15）：骑手已接单但超过取货窗口仍未取货 ⇒ 视同不履约，
         * 走与管理员判定完全相同的违约回退链（订单过期 + 发布者全额退款 + 骑手违约扣款 + 通知）。
         * 判据是"货从未离开过发布者"，所以自动全额退款是安全且无歧义的。
         */
        PICKUP_TIMEOUT,
        /**
         * 取货后不送达超时（P1-15）：货已在骑手手上，"自动退款"会与"其实已经送到"冲突，
         * 所以本条**不做任何资金动作**，只把订单升级成 CRITICAL 层人工救援任务并告警，
         * 由管理员在取消/违约回退/人工完结之间裁决。
         */
        DELIVERY_TIMEOUT,
        /** 送达后用户未确认：到期做自动完结资格评估（合格自动完结，否则写阻断原因）。 */
        CONFIRMATION_TIMEOUT,
        /**
         * 资金命令已生成但未落地：完成单的收益放款、以及中止单（{@code CANCELLED}）的在途退款，
         * 都按同一幂等键重投（P1-5）。
         *
         * <p>两条路共用这一条扫描，是因为它们面对的是同一个失败窗口：命令已经造好、订单事实已经落库，
         * 但"投递"这一步要么在事务提交与投递之间崩掉、要么被资金上下文拒绝（账户冻结等）。扫描按
         * 订单当下的事实分流（完成 → 放款，中止 → 退款），重投都用同一幂等键，队列判 DUPLICATE。
         * 回执一到（{@code SETTLED} / {@code REFUNDED_*}），本条谓词自然不再命中。
         */
        SETTLEMENT_SUBMIT
    }


    public record TimeoutTask(PublicId orderId, long tenantId, TimeoutKind kind, Instant deadline) {
    }


    /** 完成动作的结果：推进后的订单与骑手收益命令投递结果（重放时也能拿到同一条命令）。 */
    public record CompletionResult(ErrandOrder order, SettlementSubmission submission) {
    }


    public record AcceptedPayload(PublicId orderId, PublicId riderId, PublicId publisherId, long tenantId) {
    }


    public record DeliveredPayload(PublicId orderId, PublicId riderId, String evidenceReference) {
    }


    public record SettlementDuePayload(PublicId orderId, PublicId riderId, long earningMinor) {
    }


    public record SettlementRequestedPayload(String businessEventId, String kind, PublicId orderId,
                                             long amountMinor) {
    }


    public record DisputePayload(PublicId orderId, PublicId openedBy, String category, boolean postSale) {
    }


    public record AutoCompletionBlockedPayload(PublicId orderId, String blockReason, String jobId) {
    }


    // ------------------------------------------------------------------ 下单与支付

    /**
     * 起送价（平台口径缺省值，¥2；V98 起为**每校可配**——配置中心 payload 的 {@code minFeeMinor}，
     * 本常量退化为：V98 迁移回填值 + 旧 14 参下单命令的缺省闸门）。悬赏模式下发单人自主定价，
     * 低于起送价的悬赏不进接单广场——骑手搬送一趟的保底报酬。
     */
    public static final long MIN_FEE_MINOR = 200;


    /**
     * 跑腿费上限（平台口径缺省值，¥100000 = 10_000_000 分，P2-15；V98 起为**每校可配**——
     * 配置中心 payload 的 {@code maxFeeMinor}，取值域 1~本值，本常量退化为迁移回填值与
     * 旧命令缺省闸门）。
     *
     * <p>悬赏买的是"一趟校园配送"，超过此额度不可能是真实业务。没有上限时，STUDENT 角色即可提交
     * {@code Long.MAX_VALUE}：下单成功，但完成时的 {@code CommercePolicy.netOf} 走
     * {@code Math.multiplyExact} 溢出抛 {@code ArithmeticException}（500），**该订单永远无法完成**，
     * 退款/扣款路径的 {@code Money.add} 同样可能溢出。契约 {@code feeAmountMinor.maximum} 与本值同数。
     */
    public static final long MAX_FEE_MINOR = 10_000_000L;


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


    /** 档案投影固定取最近 5 单（契约 maxItems 5 的服务端口径）。 */
    public static final int RECENT_ORDER_LIMIT = 5;


    /** 骑手档案切片：无档案行时交付层下发 {@code rider=null}，不伪造 {@code NONE} 行。 */
    public record RiderSummary(RiderProfile.State state, RiderQualification.Level qualificationLevel,
                               java.time.Instant suspendedUntil) {
    }


    /** 五项订单计数：发布/接单两视角的总量与完成量 + 发起的争议数。 */
    public record UserErrandStats(int publishedCount, int riddenCount, int completedAsPublisher,
                                  int completedAsRider, int disputesOpened) {
    }


    /** 用户跑腿档案聚合投影（最近订单保留领域形状，出参闸在交付层 {@code rowOf}）。 */
    public record ErrandUserProfile(PublicId userId, RiderSummary rider, UserErrandStats errandStats,
                                    List<ErrandOrder> recentOrders) {
        public ErrandUserProfile {
            recentOrders = List.copyOf(recentOrders);
        }
    }


    /** 后台筛选条件（词表 {@code name()}，{@code null} 即不参与谓词）。 */
    public record AdminListFilter(String state, String blockReason, String riskLevel,
                                  Boolean disputeOpen, Boolean pendingConfirmation, Instant now) {

        ErrandOrderRepository.AdminFilter toPort() {
            return new ErrandOrderRepository.AdminFilter(state, blockReason, riskLevel,
                    disputeOpen, pendingConfirmation, now);
        }
    }


    /** 争议明细投影：{@code kind} 是 AWAITING_CONFIRMATION/POST_SALE 词表值。 */
    public record AdminDisputeDetail(String kind, ErrandOrder.Dispute dispute, PublicId resolvedBy) {
    }


    /** 手机号窗口投影。 */
    public record PhoneWindowView(Instant visibleUntil, String hiddenReason) {
    }


    /**
     * 跑腿订单列表查询：角色视角 + 游标 + 页大小（契约 {@code limit} 为 1~100）。
     */
    public record ListErrands(ErrandOrderRepository.PartyRole role, String cursor, int limit) {

        private static final int MAX_PUBLIC_PAGE_SIZE = 100;

        public ListErrands {
            Objects.requireNonNull(role, "role");
            pageSize(limit);
        }

        /** 接单广场等不经角色的读用例复用同一页大小口径（契约 {@code limit} 为 1~100）。 */
        static int pageSize(int limit) {
            if (limit < 1 || limit > MAX_PUBLIC_PAGE_SIZE) {
                throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PUBLIC_PAGE_SIZE + "，收到 " + limit);
            }
            return limit;
        }
    }

    private final ErrandLifecycleService lifecycle;
    private final ErrandCompletionService completion;
    private final ErrandDisputeService dispute;
    private final ErrandSettlementService settlement;
    private final ErrandReadModelService readModel;

    @SuppressWarnings("parameter-number")
    public ErrandApplicationService(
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
            RiderProfileRepository riderProfiles) {
        super(orders, settlements, payments, riderEligibility, notifications, idempotency, events, audit, identifiers, time, policy, unitOfWork, evidenceService, locationService, receiptCodes, disputes, phoneWindows, riderProfiles);
        this.lifecycle = new ErrandLifecycleService(this);
        this.completion = new ErrandCompletionService(this);
        this.dispute = new ErrandDisputeService(this);
        this.settlement = new ErrandSettlementService(this);
        this.readModel = new ErrandReadModelService(this);
    }

    public ErrandOrder placeOrder(PlaceErrandOrder command, ActiveTenant actor, IdempotencyKey idempotencyKey) {
        // 跑腿发布总开关（errand.publishEnabled）：0=关闭发布任务，在落单/收款之前如实拒绝。
        if (!publishEnabled.getAsBoolean()) {
            throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("跑腿任务发布当前关闭，请稍后再试");
        }
        return lifecycle.placeOrder(command, actor, idempotencyKey);
    }

    public ErrandOrder consumePaymentSucceeded(PaymentSucceededNotice notice) {
        return lifecycle.consumePaymentSucceeded(notice);
    }

    public ErrandOrder accept(AcceptErrand command, ActiveTenant actor) {
        // 跑腿接单总开关（errand.acceptEnabled）：0=关闭骑手接单，在接单状态迁移之前如实拒绝。
        if (!acceptEnabled.getAsBoolean()) {
            throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("跑腿接单当前关闭，请稍后再试");
        }
        return lifecycle.accept(command, actor);
    }

    public ErrandOrder releaseByRider(ReleaseErrand command, ActiveTenant actor) {
        return lifecycle.releaseByRider(command, actor);
    }

    public ErrandOrder markPickedUp(RecordPickup command, ActiveTenant actor) {
        return lifecycle.markPickedUp(command, actor);
    }

    public ErrandOrder markDelivered(RecordDelivery command, ActiveTenant actor) {
        return lifecycle.markDelivered(command, actor);
    }

    public CompletionResult finishReceiptCodeCompletion(long tenantId, PublicId orderId, String code, ActiveTenant actor, IdempotencyKey idempotencyKey, String traceId) {
        return completion.finishReceiptCodeCompletion(tenantId, orderId, code, actor, idempotencyKey, traceId);
    }

    public CompletionResult adminComplete(AdminComplete command, ActiveTenant actor) {
        return completion.adminComplete(command, actor);
    }

    public Optional<ErrandOrder> attemptAutoCompletion(TimeoutTask task, String traceId) {
        return completion.attemptAutoCompletion(task, traceId);
    }

    public ErrandOrder openDispute(OpenDispute command, ActiveTenant actor) {
        return dispute.openDispute(command, actor);
    }

    public ErrandOrder openPostCompletionDispute(OpenDispute command, ActiveTenant actor) {
        return dispute.openPostCompletionDispute(command, actor);
    }

    public ErrandOrder resolveDispute(ResolveDispute command, ActiveTenant actor) {
        return dispute.resolveDispute(command, actor);
    }

    public ErrandOrder resolvePostCompletionDispute(ResolveDispute command, ActiveTenant actor) {
        return dispute.resolvePostCompletionDispute(command, actor);
    }

    public ErrandOrder markRisk(MarkRisk command, ActiveTenant actor) {
        return dispute.markRisk(command, actor);
    }

    public ErrandOrder recordSettlementResult(SettlementReceipt receipt) {
        return settlement.recordSettlementResult(receipt);
    }

    public ErrandOrder cancel(CancelErrand command, ActiveTenant actor) {
        return settlement.cancel(command, actor);
    }

    public ErrandOrder declareRiderDefault(DeclareRiderDefault command, ActiveTenant actor) {
        return settlement.declareRiderDefault(command, actor);
    }

    public SettlementSubmission approveRefund(ApproveRefund command, ActiveTenant actor) {
        return settlement.approveRefund(command, actor);
    }

    public SettlementSubmission releaseEarning(ReleaseEarning command, ActiveTenant actor) {
        return settlement.releaseEarning(command, actor);
    }

    public ErrandOrder confirmRefund(RefundReceipt receipt) {
        return settlement.confirmRefund(receipt);
    }

    public ErrandOrder acceptOwnOrder(PublicId orderId, ErrandOrder.LocationConsent consent, ActiveTenant actor, String traceId) {
        if (!acceptEnabled.getAsBoolean()) {
            throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("跑腿接单当前关闭，请稍后再试");
        }
        return lifecycle.acceptOwnOrder(orderId, consent, actor, traceId);
    }

    public ErrandOrder findForParticipant(long tenantId, PublicId orderId, ActiveTenant viewer) {
        return readModel.findForParticipant(tenantId, orderId, viewer);
    }

    public CursorPage<ErrandOrder> adminPage(long tenantId, AdminListFilter filter, String cursor, int limit) {
        return readModel.adminPage(tenantId, filter, cursor, limit);
    }

    public CursorPage<ErrandOrder> adminUserTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        return readModel.adminUserTimeline(tenantId, userId, cursor, limit);
    }

    public CursorPage<RiderProfile> ridersForAdmin(long tenantId, RiderProfile.State state, String cursor, int limit) {
        return readModel.ridersForAdmin(tenantId, state, cursor, limit);
    }

    public CursorPage<ErrandOrder> rescueQueue(long tenantId, String blockReason, String cursor, int limit) {
        return readModel.rescueQueue(tenantId, blockReason, cursor, limit);
    }

    public ErrandOrder orderForAdmin(long tenantId, PublicId orderId) {
        return readModel.orderForAdmin(tenantId, orderId);
    }

    public Optional<AdminDisputeDetail> adminDispute(long tenantId, PublicId orderId) {
        return readModel.adminDispute(tenantId, orderId);
    }

    public Optional<PhoneWindowView> phoneWindow(long tenantId, PublicId orderId) {
        return readModel.phoneWindow(tenantId, orderId);
    }

    public Optional<ErrandReceiptCodeService.ReceiptStatus> receiptStatus(long tenantId, PublicId orderId) {
        return readModel.receiptStatus(tenantId, orderId);
    }

    public ErrandUserProfile userProfile(long tenantId, PublicId userId) {
        return readModel.userProfile(tenantId, userId);
    }

    public CursorPage<ErrandOrder> listMine(ActiveTenant actor, ListErrands query) {
        return readModel.listMine(actor, query);
    }

    public CursorPage<ErrandOrder> openPool(ActiveTenant actor, String cursor, int limit) {
        return readModel.openPool(actor, cursor, limit);
    }

    /** 任务关键词搜索（用户侧）：委托读模型，谓词与租户隔离语义同接单广场。 */
    public CursorPage<ErrandOrder> searchVisibleTasks(ActiveTenant actor, String keyword, String cursor,
                                                       int limit) {
        return readModel.searchVisibleTasks(actor, keyword, cursor, limit);
    }

    public CursorPage<TimeoutTask> dueTimeouts(TimeoutKind kind, ScanQuery query) {
        return completion.dueTimeouts(kind, query);
    }

    public Optional<ErrandOrder> applyTimeout(TimeoutTask task, String traceId) {
        return completion.applyTimeout(task, traceId);
    }
}

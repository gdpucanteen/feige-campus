package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateAxes;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 跑腿订单聚合（V4 履约）。
 *
 * <p>骑手收益一律通过 {@link SettlementCommand} 投递给资金上下文入账，本聚合从不表达"骑手余额增加了"
 * 这类事实；能留下的只有结算意图（{@code settlementState}）与幂等键。这样"重复完成""补偿重放"
 * "管理员重复操作"最多产生同一条命令，不会产生第二笔钱。
 *
 * <p>V4 不变量：完成事实（{@link CompletionFact}）一经写入不可改写——手动/自动/管理员三种完成方式
 * 永久可区分，售后争议只增争议事实不改完成事实。履约策略（{@link ErrandFulfillmentPolicy}）在
 * 开单时冻结，历史订单不随后台配置变化。所有迁移都要求 {@code expectedState + expectVersion}
 * （条件 + version CAS），状态轴合法性只在 {@link #with} 一处收敛，转不转得过由
 * {@link ErrandFulfillmentTransitionPolicy} 的纯函数判定回答。
 */
public record ErrandOrder(
        PublicId orderId,
        long tenantId,
        String orderNo,
        PublicId publisherId,
        PublicId riderId,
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
        Funds funds,
        Status status,
        Fulfillment fulfillment,
        Timeline timeline,
        long version,
        PublicId pendingRefundTicket,
        ErrandSource source,
        /**
         * 卖家承担·平台垫付（V172）：这一趟跑腿费由平台先付给骑手，二手订单结算时从卖家净额里扣回。
         * 它与 {@link Funds#coveredBySource()} 是两件事：那个是"钱已经在来源单那张票的担保户里"，
         * 这个连钱都还没收过——没有任何人以本单名义付款，所以 payer/holding 为空，本单也不拥有退款权。
         */
        boolean sellerAdvance) implements StateAxes {

    public static final String AGGREGATE_TYPE = "errand_order";

    /**
     * 旧 21 参形态（来源事实之前）：直接发单的来源为 {@code null}，与历史行同形。
     * 保留它是为了让既有构造点不必逐个改签名——来源缺失本来就是"没有这个事实"。
     */
    public ErrandOrder(PublicId orderId, long tenantId, String orderNo, PublicId publisherId, PublicId riderId,
                       PublicId campusId, int requiredRiderTier, int distanceMeters, Instant serviceWindowStart,
                       Instant serviceWindowEnd, String pickUpPoint, String deliverToPoint, String itemType,
                       String itemDescription, Long itemValueMinor, Funds funds, Status status,
                       Fulfillment fulfillment, Timeline timeline, long version, PublicId pendingRefundTicket, boolean sellerAdvance) {
        this(orderId, tenantId, orderNo, publisherId, riderId, campusId, requiredRiderTier, distanceMeters,
                serviceWindowStart, serviceWindowEnd, pickUpPoint, deliverToPoint, itemType, itemDescription,
                itemValueMinor, funds, status, fulfillment, timeline, version, pendingRefundTicket, null, false);
    }

    /** 旧 22 参形态（V172 之前）：资金不是平台垫付的（本单自己收，或随来源单代收）。 */
    public ErrandOrder(PublicId orderId, long tenantId, String orderNo, PublicId publisherId, PublicId riderId,
                       PublicId campusId, int requiredRiderTier, int distanceMeters, Instant serviceWindowStart,
                       Instant serviceWindowEnd, String pickUpPoint, String deliverToPoint, String itemType,
                       String itemDescription, Long itemValueMinor, Funds funds, Status status,
                       Fulfillment fulfillment, Timeline timeline, long version, PublicId pendingRefundTicket,
                       ErrandSource source) {
        this(orderId, tenantId, orderNo, publisherId, riderId, campusId, requiredRiderTier, distanceMeters,
                serviceWindowStart, serviceWindowEnd, pickUpPoint, deliverToPoint, itemType, itemDescription,
                itemValueMinor, funds, status, fulfillment, timeline, version, pendingRefundTicket, source, false);
    }

    public ErrandOrder {
        orderId = Objects.requireNonNull(orderId, "orderId");
        orderNo = Invariant.requireText(orderNo, ErrorCode.VALIDATION_FAILED, "订单号不能为空");
        publisherId = Objects.requireNonNull(publisherId, "publisherId");
        campusId = Objects.requireNonNull(campusId, "campusId");
        pickUpPoint = Invariant.requireText(pickUpPoint, ErrorCode.VALIDATION_FAILED, "取货点不能为空");
        deliverToPoint = Invariant.requireText(deliverToPoint, ErrorCode.VALIDATION_FAILED, "送达点不能为空");
        // 物品事实：V74 前的历史单没有这三列（NULL = 没有这个事实，如实保留不编造）；
        // 新单的"物品类型必填"在 open() 以 spec 判定。价值声明允许 NULL（选填），但不得为负。
        funds = Objects.requireNonNull(funds, "funds");
        // 同一笔钱不可能既随商品款代收、又由平台垫付：前者钱已在担保户，后者钱还没收。
        Invariant.check(!(sellerAdvance && funds.coveredBySource()), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "同一笔跑腿费不可能既随商品款代收、又由平台垫付");
        status = Objects.requireNonNull(status, "status");
        fulfillment = Objects.requireNonNull(fulfillment, "fulfillment");
        timeline = Objects.requireNonNull(timeline, "timeline");
        serviceWindowStart = Objects.requireNonNull(serviceWindowStart, "serviceWindowStart");
        serviceWindowEnd = Objects.requireNonNull(serviceWindowEnd, "serviceWindowEnd");
        checkInvariants(tenantId, riderId, requiredRiderTier, distanceMeters, serviceWindowStart,
                serviceWindowEnd, funds, status, fulfillment, timeline, version, pendingRefundTicket, sellerAdvance);
    }

    /** 金额与账户事实：{@code riderEarning}/{@code riderDebitAmount} 一旦写下即为结算事实，不随政策变化。 */
    public record Funds(Money fee, Money paidAmount, Money refundedAmount, Money riderEarning,
                        Money riderDebitAmount, PublicId payerAccountId, PublicId holdingAccountId,
                        /**
                         * 合票代收事实（V171）：这笔跑腿费是随来源单（二手商品款）一次性收进平台担保持有的，
                         * 本单没有、也不该再发起第二次收款。退款归属因此不同——钱属于来源单那张票，
                         * 本单只登记"已收妥"，不单独退款（否则同一笔钱从担保池里退两次）。
                         */
                        boolean coveredBySource) {

        public Funds {
            fee = Objects.requireNonNull(fee, "fee");
            paidAmount = Objects.requireNonNull(paidAmount, "paidAmount");
            refundedAmount = Objects.requireNonNull(refundedAmount, "refundedAmount");
        }

        /** 旧 7 参形态（V171 之前）：钱是本单独立收的。 */
        public Funds(Money fee, Money paidAmount, Money refundedAmount, Money riderEarning,
                     Money riderDebitAmount, PublicId payerAccountId, PublicId holdingAccountId) {
            this(fee, paidAmount, refundedAmount, riderEarning, riderDebitAmount, payerAccountId, holdingAccountId,
                    false);
        }

        Funds withAmounts(Money nextPaid, Money nextRefunded, PublicId payer, PublicId holding) {
            return new Funds(fee, nextPaid, nextRefunded, riderEarning, riderDebitAmount, payer, holding,
                    coveredBySource);
        }

        /**
         * 只写金额、不写任何账户事实（平台垫付 V172 专用）：垫付没有任何一笔真实收款，
         * payer/holding 就该是"没有"，而不是调用方在实参位置写 {@code null, null}——
         * 后者会让静态分析把"故意没有"读成"可能漏填"，也让人读不出意图。
         */
        Funds withAmountsWithoutAccounts(Money nextPaid, Money nextRefunded) {
            return new Funds(fee, nextPaid, nextRefunded, riderEarning, riderDebitAmount, null, null,
                    coveredBySource);
        }

        /** 合票代收到账：金额、双方账户与"代收"事实一起写入，之后不可改回独立收款。 */
        Funds withCoverage(Money nextPaid, PublicId payer, PublicId holding) {
            return new Funds(fee, nextPaid, refundedAmount, riderEarning, riderDebitAmount, payer, holding, true);
        }

        Funds withEarning(Money earning) {
            return new Funds(fee, paidAmount, refundedAmount, earning, riderDebitAmount, payerAccountId,
                    holdingAccountId, coveredBySource);
        }

        Funds withDebit(Money debit) {
            return new Funds(fee, paidAmount, refundedAmount, riderEarning, debit, payerAccountId, holdingAccountId,
                    coveredBySource);
        }
    }

    /**
     * 来源事实（V154）：本单服务的是哪一笔"别的业务"（当前只有二手订单）。
     *
     * <p>它是**事实投影**，不是资金或状态轴：不参与支付、结算、履约迁移，也不改变二手订单的
     * 任何状态（跑腿送达 ≠ 二手自动确认收货——商品款仍按二手担保链路流转，两笔钱永不互相驱动）。
     * 它存在的三个理由：① 后台能把跑腿单与二手订单对上；② 同一来源只允许一张进行中的跑腿单；
     * ③ 来源交易的对手方不得承接本单（聚合入口拒绝，见 {@link #accept}）。
     *
     * @param kind             来源业务类型，当前只允许 {@link #SECONDHAND_ORDER}
     * @param sourceOrderId    来源业务单 ID（二手订单 ID）
     * @param counterpartyId   来源交易的对手方账号（二手订单里"不是发布人"的那一方）
     * @param pricingRevision  本趟费用采用的二手重量价目 revision；历史快照不可考时为 null
     */
    public record ErrandSource(String kind, PublicId sourceOrderId, PublicId counterpartyId,
                               Integer pricingRevision) {

        public ErrandSource(String kind, PublicId sourceOrderId, PublicId counterpartyId) {
            this(kind, sourceOrderId, counterpartyId, null);
        }

        public static final String SECONDHAND_ORDER = "SECONDHAND_ORDER";

        /** 当前支持的来源类型闭集：新增来源必须同时改数据库词表、契约枚举与本集合。 */
        private static final Set<String> KINDS = Set.of(SECONDHAND_ORDER);

        public ErrandSource {
            Invariant.check(kind != null && !kind.isBlank(), ErrorCode.VALIDATION_FAILED, "来源类型不能为空");
            Invariant.check(KINDS.contains(kind), ErrorCode.VALIDATION_FAILED, "不支持的来源类型: " + kind);
            sourceOrderId = Objects.requireNonNull(sourceOrderId, "sourceOrderId");
            counterpartyId = Objects.requireNonNull(counterpartyId, "counterpartyId");
            if (pricingRevision != null && pricingRevision < 0) {
                throw ErrorCode.VALIDATION_FAILED.of("二手跑腿价目 revision 不得为负数");
            }
        }
    }

    public record Status(ErrandOrderState orderState, PaymentState paymentState, SettlementState settlementState) {

        public Status {
            orderState = Objects.requireNonNull(orderState, "orderState");
            paymentState = Objects.requireNonNull(paymentState, "paymentState");
            settlementState = Objects.requireNonNull(settlementState, "settlementState");
        }
    }

    /**
     * V4 履约事实束：策略快照、完成事实、争议、自动完结门槛与风险、关闭原因。
     *
     * @param completion            完成事实；未完成为 null，写入后不可变
     * @param dispute               争议事实；无争议为 status=NONE 的空记录
     * @param autoCompleteDeadlineAt 送达时按快照计算的服务端截止时间；未送达为 null
     * @param blockReason           最近一次自动完结资格评估的阻断原因
     * @param risk                  风险等级（LOW 默认；豁免结果在快照里）
     * @param closeKind             关闭原因；仅 CANCELLED 非空
     */
    public record Fulfillment(
            ErrandFulfillmentPolicy policy,
            CompletionFact completion,
            Dispute dispute,
            Instant autoCompleteDeadlineAt,
            ErrandAutoCompletionBlockReason blockReason,
            ErrandRiskLevel risk,
            ErrandCloseKind closeKind) {

        public Fulfillment {
            policy = Objects.requireNonNull(policy, "policy");
            blockReason = blockReason == null ? ErrandAutoCompletionBlockReason.NONE : blockReason;
            risk = risk == null ? ErrandRiskLevel.LOW : risk;
            dispute = dispute == null ? Dispute.none() : dispute;
        }

        public static Fulfillment fresh(ErrandFulfillmentPolicy policy) {
            return new Fulfillment(policy, null, Dispute.none(), null,
                    ErrandAutoCompletionBlockReason.NONE, ErrandRiskLevel.LOW, null);
        }

        Fulfillment withCompletion(CompletionFact fact) {
            return new Fulfillment(policy, fact, dispute, autoCompleteDeadlineAt,
                    ErrandAutoCompletionBlockReason.NONE, risk, closeKind);
        }

        Fulfillment withDispute(Dispute next) {
            return new Fulfillment(policy, completion, next, autoCompleteDeadlineAt, blockReason, risk,
                    closeKind);
        }

        Fulfillment withDeadline(Instant deadline) {
            return new Fulfillment(policy, completion, dispute, deadline,
                    ErrandAutoCompletionBlockReason.NONE, risk, closeKind);
        }

        Fulfillment withBlockReason(ErrandAutoCompletionBlockReason reason) {
            return new Fulfillment(policy, completion, dispute, autoCompleteDeadlineAt, reason, risk,
                    closeKind);
        }

        Fulfillment withRisk(ErrandRiskLevel next) {
            return new Fulfillment(policy, completion, dispute, autoCompleteDeadlineAt, blockReason, next,
                    closeKind);
        }

        Fulfillment withCloseKind(ErrandCloseKind kind) {
            return new Fulfillment(policy, completion, dispute, autoCompleteDeadlineAt, blockReason, risk,
                    kind);
        }
    }

    /**
     * 完成事实：一个订单只有一条；写入后不改写。
     *
     * @param operatorKind   操作者类型（RIDER/SYSTEM/ADMIN，词表与 ActorKind 一致）
     * @param evidenceSummary 前置证据摘要（阶段证据计数/定位状态），不含敏感原文
     * @param jobId          自动完结 job 标识（仅 SYSTEM_AUTO_CONFIRM）
     * @param backfilled     V37 存量迁移回填标记（原始方式不可考时 true，供后台队列核查）
     */
    public record CompletionFact(ErrandCompletionMethod method, PublicId operatorId, String operatorKind,
                                 Instant at, long orderVersion, String evidenceSummary, String jobId,
                                 boolean backfilled) {

        public CompletionFact {
            method = Objects.requireNonNull(method, "method");
            operatorId = Objects.requireNonNull(operatorId, "operatorId");
            operatorKind = Invariant.requireText(operatorKind, ErrorCode.VALIDATION_FAILED,
                    "完成事实缺少操作者类型");
            at = Objects.requireNonNull(at, "at");
        }
    }

    /** 用户异议/售后争议事实。 */
    public record Dispute(ErrandDisputeStatus status, String category, String description,
                          PublicId openedBy, Instant openedAt, Instant resolvedAt, String resolution) {

        public Dispute {
            status = status == null ? ErrandDisputeStatus.NONE : status;
        }

        public static Dispute none() {
            return new Dispute(ErrandDisputeStatus.NONE, null, null, null, null, null, null);
        }

        Dispute resolved(String resolutionNote, Instant at) {
            return new Dispute(ErrandDisputeStatus.RESOLVED, category, description, openedBy, openedAt, at,
                    resolutionNote);
        }

        Dispute rejected(String resolutionNote, Instant at) {
            return new Dispute(ErrandDisputeStatus.REJECTED, category, description, openedBy, openedAt, at,
                    resolutionNote);
        }
    }

    public record Timeline(Instant createdAt, Instant paidAt, Instant acceptedAt, Instant pickedUpAt,
                           Instant deliveredAt, Instant completedAt, Instant cancelledAt) {
    }

    public record NewErrandOrder(
            PublicId orderId,
            long tenantId,
            String orderNo,
            PublicId publisherId,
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
            ErrandFulfillmentPolicy policy,
            Instant createdAt,
            ErrandSource source) {

        /** 旧 17 参形态：来源缺省 {@code null}（直接发单）。 */
        public NewErrandOrder(PublicId orderId, long tenantId, String orderNo, PublicId publisherId,
                              PublicId campusId, int requiredRiderTier, int distanceMeters,
                              Instant serviceWindowStart, Instant serviceWindowEnd, String pickUpPoint,
                              String deliverToPoint, String itemType, String itemDescription,
                              Long itemValueMinor, Money fee, ErrandFulfillmentPolicy policy, Instant createdAt) {
            this(orderId, tenantId, orderNo, publisherId, campusId, requiredRiderTier, distanceMeters,
                    serviceWindowStart, serviceWindowEnd, pickUpPoint, deliverToPoint, itemType, itemDescription,
                    itemValueMinor, fee, policy, createdAt, null);
        }
    }

    public record PaymentConfirmation(PublicId paymentId, Money paidAmount, PublicId payerAccountId,
                                      PublicId holdingAccountId, Instant at) {

        public PaymentConfirmation {
            paymentId = Objects.requireNonNull(paymentId, "paymentId");
            paidAmount = Objects.requireNonNull(paidAmount, "paidAmount");
            payerAccountId = Objects.requireNonNull(payerAccountId, "payerAccountId");
            holdingAccountId = Objects.requireNonNull(holdingAccountId, "holdingAccountId");
            at = Objects.requireNonNull(at, "at");
        }
    }

    public record RiderAcceptance(PublicId riderId, Instant at) {

        public RiderAcceptance {
            riderId = Objects.requireNonNull(riderId, "riderId");
            at = Objects.requireNonNull(at, "at");
        }
    }

    /**
     * 定位同意 + 首次有效点事实：由定位服务在事务内校验坐标后传入；
     * 没有首点的同意不足以接单（强制定位是接单前置门槛）。
     */
    public record LocationConsent(int consentVersion, String consentTextVersion, Instant consentedAt,
                                  double latitude, double longitude, int accuracyMeters, Instant capturedAt) {

        public LocationConsent {
            Invariant.check(consentVersion >= 1, ErrorCode.VALIDATION_FAILED, "定位同意版本非法");
            Invariant.requireText(consentTextVersion, ErrorCode.VALIDATION_FAILED, "定位同意文本版本不能为空");
            consentedAt = Objects.requireNonNull(consentedAt, "consentedAt");
            capturedAt = Objects.requireNonNull(capturedAt, "capturedAt");
        }
    }

    /** 取货/送达凭证：照片本体留在媒体与证据上下文，这里只保存摘要引用，防止凭证被当事件顺带删除。 */
    public record DeliveryProof(String evidenceReference, String note, Instant at) {

        public DeliveryProof {
            evidenceReference = Invariant.requireText(evidenceReference, ErrorCode.VALIDATION_FAILED,
                    "取货/送达必须登记凭证引用");
            at = Objects.requireNonNull(at, "at");
        }
    }

    public record RefundTicket(PublicId ticketId, Money amount, String reason) {

        public RefundTicket {
            ticketId = Objects.requireNonNull(ticketId, "ticketId");
            amount = Objects.requireNonNull(amount, "amount");
            reason = Invariant.requireText(reason, ErrorCode.VALIDATION_FAILED, "退款必须写明原因");
        }
    }

    // ------------------------------------------------------------------ 工厂与查询

    public static ErrandOrder open(NewErrandOrder spec) {
        Invariant.check(spec.tenantId() > 0, ErrorCode.TENANT_CONTEXT_MISSING, "开单缺少服务端签发的租户");
        Invariant.check(Money.CNY.equals(spec.fee().currency()), ErrorCode.VALIDATION_FAILED,
                "V2 跑腿费当前只支持 CNY，收到币种 " + spec.fee().currency());
        Invariant.check(spec.fee().isPositive(), ErrorCode.VALIDATION_FAILED, "跑腿费必须为正，0 元跑腿不在担保交易范围内");
        Invariant.check(spec.distanceMeters() >= 0, ErrorCode.VALIDATION_FAILED,
                "配送距离非法: " + spec.distanceMeters());
        Invariant.check(spec.requiredRiderTier() >= 1, ErrorCode.VALIDATION_FAILED,
                "骑手资质等级下限非法: " + spec.requiredRiderTier());
        Invariant.check(!spec.serviceWindowEnd().isBefore(spec.serviceWindowStart()), ErrorCode.VALIDATION_FAILED,
                "服务时段结束早于开始");
        // 物品事实（V74）：新单必须声明物品类型；价值声明选填但不得为负/超平台上限（平台不提供保价）。
        // 校级上限（V147，缺省 ¥5000）是下单时读本校发布配置的闸门，在应用层判。
        Invariant.requireText(spec.itemType(), ErrorCode.VALIDATION_FAILED, "请选择物品类型");
        Invariant.check(spec.itemValueMinor() == null || spec.itemValueMinor() >= 0,
                ErrorCode.VALIDATION_FAILED, "物品价值声明不得为负");
        Invariant.check(spec.itemValueMinor() == null
                        || spec.itemValueMinor() <= ErrandOperationSettings.ITEM_VALUE_PLATFORM_MAX_MINOR,
                ErrorCode.VALIDATION_FAILED, "价值声明超过平台上限（贵重物品请勿委托配送）");
        Objects.requireNonNull(spec.policy(), "policy：开单必须冻结履约策略快照");
        return new ErrandOrder(spec.orderId(), spec.tenantId(), spec.orderNo(), spec.publisherId(), null,
                spec.campusId(), spec.requiredRiderTier(), spec.distanceMeters(), spec.serviceWindowStart(),
                spec.serviceWindowEnd(), spec.pickUpPoint(), spec.deliverToPoint(),
                spec.itemType().trim(), trimmedOrNull(spec.itemDescription()), spec.itemValueMinor(),
                new Funds(spec.fee(), Money.ZERO_CNY, Money.ZERO_CNY, null, null, null, null),
                new Status(ErrandOrderState.UNPAID, PaymentState.UNPAID, SettlementState.NOT_SETTLED),
                Fulfillment.fresh(spec.policy()),
                new Timeline(spec.createdAt(), null, null, null, null, null, null), 1L, null,
                spec.source());
    }

    public ErrandOrderState orderState() {
        return status.orderState();
    }

    /** 选填自由文本的归一：空白折叠成 {@code null}（空串与"没填"必须是同一种状态）。 */
    private static String trimmedOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public PaymentState paymentState() {
        return status.paymentState();
    }

    /** 这笔跑腿费是否随来源单一次性代收（V171，见 {@link Funds#coveredBySource()}）。 */
    public boolean coveredBySource() {
        return funds.coveredBySource();
    }

    public SettlementState settlementState() {
        return status.settlementState();
    }

    public ErrandFulfillmentPolicy policy() {
        return fulfillment.policy();
    }

    public CompletionFact completion() {
        return fulfillment.completion();
    }

    public Dispute dispute() {
        return fulfillment.dispute();
    }

    public Instant autoCompleteDeadlineAt() {
        return fulfillment.autoCompleteDeadlineAt();
    }

    public ErrandAutoCompletionBlockReason blockReason() {
        return fulfillment.blockReason();
    }

    public ErrandRiskLevel riskLevel() {
        return fulfillment.risk();
    }

    public ErrandCloseKind closeKind() {
        return fulfillment.closeKind();
    }

    public Money fee() {
        return funds.fee();
    }

    public Money paidAmount() {
        return funds.paidAmount();
    }

    public Money refundedAmount() {
        return funds.refundedAmount();
    }

    public Money riderEarning() {
        return funds.riderEarning();
    }

    public Money riderDebitAmount() {
        return funds.riderDebitAmount();
    }

    public Instant createdAt() {
        return timeline.createdAt();
    }

    public Instant paidAt() {
        return timeline.paidAt();
    }

    public Instant acceptedAt() {
        return timeline.acceptedAt();
    }

    public Instant completedAt() {
        return timeline.completedAt();
    }

    public Instant pickedUpAt() {
        return timeline.pickedUpAt();
    }

    public Instant deliveredAt() {
        return timeline.deliveredAt();
    }

    public Instant cancelledAt() {
        return timeline.cancelledAt();
    }

    public boolean terminal() {
        return orderState().terminal();
    }

    public Money refundable() {
        return funds.paidAmount().subtract(funds.refundedAmount());
    }

    /** 骑手收益幂等键：同一订单同一类型只允许成功一次，格式在主文档里固定为 {@code <orderId>:RIDER_EARNING}。 */
    public String riderEarningEventId() {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.RIDER_EARNING.idempotencySuffix();
    }

    public String riderCompensationEventId() {
        return orderId.value() + ":RIDER_COMPENSATION";
    }

    public String riderDebitEventId() {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.RIDER_DEBIT.idempotencySuffix();
    }

    public String refundEventId(PublicId ticketId) {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.ESCROW_REFUND.idempotencySuffix()
                + ":" + ticketId.value();
    }

    /** 接单截止（V147 起取本单快照）：付款时刻 + 接单窗口。未付款为 null。 */
    public Instant acceptanceDeadline() {
        return timeline.paidAt() == null ? null : timeline.paidAt().plus(fulfillment.policy().acceptWindow());
    }

    /**
     * 取货义务截止（P1-15；V147 起取本单快照）：接单时刻 + 取货窗口。未接单为 null——没有接单事实
     * 就不存在取货义务，把 null 当"已到期"会让全部待接单订单在下一轮扫描被判违约。
     */
    public Instant pickupDeadline() {
        return timeline.acceptedAt() == null ? null : timeline.acceptedAt().plus(fulfillment.policy().pickupWindow());
    }

    /** 送达义务截止（P1-15；V147 起取本单快照）：取货时刻 + 送达窗口。未取货为 null（同上，缺席 ≠ 到期）。 */
    public Instant deliveryDeadline() {
        return timeline.pickedUpAt() == null ? null
                : timeline.pickedUpAt().plus(fulfillment.policy().deliveryWindow());
    }

    /** 售后期截止：完成时刻 + 快照天数（无售后期为 null）。 */
    public Instant postSaleDeadline() {
        if (timeline.completedAt() == null || fulfillment.policy().postSaleWindowDays() <= 0) {
            return null;
        }
        return timeline.completedAt().plusSeconds(fulfillment.policy().postSaleWindowDays() * 86400L);
    }

    /**
     * 骑手收益命令。金额与幂等键都取自订单上已固化的事实，因此进程在投递前后崩溃都可原样重放，
     * 资金上下文以 {@code businessEventId} 唯一索引保证只有一笔入账。
     */
    public Money earningForSettlement() {
        Invariant.check(settlementState() != SettlementState.NOT_SETTLED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "订单尚未进入结算流程");
        // 出账咽喉（与 refundCommand 同一条规则）：退款在途或已经退过，这笔担保资金就不再欠骑手——
        // 共用池里同一笔钱不能既退用户又放款。扫描侧已按同一谓词跳过，这里兜底，防止新调用点绕过。
        Invariant.check(paymentState() != PaymentState.REFUND_REQUESTED && !paymentState().refunded(),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "订单已有退款在途或已退款（payment=" + paymentState() + "），不得生成骑手收益命令");
        return Invariant.requireNonNull(funds.riderEarning(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "订单未固化骑手收益金额");
    }

    public SettlementCommand earningCommand(PublicId riderAccountId, Instant at, String traceId) {
        Money earning = earningForSettlement();
        return new SettlementCommand(riderEarningEventId(), SettlementCommand.SettlementKind.RIDER_EARNING,
                orderId, AGGREGATE_TYPE, tenantId, null,
                Invariant.requireNonNull(riderAccountId, ErrorCode.RESOURCE_NOT_FOUND, "骑手结算账户不存在"),
                earning, at, traceId);
    }

    public SettlementCommand debitCommand(PublicId riderAccountId, Instant at, String traceId) {
        Money penalty = Invariant.requireNonNull(funds.riderDebitAmount(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "订单未登记骑手违约扣款");
        return new SettlementCommand(riderDebitEventId(), SettlementCommand.SettlementKind.RIDER_DEBIT,
                orderId, AGGREGATE_TYPE, tenantId,
                Invariant.requireNonNull(riderAccountId, ErrorCode.RESOURCE_NOT_FOUND, "骑手结算账户不存在"),
                funds.holdingAccountId(), penalty, at, traceId);
    }

    public SettlementCommand refundCommand(PublicId ticketId, Money approvedAmount, Instant at, String traceId) {
        requireNotCoveredBySource("退款");
        // 出账咽喉（与二手 SecondhandOrder#escrowRefundCommand 同一条规则）：命令只认聚合登记的那张工单。
        Invariant.check(ticketId != null && ticketId.equals(pendingRefundTicket),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款命令 " + ticketId + " 与本单登记在途的退款 " + pendingRefundTicket + " 不是同一笔");
        Invariant.check(approvedAmount != null && approvedAmount.isPositive(), ErrorCode.VALIDATION_FAILED,
                "退款命令金额非法: " + approvedAmount);
        Invariant.check(!approvedAmount.isGreaterThan(refundable()), ErrorCode.REFUND_EXCEEDS_PAID,
                "退款命令金额 " + approvedAmount + " 超过可退余额 " + refundable());
        return new SettlementCommand(refundEventId(ticketId),
                SettlementCommand.SettlementKind.ESCROW_REFUND, orderId, AGGREGATE_TYPE, tenantId,
                Invariant.requireNonNull(funds.holdingAccountId(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "订单无担保持有账户"),
                Invariant.requireNonNull(funds.payerAccountId(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "订单无原付款账户"),
                approvedAmount, at, traceId);
    }

    // ------------------------------------------------------------------ 状态迁移

    public ErrandOrder confirmPayment(ErrandOrder.PaymentConfirmation confirmation, Supervision channel,
                                      ErrandOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(channel, "channel");
        requireConditional(expectedState, expectVersion, ErrandOrderState.PAID, "支付到账");
        Invariant.check(!paymentState().capturesFunds(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "重复支付回执：资金已确认到账");
        Invariant.check(confirmation.paidAmount().equals(funds.fee()), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "渠道实付 " + confirmation.paidAmount() + " 与订单应付 " + funds.fee() + " 不一致");
        return with(ErrandOrderState.PAID, PaymentState.PAID, settlementState(),
                funds.withAmounts(confirmation.paidAmount(), refundedAmount(), confirmation.payerAccountId(),
                        confirmation.holdingAccountId()),
                fulfillment, riderId, confirmation.at());
    }

    /**
     * 合票代收到账（V171）：买家承担运费时，跑腿费已经随商品款一次性收进了平台担保持有账户，
     * 本单不再走渠道收款——但"这笔钱在、归本单履约"仍必须是一个登记过的事实，
     * 否则 {@link #accept} 永远放不出手、骑手永远抢不到这一单。
     *
     * <p>三条闸门：① 必须有二手来源（直接发单的钱只能自己收）；② 金额必须与本单应收完全一致
     * （多收少收都是来源单那张票的事实错误，不能让跑腿单替它背）；③ 不得重复登记。
     * 写入的 payer/holding 是**来源单**的付款账户与担保持有账户——钱确实在那里面。
     */
    public ErrandOrder collectWithSource(Money collected, PublicId payerAccountId, PublicId holdingAccountId,
                                         Supervision channel, ErrandOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(channel, "channel");
        requireConditional(expectedState, expectVersion, ErrandOrderState.PAID, "合票代收到账");
        Invariant.check(source != null && ErrandSource.SECONDHAND_ORDER.equals(source.kind()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "本单没有二手来源，跑腿费只能由本单自己收");
        Invariant.check(!paymentState().fundsArrived(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "重复到账：本单资金已确认（当前 " + paymentState() + "）");
        Invariant.check(collected != null && collected.equals(funds.fee()),
                ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "合票代收 " + collected + " 与本单应收 " + funds.fee() + " 不一致");
        Invariant.check(payerAccountId != null && holdingAccountId != null,
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "合票代收必须带上来源单的付款账户与担保持有账户");
        // 非空收窄落在局部变量上：交给 Funds 的实参"一定不是 null"由 requireNonNull 证明，
        // 而不是只靠上面的 check 让静态分析看不见（SpotBugs NP_NULL_PARAM_DEREF）。错误码与上面完全一致。
        Money collectedAmount = Invariant.requireNonNull(collected, ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "合票代收金额不能为空");
        PublicId payer = Invariant.requireNonNull(payerAccountId, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "合票代收必须带上来源单的付款账户");
        PublicId holding = Invariant.requireNonNull(holdingAccountId, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "合票代收必须带上来源单的担保持有账户");
        return with(ErrandOrderState.PAID, PaymentState.PAID, settlementState(),
                funds.withCoverage(collectedAmount, payer, holding),
                fulfillment, riderId, channel.at());
    }

    /**
     * 卖家承担·平台垫付（V172）：卖家选「包邮（我承担）」时，没人向买家收过这笔运费，
     * 但骑手不能被"没人付钱"挡在门外——平台先垫，钱从校级担保池出给骑手，
     * 二手订单结算时再从卖家净额扣回（见 `SecondhandOrderService#release`）。
     *
     * <p>三条闸门：① 必须有二手来源；② 垫付金额必须等于本单应收；③ 不得重复登记。
     * 刻意<b>不写</b> payer/holding——这里没有任何一笔真实收款，写上去就是伪造资金事实；
     * 也正因如此，{@link #refundCommand} 对本单永远拒绝。
     */
    public ErrandOrder advanceForSeller(Money advance, Supervision channel, ErrandOrderState expectedState,
                                        long expectVersion) {
        Objects.requireNonNull(channel, "channel");
        requireConditional(expectedState, expectVersion, ErrandOrderState.PAID, "卖家承担·平台垫付");
        Invariant.check(source != null && ErrandSource.SECONDHAND_ORDER.equals(source.kind()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "本单没有二手来源，垫付只发生在二手来源单上");
        Invariant.check(!paymentState().fundsArrived(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "重复到账：本单资金已确认（当前 " + paymentState() + "）");
        Invariant.check(advance != null && advance.equals(funds.fee()),
                ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "垫付金额 " + advance + " 与本单应收 " + funds.fee() + " 不一致");
        // 垫付金额非空收窄（错误码与上方 check 一致）；账户事实走 withAmountsWithoutAccounts——
        // 这里没有任何一笔真实收款，写 null 是"没有这个事实"，不是"漏填"。
        Money advanceAmount = Invariant.requireNonNull(advance, ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "垫付金额不能为空");
        return with(ErrandOrderState.PAID, PaymentState.PAID, settlementState(),
                funds.withAmountsWithoutAccounts(advanceAmount, refundedAmount()),
                fulfillment, riderId, channel.at(), pendingRefundTicket, true);
    }

    /**
     * 抢单：只有"尚无人接单"且版本未变才能成功，并发下由条件更新保证唯一胜出者。
     * 资质凭证（校园/时段/距离/等级/账号可用性）在此复核，不接受调用方口头声明；
     * 定位同意与首次有效点是接单前置门槛——没有有效首点的同意不足以进入履约（V4 强制定位）。
     */
    public ErrandOrder accept(RiderAcceptance acceptance, RiderEligibility eligibility,
                              ErrandOrder.LocationConsent consent, Supervision actor,
                              ErrandOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(acceptance, "acceptance");
        Invariant.check(eligibility != null, ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "缺少骑手资质核验结果");
        Invariant.check(consent != null, ErrorCode.ERRAND_LOCATION_CONSENT_REQUIRED,
                "接单前必须同意定位采集");
        Invariant.check(!acceptance.at().isBefore(consent.consentedAt()),
                ErrorCode.ERRAND_LOCATION_CONSENT_REQUIRED, "定位同意时刻晚于接单时刻");
        Invariant.check(consent.capturedAt() != null, ErrorCode.ERRAND_LOCATION_FIRST_POINT_REQUIRED,
                "接单必须携带首次有效定位");
        // 自买自送拦截（V4 反作弊第一不变量）：接单人 = 发布人的订单是同一账号左右手刷单，
        // 会凭空制造"完成 + 收益"事实，必须在聚合入口拒绝，而不是留给风控事后追认。
        Invariant.check(!acceptance.riderId().equals(publisherId), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "不能承接自己发布的跑腿订单");
        // 来源联动拦截（V154）：二手交易的两方之一发起的配送单，另一方不得承接——
        // 这等于"自己把自己的东西搬一遍再收一次钱"，与自买自送同属凭空制造完成与收益事实。
        Invariant.check(source == null || !acceptance.riderId().equals(source.counterpartyId()),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "不能承接自己这笔交易产生的跑腿订单");
        if (riderId != null || orderState() != ErrandOrderState.PAID) {
            throw ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已派给骑手或被其他骑手抢先接单");
        }
        requireConditional(expectedState, expectVersion, ErrandOrderState.ACCEPTED, "骑手接单");
        Invariant.check(paymentState() == PaymentState.PAID, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "未支付订单不可接单");
        authorizeRiderEligibility(acceptance.riderId(), eligibility, acceptance.at(), actor);
        return with(ErrandOrderState.ACCEPTED, paymentState(), settlementState(), funds, fulfillment,
                acceptance.riderId(), acceptance.at());
    }

    public ErrandOrder markPickedUp(DeliveryProof proof, Supervision actor, ErrandOrderState expectedState,
                                    long expectVersion) {
        Objects.requireNonNull(proof, "proof");
        requireConditional(expectedState, expectVersion, ErrandOrderState.PICKED_UP, "取货");
        authorizeRider(actor, "取货");
        return with(ErrandOrderState.PICKED_UP, paymentState(), settlementState(), funds, fulfillment,
                riderId, proof.at());
    }

    /**
     * 骑手中转交接（6.1）：双方在 {@code errand_handoff} 上确认后，把订单换到承接骑手名下。
     * 只允许在 ACCEPTED/PICKED_UP 两个阶段交接——送达之后骑手事实已进入完成/争议链路，换人不重放；
     * 不能交给发布者本人（与接单同一条反作弊不变量），也不能"交接给自己"。
     *
     * <p>授权口径：聚合层面要求执行者必须是管理员或系统执行者——发起（原骑手）与承接（新骑手）
     * 的当事人资格由应用服务在交接行上校验，聚合只在双方事实齐备后落子，避免"任何持身份者
     * 都能改写履约人"。{@code timeline.acceptedAt} 保留原值：接单时刻是发布者等待的事实，
     * 不因换人而重置。版本 +1，旧骑手失权由"rider_id 不再是 from_rider"自然成立。
     */
    public ErrandOrder transferTo(PublicId newRiderId, Supervision actor, ErrandOrderState expectedState,
                                  long expectVersion) {
        Objects.requireNonNull(newRiderId, "newRiderId");
        Objects.requireNonNull(actor, "actor");
        Invariant.check(orderState() == ErrandOrderState.ACCEPTED || orderState() == ErrandOrderState.PICKED_UP,
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "只有已接单/已取货的订单可以中转交接（当前 " + orderState() + "）");
        Invariant.check(!newRiderId.equals(publisherId), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "不能把订单中转给发布者本人");
        Invariant.check(source == null || !newRiderId.equals(source.counterpartyId()),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "不能把来源交易对手方中转为履约骑手");
        Invariant.check(!newRiderId.equals(riderId), ErrorCode.VALIDATION_FAILED, "中转交接的目标必须是另一位骑手");
        Invariant.check(actor.executedByAdmin(), ErrorCode.ACCESS_DENIED,
                "骑手中转交接只能由管理员或系统执行者落账（当事人资格由交接行校验）");
        requireConditional(expectedState, expectVersion, orderState(), "骑手中转交接");
        return with(orderState(), paymentState(), settlementState(), funds, fulfillment, newRiderId, actor.at());
    }

    /**
     * 骑手放弃接单（P2-31）：把订单放回接单广场，发布者不必重新下单与付款。
     *
     * <p><b>为什么需要这条边</b>：此前 {@code ACCEPTED} 对骑手是单向的——误接之后既不能取消
     * （{@code USER_CANCEL}/{@code ADMIN_CANCEL} 都不是骑手能走的），也不能由自己发起违约回退
     * （违约只能由管理员/系统落账），于是"接错单"这件事在系统里没有出口：订单被冻结在
     * {@code ACCEPTED}，骑手的当日配额被永久吃掉，发布者只能等超时（而四类超时都不覆盖这个态）。
     *
     * <p><b>只开在 {@code ACCEPTED}</b>：{@code PICKED_UP} 之后货物已在骑手手上，放回池子会让
     * 同一单被两位骑手同时持有（新骑手去取一件已被取走的货），那一程只能走中转交接或违约回退。
     *
     * <p><b>只允许骑手本人</b>：管理员有取消与违约回退两条更重的通道（带退款/扣款与审批引用），
     * 让管理员走"放回池子"会绕开那两条通道的资金语义。系统执行者同理——超时类回退必须走
     * {@link #expire} / {@link #declareRiderDefault}，那两处才会退款。
     *
     * <p>{@code timeline.acceptedAt} 保留原值（与 {@link #transferTo} 同口径：接单时刻是发布者
     * 等待过的事实，不因骑手离开而抹掉），{@code riderId} 置空即订单重新可见。当日配额随之释放——
     * 配额约束的是"今天要跑多少单"，骑手已不再承担这一单，占着配额只会让误接者一整天没法工作，
     * 而误接正是本动作要修的场景；刷单型滥用由审计行（{@code errand.released}）与后续信用面处理。
     */
    public ErrandOrder releaseByRider(Supervision actor, ErrandOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(actor, "actor");
        Invariant.check(orderState() == ErrandOrderState.ACCEPTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "只有已接单、尚未取货的订单可以放弃（当前 " + orderState() + "）；已取货请走中转交接");
        Invariant.check(riderId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "无骑手接单，不存在放弃方");
        Invariant.check(actor.operatorId().equals(riderId), ErrorCode.ACCESS_DENIED,
                "放弃接单只能由接单骑手本人执行（管理员请走取消或违约回退）");
        requireConditional(expectedState, expectVersion, ErrandOrderState.PAID, "骑手放弃接单");
        return with(ErrandOrderState.PAID, paymentState(), settlementState(), funds, fulfillment, null,
                actor.at());
    }

    /**
     * 送达：进入待确认，按快照计算自动完结截止时间。
     * 证据策略已在应用服务按快照核验；这里固化"待确认 + 截止时间"事实。
     */
    public ErrandOrder markDelivered(DeliveryProof proof, Supervision actor, ErrandOrderState expectedState,
                                     long expectVersion) {
        Objects.requireNonNull(proof, "proof");
        requireConditional(expectedState, expectVersion, ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                "送达");
        authorizeRider(actor, "送达");
        Instant deadline = proof.at().plusSeconds(fulfillment.policy().autoCompleteHours() * 3600L);
        return with(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, paymentState(), settlementState(),
                funds, fulfillment.withDeadline(deadline), riderId, proof.at());
    }

    /**
     * 骑手收货码完成：{@code verified=true} 由收货码服务的 constant-time 比对给出，
     * 聚合不接触原码。完成事实在本方法内写入，方法不可再改。
     */
    public ErrandOrder completeByReceiptCode(Supervision actor, boolean verified, Money netEarning,
                                             String evidenceSummary, ErrandOrderState expectedState,
                                             long expectVersion) {
        requireConditional(expectedState, expectVersion,
                ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, "收货码完成");
        authorizeRider(actor, "收货码完成");
        ErrandFulfillmentTransitionPolicy.TransitionDecision decision = ErrandFulfillmentTransitionPolicy
                .evaluate(ErrandFulfillmentTransitionPolicy.TransitionContext.builder()
                        .from(orderState()).to(ErrandCompletionMethod.RIDER_RECEIPT_CODE.completionState())
                        .actor(ErrandFulfillmentTransitionPolicy.ActorKind.RIDER)
                        .intendedMethod(ErrandCompletionMethod.RIDER_RECEIPT_CODE)
                        .receiptCodeVerified(verified)
                        .disputeOpen(fulfillment.dispute().status().open())
                        .riskLevel(fulfillment.risk())
                        .serverNow(actor.at())
                        .build());
        Invariant.check(decision.allowed(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "收货码完成被拒绝: " + decision.reasonCode());
        return finishCompletion(decision.completionMethod(), actor, "RIDER", netEarning, evidenceSummary,
                null, false);
    }

    /** 系统自动完结：资格判定上下文由应用服务按当前事实构建，策略裁决后写不可变完成事实。 */
    public ErrandOrder completeBySystem(Supervision system, String jobId, String evaluationSummary,
                                        Money netEarning, boolean deadlineDue, boolean disputeOpen,
                                        boolean evidenceSatisfied, boolean locationHealthy,
                                        boolean refundInFlight, ErrandOrderState expectedState,
                                        long expectVersion) {
        requireConditional(expectedState, expectVersion,
                ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, "自动完结");
        Invariant.check(system.executedByAdmin(), ErrorCode.ACCESS_DENIED, "自动完结只能由系统执行者触发");
        ErrandFulfillmentTransitionPolicy.TransitionDecision decision = ErrandFulfillmentTransitionPolicy
                .evaluate(ErrandFulfillmentTransitionPolicy.TransitionContext.builder()
                        .from(orderState()).to(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM.completionState())
                        .actor(ErrandFulfillmentTransitionPolicy.ActorKind.SYSTEM)
                        .intendedMethod(ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM)
                        .deadlineDue(deadlineDue)
                        .disputeOpen(disputeOpen)
                        .evidenceSatisfied(evidenceSatisfied)
                        .locationHealthy(locationHealthy)
                        .refundInFlight(refundInFlight)
                        .riskLevel(fulfillment.risk())
                        .riskExempt(fulfillment.policy().riskExempt())
                        .serverNow(system.at())
                        .build());
        Invariant.check(decision.allowed(), ErrorCode.ERRAND_AUTO_COMPLETION_BLOCKED,
                "自动完结被阻断: " + decision.reasonCode());
        return finishCompletion(decision.completionMethod(), system, "SYSTEM", netEarning,
                evaluationSummary, jobId, false);
    }

    /** 管理员人工完结：capability 校验在应用服务；原因与审批引用由 {@link Supervision} 强制。 */
    public ErrandOrder completeByAdmin(Supervision admin, boolean capabilityOk, Money netEarning,
                                       String evidenceSummary, ErrandOrderState expectedState,
                                       long expectVersion) {
        requireConditional(expectedState, expectVersion,
                ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, "管理员人工完结");
        Invariant.check(admin.executedByAdmin(), ErrorCode.ACCESS_DENIED, "人工完结只能由管理员执行");
        ErrandFulfillmentTransitionPolicy.TransitionDecision decision = ErrandFulfillmentTransitionPolicy
                .evaluate(ErrandFulfillmentTransitionPolicy.TransitionContext.builder()
                        .from(orderState()).to(ErrandCompletionMethod.ADMIN_MANUAL.completionState())
                        .actor(ErrandFulfillmentTransitionPolicy.ActorKind.ADMIN)
                        .intendedMethod(ErrandCompletionMethod.ADMIN_MANUAL)
                        .adminCapabilityOk(capabilityOk)
                        .adminReason(admin.reason())
                        .disputeOpen(fulfillment.dispute().status().open())
                        .riskLevel(fulfillment.risk())
                        .serverNow(admin.at())
                        .build());
        Invariant.check(decision.allowed(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "人工完结被拒绝: " + decision.reasonCode());
        return finishCompletion(decision.completionMethod(), admin, "ADMIN", netEarning, evidenceSummary,
                null, false);
    }

    private ErrandOrder finishCompletion(ErrandCompletionMethod method, Supervision actor, String operatorKind,
                                         Money netEarning, String evidenceSummary, String jobId,
                                         boolean backfilled) {
        Invariant.check(paymentState() == PaymentState.PAID, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "未支付订单不能完成");
        Invariant.check(riderId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "无骑手履约，不能结算收益");
        Invariant.check(netEarning != null && netEarning.isPositive(), ErrorCode.VALIDATION_FAILED,
                "骑手收益金额非法: " + netEarning);
        Invariant.check(!netEarning.isGreaterThan(funds.fee()), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "骑手收益 " + netEarning + " 超过订单金额 " + funds.fee());
        Invariant.check(settlementState().canMoveTo(SettlementState.SETTLEMENT_REQUESTED),
                ErrorCode.SETTLEMENT_ALREADY_DONE, "结算态 " + settlementState() + " 不可再次发起");
        Invariant.check(fulfillment.completion() == null, ErrorCode.TRADE_ALREADY_COMPLETED,
                "完成事实已存在，不可重复完成");
        CompletionFact fact = new CompletionFact(method, actor.operatorId(), operatorKind, actor.at(),
                version + 1, evidenceSummary, jobId, backfilled);
        return with(method.completionState(), paymentState(), SettlementState.SETTLEMENT_REQUESTED,
                funds.withEarning(netEarning), fulfillment.withCompletion(fact), riderId, actor.at());
    }

    /**
     * 用户异议（送达待确认期间）：立即阻断自动完结；一次打开，重复提交幂等返回当前状态。
     */
    public ErrandOrder openDispute(String category, String description, Supervision actor,
                                   ErrandOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, ErrandOrderState.DISPUTED, "用户异议");
        Invariant.check(actor.operatorId().equals(publisherId), ErrorCode.ACCESS_DENIED,
                "只有下单用户可以提出异议");
        Invariant.check(fulfillment.dispute().status() != ErrandDisputeStatus.OPEN,
                ErrorCode.ERRAND_DISPUTE_ALREADY_OPEN, "异议已打开，请等待裁决");
        // 同一单同一类争议在 errand_dispute 上只有一行（uk_errand_dispute_order_kind）：在途退款
        // 还没落回执时再开一张，订单态会推进而争议事实写不进去，两侧从此分叉。
        Invariant.check(pendingRefundTicket == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "本单已有在途退款工单 " + pendingRefundTicket + "，等资金回执落地后再开新的异议");
        Dispute dispute = new Dispute(ErrandDisputeStatus.OPEN, category, description, actor.operatorId(),
                actor.at(), null, null);
        return with(ErrandOrderState.DISPUTED, paymentState(), settlementState(), funds,
                fulfillment.withDispute(dispute), riderId, actor.at());
    }

    /**
     * 售后期争议（完成后）：不改写完成事实，只把订单推进 POST_COMPLETION_DISPUTE；
     * 窗口以完成时刻 + 快照天数计算，过期拒绝普通争议（走客服/仲裁路径）。
     */
    public ErrandOrder openPostCompletionDispute(String category, String description, Supervision actor,
                                                 ErrandOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, ErrandOrderState.POST_COMPLETION_DISPUTE,
                "售后争议");
        Invariant.check(actor.operatorId().equals(publisherId), ErrorCode.ACCESS_DENIED,
                "只有下单用户可以发起售后争议");
        Invariant.check(fulfillment.completion() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "没有完成事实，不存在售后争议");
        Instant deadline = postSaleDeadline();
        Invariant.check(deadline == null || !actor.at().isAfter(deadline),
                ErrorCode.ERRAND_POST_SALE_WINDOW_CLOSED, "售后期已结束，请走客服/仲裁路径");
        Invariant.check(fulfillment.dispute().status() != ErrandDisputeStatus.OPEN,
                ErrorCode.ERRAND_DISPUTE_ALREADY_OPEN, "售后争议已打开，请等待裁决");
        // 在途退款只有一个身份（§30 P0-F）：上一笔裁决派生的退款还没落回执时，同一单同一类争议在
        // errand_dispute 上也只能有一行（uk_errand_dispute_order_kind），再开一张只会让订单态与争议
        // 事实分叉，并把后续裁决引到"已被并发裁决"这句假话上。在这里拒绝，两侧都不动。
        Invariant.check(pendingRefundTicket == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "本单已有在途退款工单 " + pendingRefundTicket + "，等资金回执落地后再开新的售后争议");
        Dispute dispute = new Dispute(ErrandDisputeStatus.OPEN, category, description, actor.operatorId(),
                actor.at(), null, null);
        return with(ErrandOrderState.POST_COMPLETION_DISPUTE, paymentState(), settlementState(), funds,
                fulfillment.withDispute(dispute), riderId, actor.at());
    }

    /**
     * 裁决待确认期异议。
     *
     * <p><b>维持原判（{@code upholdUser=false}）</b>：回到待确认，争议事实保留结论。裁决耗时不计入
     * 用户确认窗口——从裁决时刻顺延一个完整自动完结窗口，否则争议处理超过一个窗口后，用户还没来得及
     * 确认就会被自动打款给骑手。
     *
     * <p><b>支持用户（{@code upholdUser=true}）</b>：用户没拿到服务，订单**终止为已取消**并派生一笔
     * 全额在途退款（{@code refundTicketId} 必填，由应用服务生成）。这是 ER-1 的收口：此前"判用户赢"
     * 只把订单放回待确认，下一轮自动完结扫描照样给骑手入账——等于"判用户赢、钱给骑手"。
     * 终止为 {@code CANCELLED} 而不是留在待确认，是为了让订单落到终态：留在待确认会让退款到账后的
     * 自动完结继续尝试打款，被 {@code finishCompletion} 的付款态闸门拒绝，变成每轮扫描的噪声。
     */
    public record DisputeOutcome(ErrandOrderState state, PaymentState payment, Fulfillment fulfillment,
                                 boolean needsNewTicket) {}

    private ErrandOrder applyDisputeOutcome(DisputeOutcome result, PublicId newTicket, Supervision actor) {
        PublicId ticket = pendingRefundTicket;
        if (result.needsNewTicket()) {
            ticket = Invariant.requireNonNull(newTicket, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "裁决支持用户必须登记退款工单，否则退款没有出口");
        }
        return with(result.state(), result.payment(), settlementState(), funds, result.fulfillment(),
                riderId, actor.at(), ticket);
    }

    public ErrandOrder resolveDispute(boolean upholdUser, String resolutionNote, PublicId refundTicketId,
                                      Supervision actor, ErrandOrderState expectedState, long expectVersion) {
        return applyDisputeOutcome(confirmationDisputeOutcome(upholdUser, resolutionNote, actor, expectedState,
                expectVersion), refundTicketId, actor);
    }

    public DisputeOutcome confirmationDisputeOutcome(boolean upholdUser, String resolutionNote, Supervision actor,
                                          ErrandOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState(), "异议裁决");
        Invariant.check(actor.executedByAdmin() || actor.role().administrative(),
                ErrorCode.ACCESS_DENIED, "异议只能由客服/管理员裁决");
        Invariant.check(fulfillment.dispute().status() == ErrandDisputeStatus.OPEN,
                ErrorCode.CONFLICT, "没有打开中的异议");
        Dispute resolved = upholdUser ? fulfillment.dispute().resolved(resolutionNote, actor.at())
                : fulfillment.dispute().rejected(resolutionNote, actor.at());
        if (upholdUser) {
            // 有可退资金就必须带工单（否则退款没有出口）；已退清/未付款则只终止订单。
            if (paymentState().refundable() && !fundedElsewhere()) {
                // 与售后裁决同一条出账咽喉：退款在途时不得再 mint 第二张工单（§30 P0-F）
                Invariant.check(pendingRefundTicket == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                        "本单已有在途退款工单 " + pendingRefundTicket + "，异议裁决不得再派生第二笔退款");
                return new DisputeOutcome(ErrandOrderState.CANCELLED, PaymentState.REFUND_REQUESTED,
                        fulfillment.withDispute(resolved).withCloseKind(ErrandCloseKind.ADMIN_CANCEL), true);
            }
            return new DisputeOutcome(ErrandOrderState.CANCELLED, paymentState(),
                    fulfillment.withDispute(resolved).withCloseKind(ErrandCloseKind.ADMIN_CANCEL), false);
        }
        Instant resumedDeadline = actor.at().plusSeconds(fulfillment.policy().autoCompleteHours() * 3600L);
        return new DisputeOutcome(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, paymentState(),
                fulfillment.withDispute(resolved).withDeadline(resumedDeadline), false);
    }

    /**
     * 裁决售后期争议：还原到原完成态（完成方式不可改写）。
     *
     * <p>支持用户（{@code upholdUser=true}）且订单仍有可退资金时，派生一笔在途全额退款
     * （{@code refundTicketId} 由应用服务生成）——ER-3 的收口：此前售后裁决成立只改状态、
     * 不产生退款/赔付，用户拿不回钱。完成事实与完成方式原样保留，钱从担保持有退回用户；
     * 骑手已入账部分的追偿属赔付策略，由资金侧另行处理，不在聚合内硬编码。
     */
    public ErrandOrder resolvePostCompletionDispute(boolean upholdUser, String resolutionNote,
                                                    PublicId refundTicketId, Supervision actor,
                                                    ErrandOrderState expectedState, long expectVersion) {
        return applyDisputeOutcome(postSaleDisputeOutcome(upholdUser, resolutionNote, actor, expectedState,
                expectVersion), refundTicketId, actor);
    }

    public DisputeOutcome postSaleDisputeOutcome(boolean upholdUser, String resolutionNote, Supervision actor,
                                          ErrandOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion,
                fulfillment.completion().method().completionState(), "售后裁决");
        Invariant.check(actor.executedByAdmin(), ErrorCode.ACCESS_DENIED, "售后争议只能由管理员裁决");
        Invariant.check(orderState() == ErrandOrderState.POST_COMPLETION_DISPUTE,
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单不在售后期争议态");
        ErrandFulfillmentTransitionPolicy.TransitionDecision decision = ErrandFulfillmentTransitionPolicy
                .evaluate(ErrandFulfillmentTransitionPolicy.TransitionContext.builder()
                        .from(orderState())
                        .to(fulfillment.completion().method().completionState())
                        .actor(ErrandFulfillmentTransitionPolicy.ActorKind.ADMIN)
                        .recordedMethod(fulfillment.completion().method())
                        .intendedMethod(fulfillment.completion().method())
                        .adminCapabilityOk(true)
                        .adminReason(actor.reason())
                        .riskLevel(fulfillment.risk())
                        .serverNow(actor.at())
                        .build());
        Invariant.check(decision.allowed(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "售后裁决被拒绝: " + decision.reasonCode());
        Dispute resolved = upholdUser ? fulfillment.dispute().resolved(resolutionNote, actor.at())
                : fulfillment.dispute().rejected(resolutionNote, actor.at());
        if (upholdUser && paymentState().refundable() && !fundedElsewhere()) {
            // 出账咽喉（与 refundCommand/approveRefund 同源，§30 P0-F）：可退判定含 REFUND_REQUESTED，
            // 所以"退款在途"也算可退——此刻再 mint 一张工单会盖掉 pendingRefundTicket，同一笔担保资金
            // 就有了两个出账身份。裁决必须先确认上一条退款已经落回执（工单被释放）。
            Invariant.check(pendingRefundTicket == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "本单已有在途退款工单 " + pendingRefundTicket + "，售后裁决不得再派生第二笔退款");
            // 担保轴守卫（对照 SecondhandOrder 的 D-FA-011）：完成时骑手收益已经投递/入账，
            // 担保户是**全校共用池**——再从池里全额退给买家会动到其他订单的托管资金，
            // 同一笔钱变成"骑手已收 + 买家又退"。只有放款确实失败（钱还在担保户）
            // 或尚未发起放款时才允许走本聚合的退款通道；已放款/在途的售后赔付必须走平台赔付。
            Invariant.check(settlementState() == SettlementState.NOT_SETTLED
                            || settlementState() == SettlementState.SETTLEMENT_FAILED,
                    ErrorCode.SETTLEMENT_ALREADY_DONE,
                    "骑手收益已放款或在途（settlement=" + settlementState()
                            + "），售后支持用户不得再从担保池退款；请走平台赔付流程");
            return new DisputeOutcome(decision.to(), PaymentState.REFUND_REQUESTED, fulfillment.withDispute(resolved), true);
        }
        return new DisputeOutcome(decision.to(), paymentState(), fulfillment.withDispute(resolved), false);
    }

    /** 持久化最近一次自动完结资格评估结论（不改状态；扫描器以此更新救援队列）。 */
    public ErrandOrder recordBlockReason(ErrandAutoCompletionBlockReason reason, Supervision system,
                                         ErrandOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(system, "system");
        Invariant.check(orderState() == expectedState && version == expectVersion,
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "阻断原因写入时订单已被并发修改");
        Invariant.check(orderState().awaitingConfirmation() || orderState() == ErrandOrderState.DISPUTED,
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "只有待确认中的订单才有资格评估");
        return with(orderState(), paymentState(), settlementState(), funds,
                fulfillment.withBlockReason(reason), riderId, system.at());
    }

    /** 管理员登记/调整风险等级（原因走审计）；中高风险直接阻断自动完结。 */
    public ErrandOrder markRisk(ErrandRiskLevel risk, Supervision admin, ErrandOrderState expectedState,
                                long expectVersion) {
        Objects.requireNonNull(risk, "risk");
        Invariant.check(admin.executedByAdmin(), ErrorCode.ACCESS_DENIED, "风险等级只能由管理员调整");
        Invariant.check(orderState() == expectedState && version == expectVersion,
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "风险调整时订单已被并发修改");
        return with(orderState(), paymentState(), settlementState(), funds, fulfillment.withRisk(risk),
                riderId, admin.at());
    }

    /** 放款/入账回执：同一幂等键只允许一次成功。 */
    public ErrandOrder confirmSettlement(String businessEventId, Supervision channel, ErrandOrderState expectedState,
                                         long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState(), "结算回执");
        requireMatchingEventId(businessEventId);
        Invariant.check(!settlementState().alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                "骑手收益已入账，回执为重放");
        Invariant.check(settlementState() == SettlementState.SETTLEMENT_REQUESTED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "结算态 " + settlementState() + " 不可标记为已入账");
        return with(orderState(), paymentState(), SettlementState.SETTLED, funds, fulfillment, riderId,
                channel.at());
    }

    public ErrandOrder failSettlement(String businessEventId, Supervision channel, ErrandOrderState expectedState,
                                      long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState(), "结算失败回执");
        requireMatchingEventId(businessEventId);
        Invariant.check(!settlementState().alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                "骑手收益已入账，失败回执为重放");
        return with(orderState(), paymentState(), SettlementState.SETTLEMENT_FAILED, funds, fulfillment,
                riderId, channel.at());
    }

    /** 结算失败后重试：幂等键与金额均来自订单事实，可安全重放。 */
    public ErrandOrder retrySettlement(Supervision actor, ErrandOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState(), "重试结算");
        Invariant.check(!settlementState().alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                "骑手收益已入账，无需重试");
        Invariant.check(settlementState() == SettlementState.SETTLEMENT_FAILED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "结算态 " + settlementState() + " 不可重试");
        return with(orderState(), paymentState(), SettlementState.SETTLEMENT_REQUESTED, funds, fulfillment,
                riderId, actor.at());
    }

    /** 已取货的来源代收/平台垫付单终止时，应按履约政策登记骑手补偿。 */
    public boolean compensatesRiderOnCancel() {
        return compensatesRiderOnCancel(orderState(), riderId != null, fundedElsewhere(), fee());
    }

    public static boolean compensatesRiderOnCancel(ErrandOrderState state, boolean assigned,
                                                   boolean fundedElsewhere, Money fee) {
        return state.pickedUpOrLater() && assigned && fundedElsewhere && fee.isPositive();
    }

    /** 中止会不会把订单推进"待退款"：调用方据此决定要不要为这笔退款登记工单。 */
    public boolean abortsIntoRefund() {
        // 合票代收的钱属于来源单那张票：本单中止不派生退款（否则同一笔钱会从担保池退两次），
        // 买家的运费随商品订单退款走。调用方据此不登记工单。
        return paymentState().refundable() && !fundedElsewhere();
    }

    /**
     * 中止派生退款时的工单归属：只有"这次中止本身把付款态推进到待退款"才需要新工单；
     * 本来就在途的单沿用原工单（同一笔退款不该有两个身份，见 §30 P0-F）。
     */
    public enum RefundTicketRule { NONE, ORIGINAL, NEW_ON_EXECUTION, NEW_APPROVAL_ID }

    public record AbortRefund(PaymentState paymentState, RefundTicketRule rule, PublicId originalTicket,
                              Money remaining) {
        private PublicId register(PublicId newTicket) {
            if (rule == RefundTicketRule.NEW_ON_EXECUTION) {
                return Invariant.requireNonNull(newTicket, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                        "中止派生的在途退款必须登记工单号（命令要按它取，回执要按它对）");
            }
            return originalTicket;
        }
    }

    public AbortRefund refundOnAbort() {
        PaymentState next = nextPaymentOnAbort();
        RefundTicketRule rule;
        if (next == PaymentState.REFUND_REQUESTED && paymentState() != PaymentState.REFUND_REQUESTED) {
            rule = RefundTicketRule.NEW_ON_EXECUTION;
        } else {
            rule = pendingRefundTicket == null ? RefundTicketRule.NONE : RefundTicketRule.ORIGINAL;
        }
        return new AbortRefund(next, rule, pendingRefundTicket, refundable());
    }

    /** 用户/管理员取消：骑手已接单后用户不能直接取消（走异议/客服），管理员与超时入口见 {@link #expire}。 */
    public ErrandOrder cancel(ErrandCloseKind closeKind, PublicId refundTicketId, Supervision actor,
                              ErrandOrderState expectedState, long expectVersion) {
        checkCancellation(closeKind, actor, expectedState, expectVersion);
        AbortRefund refund = refundOnAbort();
        return with(ErrandOrderState.CANCELLED, refund.paymentState(), settlementState(), funds,
                fulfillment.withCloseKind(closeKind), riderId, actor.at(), refund.register(refundTicketId));
    }

    public void checkCancellation(ErrandCloseKind closeKind, Supervision actor, ErrandOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, ErrandOrderState.CANCELLED, "取消订单");
        Invariant.check(closeKind != null, ErrorCode.VALIDATION_FAILED, "取消必须登记关闭原因");
        Invariant.check(!terminal(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单已在终态 " + orderState());
        switch (closeKind) {
            case USER_CANCEL -> {
                Invariant.check(actor.operatorId().equals(publisherId), ErrorCode.ACCESS_DENIED,
                        "用户取消只能由下单用户执行");
                Invariant.check(!orderState().accepted(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                        "骑手已接单，用户取消需走客服/管理员入口");
            }
            case ADMIN_CANCEL -> Invariant.check(actor.executedByAdmin(), ErrorCode.ACCESS_DENIED,
                    "管理员取消需要管理员身份");
            case SOURCE_INVALIDATED -> {
                // 来源失效只由系统（或管理员代执行）判定；"跑没跑过"由调用方在关单前自己把关，
                // 领域这里只守住"不是下单人能自己声称来源失效"。
                Invariant.check(actor.executedByAdmin(), ErrorCode.ACCESS_DENIED,
                        "来源失效关单只能由系统或管理员执行");
                // owner 2026-11-10：已接单但还没取货时，货还在卖家手上，这一趟没有发生，系统可以
                // 直接关单退款。owner 2026-11-14 补充：合票代收/平台垫付的单已取货也允许终止，
                // 前提是终止那刻给骑手补偿（由调用方按 riderCompensation 投一笔，不走本单退款）；
                // 普通自付单仍维持"已取货必须人工处置"，因为退款端没有可扣运费的口径。
                Invariant.check(!orderState().pickedUpOrLater() || fundedElsewhere(),
                        ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                        "骑手已取货，来源失效不得自动关单，需走人工处置");
            }
            case EXPIRED_NO_PAYMENT, EXPIRED_NO_RIDER, RIDER_DEFAULT ->
                    Invariant.check(actor.executedByAdmin(), ErrorCode.ACCESS_DENIED,
                            closeKind + " 只能由管理员或系统超时入口执行");
        }
    }

    /**
     * 骑手违约回退：订单过期、用户全额退款、并对骑手记一笔扣回。
     * 扣回金额同样是订单事实，重复声明违约会被拒绝。扣款可以为 0：本校关闭违约扣款（V147，快照比例 0）时
     * 违约事实照落、退款照走，只是没有扣款命令——若仍要求为正，超时判违约这条链会永远抛错、订单卡死。
     */
    public ErrandOrder declareRiderDefault(Money penalty, PublicId refundTicketId, Supervision actor,
                                           ErrandOrderState expectedState, long expectVersion) {
        checkRiderDefault(penalty, actor, expectedState, expectVersion);
        AbortRefund refund = refundOnAbort();
        return with(ErrandOrderState.CANCELLED, refund.paymentState(), settlementState(),
                funds.withDebit(penalty), fulfillment.withCloseKind(ErrandCloseKind.RIDER_DEFAULT),
                riderId, actor.at(), refund.register(refundTicketId));
    }

    public void checkRiderDefault(Money penalty, Supervision actor, ErrandOrderState expectedState, long expectVersion) {
        Invariant.check(penalty != null && !penalty.isNegative(), ErrorCode.VALIDATION_FAILED,
                "违约扣款不得为负: " + penalty);
        Invariant.check(!penalty.isGreaterThan(funds.fee()), ErrorCode.VALIDATION_FAILED,
                "违约扣款不得超过订单金额");
        requireConditional(expectedState, expectVersion, ErrandOrderState.CANCELLED, "骑手违约回退");
        Invariant.check(orderState().inFulfilment(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "违约回退只能作用于进行中的订单（当前 " + orderState() + "）");
        Invariant.check(riderId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "无骑手接单，不存在违约方");
        authorizeAdminOrSystem(actor, "骑手违约回退");
    }

    /** 超时关闭：未付款过期 / 无人接单过期，资金必须退回，订单不得停留在中间态。 */
    public ErrandOrder expire(ErrandCloseKind closeKind, PublicId refundTicketId, Supervision actor,
                              ErrandOrderState expectedState, long expectVersion) {
        Invariant.check(closeKind == ErrandCloseKind.EXPIRED_NO_PAYMENT
                        || closeKind == ErrandCloseKind.EXPIRED_NO_RIDER,
                ErrorCode.VALIDATION_FAILED, "过期关闭原因非法: " + closeKind);
        requireConditional(expectedState, expectVersion, ErrandOrderState.CANCELLED, "订单过期");
        Invariant.check(!terminal(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单已在终态 " + orderState());
        authorizeAdminOrSystem(actor, "订单过期");
        AbortRefund refund = refundOnAbort();
        return with(ErrandOrderState.CANCELLED, refund.paymentState(), settlementState(), funds,
                fulfillment.withCloseKind(closeKind), riderId, actor.at(), refund.register(refundTicketId));
    }

    /**
     * 退款审核通过：只推进"审核"事实，付款态保持在待退款。
     * 与二手一致——退款真正完成由 {@link #confirmRefund} 消费资金上下文回执来落地。
     */
    public ErrandOrder approveRefund(RefundTicket ticket, Supervision actor, ErrandOrderState expectedState,
                                     long expectVersion) {
        Objects.requireNonNull(ticket, "ticket");
        requireConditional(expectedState, expectVersion, orderState(), "退款审核");
        authorizeAdminOrSystem(actor, "退款审核");
        checkRefundApproval(ticket.amount());
        Invariant.check(pendingRefundTicket == null || pendingRefundTicket.equals(ticket.ticketId()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "本单已有一条在途退款命令（工单 " + pendingRefundTicket + "），换工单号审核就是第二次出账");
        return with(orderState(), PaymentState.REFUND_REQUESTED, settlementState(), funds, fulfillment,
                riderId, actor.at(), ticket.ticketId());
    }

    public void checkRefundApproval(Money amount) {
        Invariant.check(paymentState() == PaymentState.REFUND_REQUESTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "没有待审核的退款申请（当前 " + paymentState() + "）");
        requireRefundable(amount);
    }

    /** 退款到账回执：此刻订单才落到部分/全额退款。 */
    public ErrandOrder confirmRefund(RefundTicket ticket, Supervision channel, ErrandOrderState expectedState,
                                     long expectVersion) {
        Objects.requireNonNull(ticket, "ticket");
        requireConditional(expectedState, expectVersion, orderState(), "退款回执");
        Invariant.check(paymentState() == PaymentState.REFUND_REQUESTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "没有等待回执的退款（当前 " + paymentState() + "）");
        Invariant.check(pendingRefundTicket == null || pendingRefundTicket.equals(ticket.ticketId()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款回执行号 " + ticket.ticketId() + " 与本单在途退款 " + pendingRefundTicket + " 不匹配");
        requireRefundable(ticket.amount());
        Money refunded = refundedAmount().add(ticket.amount());
        PaymentState nextPayment = refunded.equals(paidAmount()) ? PaymentState.REFUNDED_FULL
                : PaymentState.REFUNDED_PARTIAL;
        // 回执落地 ⇒ 在途命令被消费，工单号随之释放：这条单才有资格退下一笔或走结算。
        return with(orderState(), nextPayment, settlementState(),
                funds.withAmounts(paidAmount(), refunded, funds.payerAccountId(), funds.holdingAccountId()),
                fulfillment, riderId, channel.at(), null);
    }

    /**
     * 合票代收的单不得从本单退钱：这笔运费和商品款是同一张票、同一个担保持有账户，
     * 两边都退一次就是同一个 5 元退给买家两次，还会动到担保池里别的订单的钱。
     */
    private void requireNotCoveredBySource(String what) {
        Invariant.check(!fundedElsewhere(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                sellerAdvance
                        ? what + "：这一趟由平台垫付、从卖家结算款里扣，退款不走本单"
                        : what + "：这笔跑腿费随商品款一起收的，退款请走商品订单退款（本单不单独退）");
    }

    /** 钱是不是"别人那张票（或平台）付的"：这两种单本单都不拥有退款权。 */
    private boolean fundedElsewhere() {
        return funds.coveredBySource() || sellerAdvance;
    }

    private void requireRefundable(Money amount) {
        requireNotCoveredBySource("退款");
        // 与二手同一处：金额是调用方给的，币种必须先在领域里对齐，不能让 Money 的比较抛
        // IllegalArgumentException（那是 500，不是 400）。见 §55。
        Invariant.checkSameCurrency(refundable(), amount, "退款金额币种与订单不一致");
        Invariant.check(amount != null && amount.isPositive(), ErrorCode.REFUND_EXCEEDS_PAID, "退款金额必须为正");
        Invariant.check(!amount.isGreaterThan(refundable()), ErrorCode.REFUND_EXCEEDS_PAID,
                "退款金额 " + amount + " 超过可退余额 " + refundable());
        Money prospective = refundedAmount().add(amount);
        Invariant.check(!prospective.isGreaterThan(paidAmount()), ErrorCode.REFUND_EXCEEDS_PAID,
                "累计退款 " + prospective + " 超过实付 " + paidAmount());
    }

    // ------------------------------------------------------------------ 内部

    private PaymentState nextPaymentOnAbort() {
        if (fundedElsewhere()) {
            return paymentState();
        }
        return paymentState().refundable() ? PaymentState.REFUND_REQUESTED : paymentState();
    }

    private void authorizeRiderEligibility(PublicId candidate, RiderEligibility eligibility, Instant at,
                                           Supervision actor) {
        Invariant.check(actor.operatorId().equals(candidate), ErrorCode.ACCESS_DENIED, "骑手只能以本人身份接单");
        Invariant.check(eligibility.riderId().equals(candidate), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "资质核验凭证与被核验骑手不一致");
        Invariant.check(eligibility.orderId().equals(orderId), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "资质核验凭证属于其他订单");
        Invariant.check(eligibility.tenantId() == tenantId, ErrorCode.TENANT_MISMATCH,
                "资质核验凭证与订单不属于同一学校");
        Invariant.check(eligibility.campusId().equals(campusId), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "骑手资质校园与订单校园不一致");
        // 先判核验结论本身：非 ELIGIBLE 的凭证其 riderTier 恒为 0（ineligible 构造口径），
        // 若先判等级会把"离线/驳回/停用/超距/超配额"统一冒成误导性的"等级不足"。
        // 结论闸放在归属校验之后、逐项字段校验之前；字段校验保留为凭证被伪造时的纵深防线。
        Invariant.check(eligibility.eligible(), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, eligibility.describe());
        Invariant.check(eligibility.riderTier() >= requiredRiderTier, ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "骑手等级 " + eligibility.riderTier() + " 低于订单要求 " + requiredRiderTier);
        Invariant.check(eligibility.distanceMeters() <= eligibility.maxDistanceMeters(),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "配送距离超出骑手可承接范围");
        Invariant.check(!eligibility.evaluatedAt().isBefore(timeline.paidAt()),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "资质核验时间早于订单付款时间");
        Invariant.check(!eligibility.evaluatedAt().isAfter(at),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "资质核验时间晚于接单确认时间");
    }

    private void authorizeRider(Supervision actor, String action) {
        Objects.requireNonNull(actor, "actor");
        Invariant.check(riderId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, action + " 前必须已有骑手接单");
        Invariant.check(actor.operatorId().equals(riderId) || actor.executedByAdmin(), ErrorCode.ACCESS_DENIED,
                action + " 只能由接单骑手或管理员执行");
    }

    /** 违约回退、过期、退款审核都不允许由当事人（用户/骑手）自己触发。 */
    private void authorizeAdminOrSystem(Supervision actor, String action) {
        Objects.requireNonNull(actor, "actor");
        Invariant.check(actor.executedByAdmin(), ErrorCode.ACCESS_DENIED, action + " 只能由管理员或系统执行");
    }

    private void requireMatchingEventId(String businessEventId) {
        Invariant.check(riderEarningEventId().equals(businessEventId), ErrorCode.VALIDATION_FAILED,
                "结算回执幂等键与订单不匹配: " + businessEventId);
    }

    private void requireConditional(ErrandOrderState expectedState, long expectVersion, ErrandOrderState target,
                                    String action) {
        if (version != expectVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                    action + " 版本不匹配：期望 " + expectVersion + "，实际 " + version);
        }
        if (orderState() != expectedState) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of(
                    action + " 要求当前主流程态 " + expectedState + "，实际 " + orderState());
        }
        if (target != orderState()) {
            orderState().requireCanMoveTo(target, action);
        }
    }

    private ErrandOrder with(ErrandOrderState nextOrder, PaymentState nextPayment, SettlementState nextSettlement,
                             Funds nextFunds, Fulfillment nextFulfillment, PublicId nextRider, Instant at) {
        return with(nextOrder, nextPayment, nextSettlement, nextFunds, nextFulfillment, nextRider, at,
                pendingRefundTicket);
    }

    /** 工单也是收敛点的一部分：退款在途标记由谁登记、由谁清除，只有这条出口能保证与付款态同步。 */
    private ErrandOrder with(ErrandOrderState nextOrder, PaymentState nextPayment, SettlementState nextSettlement,
                             Funds nextFunds, Fulfillment nextFulfillment, PublicId nextRider, Instant at,
                             PublicId nextPendingRefundTicket) {
        return with(nextOrder, nextPayment, nextSettlement, nextFunds, nextFulfillment, nextRider, at,
                nextPendingRefundTicket, sellerAdvance);
    }

    /** 收敛点全量形态：垫付事实只能由 {@link #advanceForSeller} 在本单上写一次，其余迁移原样继承。 */
    private ErrandOrder with(ErrandOrderState nextOrder, PaymentState nextPayment, SettlementState nextSettlement,
                             Funds nextFunds, Fulfillment nextFulfillment, PublicId nextRider, Instant at,
                             PublicId nextPendingRefundTicket, boolean nextSellerAdvance) {
        Invariant.check(nextOrder == orderState() || orderState().canMoveTo(nextOrder),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "主流程态迁移非法: " + orderState() + " → " + nextOrder);
        Invariant.check(nextPayment == paymentState() || paymentState().canMoveTo(nextPayment),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "付款态迁移非法: " + paymentState() + " → " + nextPayment);
        Invariant.check(nextSettlement == settlementState() || settlementState().canMoveTo(nextSettlement),
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "结算态迁移非法: " + settlementState() + " → " + nextSettlement);
        Invariant.check(nextFulfillment.completion() == null
                        || fulfillment.completion() == null
                        || nextFulfillment.completion().equals(fulfillment.completion()),
                ErrorCode.TRADE_ALREADY_COMPLETED, "完成事实不可改写");
        return new ErrandOrder(orderId, tenantId, orderNo, publisherId, nextRider, campusId, requiredRiderTier,
                distanceMeters, serviceWindowStart, serviceWindowEnd, pickUpPoint, deliverToPoint,
                itemType, itemDescription, itemValueMinor, nextFunds,
                new Status(nextOrder, nextPayment, nextSettlement),
                nextFulfillment,
                new Timeline(timeline.createdAt(),
                        timeline.paidAt() != null ? timeline.paidAt()
                                : (nextPayment == PaymentState.PAID ? at : null),
                        timeline.acceptedAt() != null ? timeline.acceptedAt()
                                : (nextOrder == ErrandOrderState.ACCEPTED ? at : null),
                        timeline.pickedUpAt() != null ? timeline.pickedUpAt()
                                : (nextOrder == ErrandOrderState.PICKED_UP ? at : null),
                        timeline.deliveredAt() != null ? timeline.deliveredAt()
                                : (nextOrder == ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION ? at : null),
                        timeline.completedAt() != null ? timeline.completedAt()
                                : (nextOrder.completed() ? at : null),
                        timeline.cancelledAt() != null ? timeline.cancelledAt()
                                : (nextOrder == ErrandOrderState.CANCELLED ? at : null)),
                version + 1, nextPendingRefundTicket, source, nextSellerAdvance);
    }

    /**
     * 状态组合不变量：只能在构造参数上跑——记录的紧凑构造器执行完才给字段赋值，
     * 若在构造器内调用实例方法读字段，拿到的永远是 0/null。
     */
    private static void checkInvariants(long tenantId, PublicId riderId, int requiredRiderTier,
                                        int distanceMeters, Instant serviceWindowStart, Instant serviceWindowEnd,
                                        Funds funds, Status status, Fulfillment fulfillment, Timeline timeline,
                                        long version, PublicId pendingRefundTicket, boolean sellerAdvance) {
        ErrandOrderState orderState = status.orderState();
        PaymentState paymentState = status.paymentState();
        SettlementState settlementState = status.settlementState();
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "订单缺少租户归属");
        Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "订单版本必须从 1 起: " + version);
        Invariant.check(requiredRiderTier >= 1, ErrorCode.VALIDATION_FAILED, "骑手资质等级下限非法");
        Invariant.check(distanceMeters >= 0, ErrorCode.VALIDATION_FAILED, "配送距离不得为负");
        Invariant.check(!serviceWindowEnd.isBefore(serviceWindowStart), ErrorCode.VALIDATION_FAILED,
                "服务时段结束早于开始");
        for (Money money : List.of(funds.fee(), funds.paidAmount(), funds.refundedAmount())) {
            Invariant.check(Money.CNY.equals(money.currency()), ErrorCode.VALIDATION_FAILED,
                    "跑腿金额币种必须为 CNY: " + money);
        }
        Invariant.check(funds.fee().isPositive(), ErrorCode.VALIDATION_FAILED, "跑腿费必须为正");
        Invariant.check(!funds.refundedAmount().isGreaterThan(funds.paidAmount()), ErrorCode.REFUND_EXCEEDS_PAID,
                "累计退款 " + funds.refundedAmount() + " 超过实付 " + funds.paidAmount());
        Invariant.check(!funds.paidAmount().isGreaterThan(funds.fee()), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "实付 " + funds.paidAmount() + " 超过应付 " + funds.fee());
        if (paymentState == PaymentState.UNPAID) {
            Invariant.check(funds.paidAmount().isZero() && funds.payerAccountId() == null,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "未付款态不得携带实付金额或付款账户");
        }
        if (pendingRefundTicket != null) {
            // 与二手同一条事实（见 §30 P0-F）：退款命令已投递、回执未落时，"是哪一张工单在途"必须
            // 记在聚合里。没有它，换工单号再审一次就是对同一笔在途资金投出第二条 ESCROW_REFUND。
            Invariant.check(paymentState == PaymentState.REFUND_REQUESTED,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "在途退款工单必须伴随退款在途付款态");
        }
        if (sellerAdvance) {
            Invariant.check(paymentState.capturesFunds() && funds.paidAmount().isPositive()
                            && funds.payerAccountId() == null && funds.holdingAccountId() == null,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "平台垫付单不得携带付款账户或担保持有账户");
        }
        if (paymentState.capturesFunds() && !sellerAdvance) {
            // 垫付单（V172）是唯一例外：平台先付、卖家结算扣回，全程没有任何人以本单名义付款，
            // 因此 payer/holding 必须为空——填上就是伪造资金事实。它只允许有实付金额。
            Invariant.check(funds.paidAmount().isPositive() && funds.payerAccountId() != null
                            && funds.holdingAccountId() != null,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "已捕获资金态必须携带实付金额与双方账户");
        }
        if (orderState.accepted()) {
            Invariant.check(riderId != null && timeline.acceptedAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "接单态必须已有骑手与接单时间");
        }
        if (orderState == ErrandOrderState.PICKED_UP || orderState.awaitingConfirmation()
                || orderState.completed() || orderState == ErrandOrderState.POST_COMPLETION_DISPUTE) {
            Invariant.check(timeline.pickedUpAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "取货态缺少取货时间");
        }
        if (orderState.awaitingConfirmation() || orderState.completed()
                || orderState == ErrandOrderState.DISPUTED
                || orderState == ErrandOrderState.POST_COMPLETION_DISPUTE) {
            Invariant.check(timeline.deliveredAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "送达态缺少送达时间");
        }
        if (orderState.awaitingConfirmation()) {
            Invariant.check(fulfillment.autoCompleteDeadlineAt() != null,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "待确认态缺少自动完结截止时间");
        }
        if (orderState.completed() || orderState == ErrandOrderState.POST_COMPLETION_DISPUTE) {
            Invariant.check(timeline.completedAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "完成态缺少完成时间");
            Invariant.check(funds.riderEarning() != null && funds.riderEarning().isPositive(),
                    ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "完成态必须已固化正的骑手收益");
            Invariant.check(settlementState != SettlementState.NOT_SETTLED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                    "完成态必须已进入结算流程");
            Invariant.check(fulfillment.completion() != null, ErrorCode.TRADE_ALREADY_COMPLETED,
                    "完成态缺少完成事实");
        }
        if (fulfillment.completion() != null) {
            Invariant.check(fulfillment.completion().method().completionState() == orderState
                            || orderState == ErrandOrderState.POST_COMPLETION_DISPUTE,
                    ErrorCode.TRADE_ALREADY_COMPLETED, "完成事实与完成态不匹配");
            Invariant.check(fulfillment.completion().orderVersion() >= 1,
                    ErrorCode.VALIDATION_FAILED, "完成事实订单版本非法");
            if (fulfillment.completion().method() == ErrandCompletionMethod.SYSTEM_AUTO_CONFIRM) {
                Invariant.check(fulfillment.completion().jobId() != null,
                        ErrorCode.VALIDATION_FAILED, "自动完结事实缺少 job 标识");
            }
        }
        if (orderState == ErrandOrderState.DISPUTED) {
            Invariant.check(fulfillment.dispute().status() == ErrandDisputeStatus.OPEN,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "争议态必须有打开中的异议");
        }
        if (orderState == ErrandOrderState.CANCELLED) {
            Invariant.check(fulfillment.closeKind() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "取消态缺少关闭原因");
        } else {
            Invariant.check(fulfillment.closeKind() == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "只有取消态携带关闭原因");
        }
        if (settlementState == SettlementState.SETTLED) {
            Invariant.check(orderState.completed() || orderState == ErrandOrderState.POST_COMPLETION_DISPUTE,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "骑手收益已入账但订单未完成");
        }
        if (funds.riderEarning() != null && !orderState.completed()
                && orderState != ErrandOrderState.POST_COMPLETION_DISPUTE) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("只有完成订单可以固化骑手收益");
        }
        if (funds.riderDebitAmount() != null && orderState != ErrandOrderState.CANCELLED) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("违约扣款只能出现在取消订单上");
        }
        if (orderState == ErrandOrderState.CANCELLED) {
            Invariant.check(timeline.cancelledAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "中止态缺少取消/过期时间");
            if (funds.paidAmount().isPositive() && !(funds.coveredBySource() || sellerAdvance)) {
                Invariant.check(paymentState == PaymentState.REFUND_REQUESTED || paymentState.refunded(),
                        ErrorCode.TRADE_ESCROW_NOT_RELEASED, "已付款的中止订单必须进入退款流程，资金不得悬空");
            }
            // 两种例外都不是"允许悬空"：合票的钱在来源单那张票上，由商品订单管；垫付的钱根本没收过，
            // 由商品订单结算时从卖家净额扣。两条都靠事实列（covered_by_source_order / seller_payout_advance）
            // 让财务在对账时看得见。

        }
    }

    @Override
    public String aggregateType() {
        return AGGREGATE_TYPE;
    }

    @Override
    public PublicId aggregateId() {
        return orderId;
    }

    @Override
    public Map<String, String> axes() {
        return Map.of(StateAxes.AXIS_ORDER, orderState().name(),
                StateAxes.AXIS_PAYMENT, paymentState().name(),
                StateAxes.AXIS_SETTLEMENT, settlementState().name());
    }
}

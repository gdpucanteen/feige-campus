package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手会员用例（执行文档 §1.3/§4.3）：周期、价格、加成额度全部配置驱动，
 * 客户端不写死任何周期或价格。
 *
 * <p>资金纪律：
 * <ul>
 *   <li>购买只建立 PENDING 权益 + 支付意图，本服务不经手任何账务；是否生效由
 *       {@code PAYMENT_SUCCEEDED} 回执链决定（{@link #consumePaymentSucceeded}）；</li>
 *   <li>重复回调幂等：支付单与权益一比一（唯一键），已 ACTIVE 的重放被状态校验拒绝；</li>
 *   <li>同一 Idempotency-Key 重复购买返回首次那条 PENDING 权益，不重复建单。</li>
 * </ul>
 */
public class SecondhandMembershipApplicationService {

    static final String ACTION_PURCHASE = "secondhand.membership-purchase";

    private final SecondhandPolicyApplicationService policy;
    private final SecondhandGlobalSettingRepository settingsStore;
    private final SecondhandMembershipEntitlementRepository entitlements;
    private final IdempotentCommandRepository idempotency;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    /** 显式事务边界：占键 → insert 权益 → 结算键必须同提交同回滚。 */
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    public SecondhandMembershipApplicationService(SecondhandPolicyApplicationService policy,
                                                  SecondhandGlobalSettingRepository settingsStore,
                                                  SecondhandMembershipEntitlementRepository entitlements,
                                                  IdempotentCommandRepository idempotency,
                                                  OrderNumberGenerator identifiers, TimeProvider time,
                                                  com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.settingsStore = Objects.requireNonNull(settingsStore, "settingsStore");
        this.entitlements = Objects.requireNonNull(entitlements, "entitlements");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    // ------------------------------------------------------------------ 查询

    /** 配置里的会员产品（含未启用的：前端可灰显，但 purchasable=false 的一律买不了）。 */
    public List<SecondhandGlobalSettings.Plan> plans(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        return policy.settings(actor.tenantId()).membership().plans();
    }

    /** 当前生效中的权益；到期即不返回（查询侧按时间判定，不依赖后台任务改写）。 */
    public Optional<SecondhandMembershipEntitlementRepository.Entitlement> activeEntitlement(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        return entitlements.findActive(actor.tenantId(), actor.actorId(), time.now());
    }

    /**
     * 会员已配置的费率减免（只读展示口径）：直接来自全局 FeePolicy，不复制计费逻辑。
     *
     * <p>这两个百分点就是下单时 {@code SecondhandFeeCalculator} 对生效会员实际减免的比例
     * （买家服务费、卖家佣金各乘 (1 - discount/10000)）。返回给 C 端用于展示"权益明细"：
     * 为 0 表示该减免项<b>未配置</b>，生效会员在该项上与普通用户同价。本方法不参与任何资金计算。
     */
    public MemberFeeBenefits feeBenefits(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        var fee = policy.settings(actor.tenantId()).feePolicy();
        return new MemberFeeBenefits(fee.memberServiceFeeDiscountBps(), fee.memberCommissionDiscountBps());
    }

    /** 会员费率减免（万分比）；0 = 该项未配置减免。 */
    public record MemberFeeBenefits(int memberServiceFeeDiscountBps, int memberCommissionDiscountBps) {
    }

    // ------------------------------------------------------------------ 购买

    /**
     * 建立待支付权益：认证学生限定；产品必须启用且价格合法。
     * 返回的权益在控制器侧被转成支付意图（bizType=VIP、bizId=权益 ID）。
     */
    public SecondhandMembershipEntitlementRepository.Entitlement openPurchase(ActiveTenant actor,
                                                                             SecondhandGlobalSettings.PlanCode planCode,
                                                                             IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(planCode, "planCode");
        Invariant.requireNonNull(idempotencyKey, ErrorCode.VALIDATION_FAILED, "购买会员必须携带 Idempotency-Key");
        SecondhandBuyerAccess.requireAllowed(actor, actionDecisions,
                com.feige.v2.contracts.access.BusinessAction.SECONDHAND_MEMBERSHIP_PURCHASE,
                () -> policy.requireCertified(actor, "购买会员"));

        SecondhandGlobalSettings.Plan plan = policy.settings(actor.tenantId()).membership().plan(planCode);
        if (plan == null || !plan.purchasable()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("会员产品未启用或价格非法: " + planCode);
        }

        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PURCHASE);
        // 占键 → insert PENDING 权益 → 结算键是三步写：任一半独立提交都会留下"占着键却没有权益"
        // （幂等键永久卡"执行中"，同一键再也买不了会员）。整段共用一个事务。
        String fingerprint = RequestFingerprint.of(actor.tenantId(), actor.actorId(), planCode);
        return unitOfWork.inTransaction(() -> {
            Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
            if (existing.isPresent()) {
                Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                        "同一幂等键的购买仍在执行中，请稍后以同一键重试");
                RequestFingerprint.requireSame(existing.get(), fingerprint);
                return loadOwn(actor, existing.get().resultId());
            }

            PublicId entitlementId = identifiers.nextPublicId();
            Instant now = time.now();
            Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                            actor.tenantId(), ACTION_PURCHASE, entitlementId, now, null, fingerprint)),
                    ErrorCode.CONFLICT, "购买请求正在处理中，请以同一幂等键重试");

            SecondhandMembershipEntitlementRepository.Entitlement pending =
                    SecondhandMembershipEntitlementRepository.Entitlement.pending(entitlementId, actor.tenantId(),
                            actor.actorId(),
                            new SecondhandMembershipEntitlementRepository.Entitlement.Plan(plan.planCode(),
                                    plan.durationDays()),
                            plan.priceAmountMinor(), "CNY", plan.bonusQuota(), now);
            if (!entitlements.insert(pending)) {
                throw ErrorCode.CONFLICT.of("会员权益登记冲突，请以同一幂等键重试");
            }
            idempotency.complete(scopedKey, entitlementId, time.now());
            return pending;
        });
    }

    /**
     * 支付意图回填：把支付单钉到 PENDING 权益上（CAS，PENDING→PENDING 版本递增）。
     * 支付单与权益一比一，重复绑定（换支付单）被状态/唯一键拒绝。
     */
    public void attachPayment(ActiveTenant actor, PublicId entitlementId, PublicId paymentOrderId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(entitlementId, "entitlementId");
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        SecondhandMembershipEntitlementRepository.Entitlement current = loadOwn(actor, entitlementId);
        Invariant.check(current.activable(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "权益已不在待支付态，不能重新发起支付");
        if (current.paymentOrderId() != null) {
            Invariant.check(current.paymentOrderId().equals(paymentOrderId), ErrorCode.CONFLICT,
                    "该权益已绑定其他支付单");
            return;
        }
        SecondhandMembershipEntitlementRepository.Entitlement attached =
                new SecondhandMembershipEntitlementRepository.Entitlement(current.entitlementId(),
                        current.tenantId(), current.userId(), current.plan(), current.state(), current.priceMinor(),
                        current.currency(), current.bonusQuota(), current.startsAt(), current.expiresAt(),
                        paymentOrderId, current.activatedAt(), current.createdAt(), current.version());
        if (!entitlements.compareAndSet(attached, current.state(), current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("权益并发修改，请重试");
        }
    }

    // ------------------------------------------------------------------ 支付回执

    /**
     * {@code PAYMENT_SUCCEEDED}（bizType=VIP）消费入口：权益激活恰好一次。
     * 金额必须与建单时冻结的价格一致，不一致按坏事实进死信（不静默接受）。
     */
    public SecondhandMembershipEntitlementRepository.Entitlement consumePaymentSucceeded(
            PaymentSucceededNotice notice) {
        Objects.requireNonNull(notice, "notice");
        SecondhandMembershipEntitlementRepository.Entitlement current = entitlements
                .findByPaymentOrderId(notice.tenantId(), notice.paymentOrderId())
                .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(
                        "会员支付回执没有对应的权益事实: " + notice.paymentOrderId()));
        if (!current.activable()) {
            // 已激活/已取消：回执重放按幂等吸收
            return current;
        }
        Invariant.check(current.priceMinor() == notice.paidAmountMinor(), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "会员支付回执金额 " + notice.paidAmountMinor() + " 与建单价格 " + current.priceMinor() + " 不一致");
        Instant previous = entitlements.findActive(notice.tenantId(), current.userId(), notice.paidAt())
                .map(SecondhandMembershipEntitlementRepository.Entitlement::expiresAt).orElse(null);
        SecondhandMembershipEntitlementRepository.Entitlement activated =
                current.activate(notice.paymentOrderId(), notice.paidAt(), previous);
        Invariant.check(entitlements.compareAndSet(activated, current.state(), current.version()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "会员权益已被并发处理");
        return activated;
    }

    /** 事件侧回执通知（金额以 minor 传递，避免 commerce 依赖 money 模块类型）。 */
    public record PaymentSucceededNotice(long tenantId, PublicId paymentOrderId, long paidAmountMinor,
                                         Instant paidAt) {

        public PaymentSucceededNotice {
            Objects.requireNonNull(paymentOrderId, "paymentOrderId");
            Objects.requireNonNull(paidAt, "paidAt");
        }
    }

    // ------------------------------------------------------------------ 退款回执（台账 AC-08）

    /**
     * {@code REFUND_SUCCEEDED}（bizType=VIP）消费入口：退款成功 → 权益作废恰好一次（CAS）。
     *
     * <p>在此之前 {@link SecondhandMembershipEntitlementRepository.Entitlement.State#CANCELLED}
     * 注释自称"退款联动"却全仓无生产写者——会员费原路退回后权益仍生效到自然到期，
     * "先享会员减免、再退会员费"等于白拿权益。本方法补上写者：
     * <ul>
     *   <li>ACTIVE → {@link SecondhandMembershipEntitlementRepository.Entitlement#revoked 作废}，
     *       作废后 {@code findActive}/费率减免立即不再命中；</li>
     *   <li>CANCELLED：回执重放按幂等吸收；</li>
     *   <li>PENDING/EXPIRED：无生效权益可回收（未激活 / 已自然到期），不写状态、不改写历史；</li>
     *   <li>按支付单找不到权益：登记表与生产者漂移，按坏事实抛 {@link ErrorCode#VALIDATION_FAILED}
     *       进死信（与 {@link #consumePaymentSucceeded} 同口径，不吞不重试）。</li>
     * </ul>
     *
     * <p>事务边界由调用方（事件处理器）提供，与本服务不经手账务的纪律一致：钱怎么退是资金域的事，
     * 这里只回收权益面。
     */
    public RefundConsumption consumeRefundSucceeded(RefundSucceededNotice notice) {
        Objects.requireNonNull(notice, "notice");
        SecondhandMembershipEntitlementRepository.Entitlement current = entitlements
                .findByPaymentOrderId(notice.tenantId(), notice.paymentOrderId())
                .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(
                        "会员退款回执没有对应的权益事实: " + notice.paymentOrderId()));
        return switch (current.state()) {
            case ACTIVE -> {
                SecondhandMembershipEntitlementRepository.Entitlement revoked = current.revoked();
                Invariant.check(entitlements.compareAndSet(revoked, current.state(), current.version()),
                        ErrorCode.TRADE_STATE_TRANSITION_DENIED, "会员权益已被并发处理");
                yield new RefundConsumption(revoked, true, "REVOKED");
            }
            case CANCELLED -> new RefundConsumption(current, false, "REPLAY");
            case PENDING, EXPIRED -> new RefundConsumption(current, false, "INERT_" + current.state());
        };
    }

    /** 退款回执消费结论：{@code revoked=true} 表示作废落库成功；其余按 {@code reason} 表达幂等吸收。 */
    public record RefundConsumption(SecondhandMembershipEntitlementRepository.Entitlement entitlement,
                                    boolean revoked, String reason) {
    }

    /**
     * {@code refund.succeeded} 事件侧通知。负载只携带支付单号与退款单号
     * （{@code MoneyEventPayloads.RefundSucceeded}），bizType 由处理器回查支付事实后路由。
     */
    public record RefundSucceededNotice(long tenantId, PublicId paymentOrderId, PublicId refundId) {

        public RefundSucceededNotice {
            Objects.requireNonNull(paymentOrderId, "paymentOrderId");
            Objects.requireNonNull(refundId, "refundId");
        }
    }

    // ------------------------------------------------------------------ 内部

    private SecondhandMembershipEntitlementRepository.Entitlement loadOwn(ActiveTenant actor, PublicId entitlementId) {
        SecondhandMembershipEntitlementRepository.Entitlement entitlement = entitlements.findById(entitlementId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("会员权益不存在: " + entitlementId));
        Invariant.check(entitlement.tenantId() == actor.tenantId(), ErrorCode.TENANT_MISMATCH,
                "会员权益不属于当前租户");
        Invariant.check(entitlement.userId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                "只能操作自己的会员权益");
        return entitlement;
    }
}

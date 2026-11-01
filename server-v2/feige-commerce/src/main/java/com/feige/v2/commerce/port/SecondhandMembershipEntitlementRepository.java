package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手会员权益仓储：PENDING=待支付，PAYMENT_SUCCEEDED 回执激活恰好一次。
 *
 * <p>幂等约束由表上的 {@code uk_entitlement_payment} 承担：一个支付单至多激活一份权益，
 * 渠道重复回调在仓储层就被挡住。{@code findActive} 按 expires_at 过滤——到期即失效，
 * 不依赖后台改写任务。
 */
public interface SecondhandMembershipEntitlementRepository {

    /** @return false 表示支付单已被另一份权益占用（重复开通被唯一键挡住）。 */
    boolean insert(Entitlement entitlement);

    /** 状态 + 版本 CAS：并发激活只有一方成功，落败返回 false。 */
    boolean compareAndSet(Entitlement next, Entitlement.State expectedState, long expectedVersion);

    Optional<Entitlement> findById(PublicId entitlementId);

    Optional<Entitlement> findByPaymentOrderId(long tenantId, PublicId paymentOrderId);

    /** 生效中的会员（ACTIVE 且未到期）；同一用户至多一条。 */
    Optional<Entitlement> findActive(long tenantId, PublicId userId, Instant now);

    /** 同用户当前 PENDING 权益（幂等重放路径复用，避免重复建单）。 */
    Optional<Entitlement> findPending(long tenantId, PublicId userId);

    record Entitlement(PublicId entitlementId, long tenantId, PublicId userId, Plan plan,
                       State state, long priceMinor, String currency, int bonusQuota,
                       Instant startsAt, Instant expiresAt, PublicId paymentOrderId,
                       Instant activatedAt, Instant createdAt, long version) {

        public Entitlement {
            Objects.requireNonNull(entitlementId, "entitlementId");
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(currency, "currency");
            Objects.requireNonNull(createdAt, "createdAt");
            Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "权益缺少租户归属");
            Invariant.check(priceMinor >= 0, ErrorCode.VALIDATION_FAILED, "会员价格不得为负: " + priceMinor);
            Invariant.check(bonusQuota >= 0, ErrorCode.VALIDATION_FAILED, "会员加成额度不得为负: " + bonusQuota);
            Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "权益版本必须从 1 起: " + version);
        }

        /** 周期 + 购买时快照的时长；价格与加成额度在建单时就冻结，配置后改价不影响在途订单。 */
        public record Plan(SecondhandGlobalSettings.PlanCode planCode, int durationDays) {

            public Plan {
                Objects.requireNonNull(planCode, "planCode");
            }
        }

        public enum State {
            /** 已建单未支付。 */
            PENDING,
            /** 支付回执已核，权益生效中。 */
            ACTIVE,
            /** 到期失效（查询侧按时间判定，不依赖后台任务改写）。 */
            EXPIRED,
            /**
             * 退款联动作废（台账 AC-08）：会员费退款成功后由 {@code refund.succeeded} 消费链写入
             * （{@code SecondhandMembershipApplicationService#consumeRefundSucceeded} →
             * {@link Entitlement#revoked}），作废后 {@code findActive}/费率减免立即不再命中。
             * 人工取消暂无路由——该语义出现时必须复用本状态，不得新增迁移。
             */
            CANCELLED
        }

        /** 未支付建单：starts/expires/activation 事实都还不存在。 */
        public static Entitlement pending(PublicId entitlementId, long tenantId, PublicId userId, Plan plan,
                                          long priceMinor, String currency, int bonusQuota, Instant createdAt) {
            return new Entitlement(entitlementId, tenantId, userId, plan, State.PENDING, priceMinor, currency,
                    bonusQuota, null, null, null, null, createdAt, 1L);
        }

        /**
         * 支付回执激活：恰好一次——非 PENDING 的重放被状态校验拒绝。
         * 续费叠加：在旧权益到期时间之后起算，不折损已购时长。
         */
        public Entitlement activate(PublicId paymentOrderId, Instant paidAt, Instant previousExpiresAt) {
            Objects.requireNonNull(paymentOrderId, "paymentOrderId");
            Objects.requireNonNull(paidAt, "paidAt");
            Invariant.check(state == State.PENDING, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "待支付权益才能激活，当前 " + state);
            Instant starts = previousExpiresAt != null && previousExpiresAt.isAfter(paidAt)
                    ? previousExpiresAt : paidAt;
            Instant expires = starts.plusSeconds(plan.durationDays() * 24L * 3600L);
            return new Entitlement(entitlementId, tenantId, userId, plan, State.ACTIVE, priceMinor, currency,
                    bonusQuota, starts, expires, paymentOrderId, paidAt, createdAt, version + 1);
        }

        /**
         * 生效判定（与真仓储 {@code JooqSecondhandMembershipEntitlementRepository.findActive} 同口径）：
         * {@code ACTIVE} 且 {@code expires_at > now}。
         *
         * <p><b>不含 {@code starts_at} 下界</b>：续费叠加（{@link #activate}）会把新权益的
         * {@code starts_at} 放在旧权益到期之后，而"当前生效的权益"按 {@code expires_at} 最大者取
         * （仓储 {@code ORDER BY expires_at DESC LIMIT 1}），故 {@code starts_at} 只作展示/续期对齐用，
         * 不参与生效过滤——内存实现必须与真仓储一致，否则同一个用户在两套实现下会员权益不同。
         */
        public boolean effectiveAt(Instant now) {
            Objects.requireNonNull(now, "now");
            return state == State.ACTIVE && expiresAt != null && expiresAt.isAfter(now);
        }

        /** 激活/绑定的前置：只有待支付权益还能推进。 */
        public boolean activable() {
            return state == State.PENDING;
        }

        /**
         * 退款联动作废（台账 AC-08）：ACTIVE → CANCELLED，只接受生效中的权益。
         *
         * <p>会员费退款意味着这笔钱对应的权益必须同步失效——否则"先拿会员减免下单、再原路退会员费"
         * 等于白拿权益。生产写者是 {@code refund.succeeded} 消费链
         * （{@code SecondhandMembershipApplicationService#consumeRefundSucceeded}，CAS 恰好一次）；
         * PENDING/EXPIRED/CANCELLED 不走本方法：未激活无所谓作废，自然过期与已作废不该被退款重写历史。
         * 激活事实（activatedAt/startsAt/expiresAt/paymentOrderId）保留为对账回链，不清空。
         */
        public Entitlement revoked() {
            if (state != State.ACTIVE) {
                throw new IllegalStateException("只有 ACTIVE 权益可以退款作废，当前 " + state);
            }
            return new Entitlement(entitlementId, tenantId, userId, plan, State.CANCELLED, priceMinor, currency,
                    bonusQuota, startsAt, expiresAt, paymentOrderId, activatedAt, createdAt, version + 1);
        }
    }
}

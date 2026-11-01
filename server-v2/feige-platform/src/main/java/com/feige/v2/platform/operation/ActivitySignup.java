package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code activity_signup} 行（V94；V132 补付费出票三列）：一个人对一个活动的**唯一**报名事实。
 *
 * <p>列对应：{@code id / tenant_id / activity_id / account_id / state / payment_order_id / paid_at /
 * hold_expires_at / checked_in_at / created_at / updated_at / version}，且
 * {@code UNIQUE KEY uk_activity_signup (activity_id, account_id)}。取消后重新报名**复用同一行**。
 *
 * <p>六态与合法迁移：
 * <pre>
 *   （无）          → SIGNED_UP        免费活动报名且抢到座位
 *   （无）          → WAITLISTED       免费活动满员，进候补队列
 *   （无）          → PENDING_PAYMENT  付费活动报名：锁座待支付（V132，计入占座数）
 *   PENDING_PAYMENT → SIGNED_UP        支付回调确认（paid_at + payment_order_id 落定）
 *   PENDING_PAYMENT → EXPIRED          锁座超时未支付，清扫器释放座位
 *   PENDING_PAYMENT → CANCELLED        用户取消锁座单（若随后渠道仍收款，事件侧自动退款）
 *   SIGNED_UP       → CANCELLED        取消，释放座位（可能触发候补递补；付费单原路退款）
 *   WAITLISTED      → CANCELLED        退出候补
 *   SIGNED_UP       → CHECKED_IN       主办方核验签到（终态，不可再取消）
 *   CANCELLED/EXPIRED → PENDING_PAYMENT|WAITLISTED   重新报名（按活动票价选择路径）
 * </pre>
 *
 * <p><b>CHECKED_IN 是终态</b>：已到场的人再"取消报名"没有语义，服务层拒成 409 而不是静默接受。
 * <b>WAITLISTED 不能直接签到</b>：候补没占过座，直接置 CHECKED_IN 会让占座数与会场人数对不上。
 *
 * <p><b>CANCELLED/EXPIRED 就是已出票权益的作废态（台账 AC-08 活动面取证结论）</b>：付费报名行
 * 本身就是"票"，取消时交付层在同一事务里登记原路退款，行落 CANCELLED——退款受理与票据作废
 * 原子成立；核销路由 {@code checkIn} 对 CANCELLED/EXPIRED 显式 409，晚到支付的自动退款也只发生在
 * 非 PENDING_PAYMENT 行上。所以"退款成功 → 票不可再核销"由状态机天然保证，不需要另设作废状态。
 * 另有开场时间闸（{@code Activity#cancelOpenAt}，台账 V-15）：开场后取消/退票在入口即被拒。
 *
 * <p><b>PENDING_PAYMENT 占座</b>：付费报名一落行就占用一个座位（{@code signed_up_count}），
 * 支付只是确认这笔交易；超时未付由 {@code hold_expires_at} 驱动释座。这样"付了钱但卖完了"
 * 不可能发生——座位在收银台弹出之前就已经归用户。
 *
 * <p>占座数不在这张表上：{@code activity.signed_up_count} 是裁决列，本类只表达单行事实。
 */
public record ActivitySignup(
        PublicId id,
        long tenantId,
        PublicId activityId,
        PublicId accountId,
        String state,
        PublicId paymentOrderId,
        Instant paidAt,
        Instant holdExpiresAt,
        Instant checkedInAt,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static final String SIGNED_UP = "SIGNED_UP";
    public static final String WAITLISTED = "WAITLISTED";
    public static final String CANCELLED = "CANCELLED";
    public static final String CHECKED_IN = "CHECKED_IN";
    public static final String PENDING_PAYMENT = "PENDING_PAYMENT";
    public static final String EXPIRED = "EXPIRED";

    /** 全部可写值。契约 {@code ActivitySignupState} 与本集合逐字同名。 */
    public static final Set<String> STATES = Set.of(SIGNED_UP, WAITLISTED, CANCELLED, CHECKED_IN,
            PENDING_PAYMENT, EXPIRED);

    public ActivitySignup {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(activityId, "activityId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (!STATES.contains(state)) {
            throw new IllegalArgumentException("报名状态非法: " + state);
        }
        if (CHECKED_IN.equals(state) != (checkedInAt != null)) {
            throw new IllegalArgumentException("checked_in_at 只在 CHECKED_IN 有值，当前 state=" + state
                    + " checkedInAt=" + checkedInAt);
        }
        if (PENDING_PAYMENT.equals(state) && holdExpiresAt == null) {
            throw new IllegalArgumentException("PENDING_PAYMENT 必须有锁座截止 hold_expires_at");
        }
        if (paidAt != null && paymentOrderId == null) {
            throw new IllegalArgumentException("paid_at 必须伴随 payment_order_id");
        }
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenant_id 必须为正: " + tenantId);
        }
    }

    /**
     * 免费活动首次报名。落 WAITLISTED 起步、抢到座位后再提升为 SIGNED_UP——顺序是刻意的：
     * 报名行先落，占座裁决后做，这样"占座成功但报名行写失败"不可能发生（反过来会漏座）。
     */
    public static ActivitySignup waitlisted(PublicId id, long tenantId, PublicId activityId, PublicId accountId,
                                            Instant now) {
        return new ActivitySignup(id, tenantId, activityId, accountId, WAITLISTED, null, null, null, null,
                now, now, 1L);
    }

    /**
     * 付费活动首次报名：直接锁座待支付（座位已由服务层在同一事务里抢占）。
     * {@code holdExpiresAt} 是锁座截止，支付意图创建后会被改写成支付单的过期时刻。
     */
    public static ActivitySignup pendingPayment(PublicId id, long tenantId, PublicId activityId,
                                                PublicId accountId, Instant holdExpiresAt, Instant now) {
        Objects.requireNonNull(holdExpiresAt, "holdExpiresAt");
        return new ActivitySignup(id, tenantId, activityId, accountId, PENDING_PAYMENT, null, null,
                holdExpiresAt, null, now, now, 1L);
    }

    /** 是否占着座（计入 {@code activity.signed_up_count}）。候补与已取消/失效都不占，待支付占。 */
    public boolean occupiesSeat() {
        return SIGNED_UP.equals(state) || CHECKED_IN.equals(state) || PENDING_PAYMENT.equals(state);
    }

    /** 是否还在队列里（占座、候补或待支付），即"这个用户当前算报名成功"。 */
    public boolean active() {
        return SIGNED_UP.equals(state) || WAITLISTED.equals(state) || CHECKED_IN.equals(state)
                || PENDING_PAYMENT.equals(state);
    }

    /** 候补递补：WAITLISTED → SIGNED_UP。 */
    public ActivitySignup promoted(Instant now) {
        if (!WAITLISTED.equals(state)) {
            throw new IllegalStateException("只有 WAITLISTED 可以递补为 SIGNED_UP，当前 " + state);
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, SIGNED_UP, paymentOrderId, paidAt,
                holdExpiresAt, null, createdAt, now, version + 1);
    }

    /**
     * 取消报名。已签到的行不可取消（终态）。支付事实保留为退款/对账回链。
     *
     * <p>对付费票本方法就是<b>票据作废</b>：落 CANCELLED 后核销路由拒绝本票（见类注释），
     * 退款由交付层在本行同事务登记（台账 AC-08）。开场后的取消在应用服务入口即被
     * 时间闸拒绝（{@code Activity#cancelOpenAt}），到不了这里。
     */
    public ActivitySignup cancelled(Instant now) {
        if (CHECKED_IN.equals(state)) {
            throw new IllegalStateException("已签到的报名不能取消，当前 " + state);
        }
        if (CANCELLED.equals(state)) {
            throw new IllegalStateException("报名已经是取消态");
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, CANCELLED, paymentOrderId, paidAt,
                holdExpiresAt, null, createdAt, now, version + 1);
    }

    /** 取消后重新报名（免费）：回到 WAITLISTED，再由占座裁决决定是否提升。清空历史支付回链。 */
    public ActivitySignup revived(Instant now) {
        if (!CANCELLED.equals(state) && !EXPIRED.equals(state)) {
            throw new IllegalStateException("只有 CANCELLED/EXPIRED 可以重新报名，当前 " + state);
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, WAITLISTED, null, null, null, null,
                createdAt, now, version + 1);
    }

    /** 取消/失效后重新报名（付费）：重新锁座待支付。上一笔支付可能已关闭，回链一并清空。 */
    public ActivitySignup reopenedForPayment(Instant holdExpiresAt, Instant now) {
        Objects.requireNonNull(holdExpiresAt, "holdExpiresAt");
        if (!CANCELLED.equals(state) && !EXPIRED.equals(state)) {
            throw new IllegalStateException("只有 CANCELLED/EXPIRED 可以重新发起支付，当前 " + state);
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, PENDING_PAYMENT, null, null,
                holdExpiresAt, null, createdAt, now, version + 1);
    }

    /** 绑定支付意图：锁座截止跟随支付单过期时刻，避免座位先于支付单释放。 */
    public ActivitySignup paymentAttached(PublicId paymentOrderId, Instant holdExpiresAt, Instant now) {
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        Objects.requireNonNull(holdExpiresAt, "holdExpiresAt");
        if (!PENDING_PAYMENT.equals(state)) {
            throw new IllegalStateException("只有 PENDING_PAYMENT 可以绑定支付意图，当前 " + state);
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, PENDING_PAYMENT, paymentOrderId, paidAt,
                holdExpiresAt, null, createdAt, now, version + 1);
    }

    /** 支付回调确认：PENDING_PAYMENT → SIGNED_UP（座位自报名起就一直持有，不需要再抢）。 */
    public ActivitySignup confirmed(PublicId paymentOrderId, Instant paidAt, Instant now) {
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        Objects.requireNonNull(paidAt, "paidAt");
        if (!PENDING_PAYMENT.equals(state)) {
            throw new IllegalStateException("只有 PENDING_PAYMENT 可以确认支付，当前 " + state);
        }
        if (this.paymentOrderId != null && !this.paymentOrderId.equals(paymentOrderId)) {
            throw new IllegalStateException("报名已绑定支付单 " + this.paymentOrderId + "，不接受 " + paymentOrderId);
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, SIGNED_UP, paymentOrderId, paidAt,
                holdExpiresAt, null, createdAt, now, version + 1);
    }

    /** 锁座超时：PENDING_PAYMENT → EXPIRED。座位由服务层在同一事务释放。 */
    public ActivitySignup expiredHold(Instant now) {
        if (!PENDING_PAYMENT.equals(state)) {
            return this;
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, EXPIRED, paymentOrderId, paidAt,
                holdExpiresAt, null, createdAt, now, version + 1);
    }

    /** 签到：只有占着座的报名可以核验，且重复扫码幂等（已是 CHECKED_IN 时返回自身）。 */
    public ActivitySignup checkedIn(Instant now) {
        if (CHECKED_IN.equals(state)) {
            return this;
        }
        if (!SIGNED_UP.equals(state)) {
            throw new IllegalStateException("只有 SIGNED_UP 可以签到，当前 " + state
                    + (WAITLISTED.equals(state) ? "（候补未占座，不能签到）" : ""));
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, CHECKED_IN, paymentOrderId, paidAt,
                holdExpiresAt, now, createdAt, now, version + 1);
    }
}

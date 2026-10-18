package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code activity_signup} 行（V94）：一个人对一个活动的**唯一**报名事实。
 *
 * <p>列对应：{@code id / tenant_id / activity_id / account_id / state / checked_in_at /
 * created_at / updated_at / version}，且 {@code UNIQUE KEY uk_activity_signup (activity_id, account_id)}。
 * 取消后重新报名**复用同一行**（状态改回），不插新行——否则"一人一活动一行"的唯一键会挡住第二次报名，
 * 或者要靠删行来实现取消，把"取消过"这段历史一起抹掉。
 *
 * <p>四态与合法迁移：
 * <pre>
 *   （无）      → SIGNED_UP   报名且抢到座位
 *   （无）      → WAITLISTED  报名但满员，进候补队列
 *   SIGNED_UP   → CANCELLED   取消，释放座位（可能触发候补递补）
 *   WAITLISTED  → CANCELLED   退出候补
 *   SIGNED_UP   → CHECKED_IN  主办方核验签到（终态，不可再取消）
 *   CANCELLED   → SIGNED_UP / WAITLISTED   重新报名
 * </pre>
 *
 * <p><b>CHECKED_IN 是终态</b>：已到场的人再"取消报名"没有语义，服务层拒成 409 而不是静默接受。
 * <b>WAITLISTED 不能直接签到</b>：候补没占过座，直接置 CHECKED_IN 会让占座数与会场人数对不上。
 *
 * <p>占座数不在这张表上：{@code activity.signed_up_count} 是裁决列，本类只表达单行事实。
 */
public record ActivitySignup(
        PublicId id,
        long tenantId,
        PublicId activityId,
        PublicId accountId,
        String state,
        Instant checkedInAt,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static final String SIGNED_UP = "SIGNED_UP";
    public static final String WAITLISTED = "WAITLISTED";
    public static final String CANCELLED = "CANCELLED";
    public static final String CHECKED_IN = "CHECKED_IN";

    /** 全部可写值。契约 {@code ActivitySignupState} 与本集合逐字同名。 */
    public static final Set<String> STATES = Set.of(SIGNED_UP, WAITLISTED, CANCELLED, CHECKED_IN);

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
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenant_id 必须为正: " + tenantId);
        }
    }

    /**
     * 首次报名。落 WAITLISTED 起步、抢到座位后再提升为 SIGNED_UP——顺序是刻意的：
     * 报名行先落，占座裁决后做，这样"占座成功但报名行写失败"不可能发生（反过来会漏座）。
     * 见 {@code ActivitySignupApplicationService#signup} 的顺序说明。
     */
    public static ActivitySignup waitlisted(PublicId id, long tenantId, PublicId activityId, PublicId accountId,
                                            Instant now) {
        return new ActivitySignup(id, tenantId, activityId, accountId, WAITLISTED, null, now, now, 1L);
    }

    /** 是否占着座（计入 {@code activity.signed_up_count}）。候补与已取消都不占。 */
    public boolean occupiesSeat() {
        return SIGNED_UP.equals(state) || CHECKED_IN.equals(state);
    }

    /** 是否还在队列里（占座或候补），即"这个用户当前算报名成功"。 */
    public boolean active() {
        return SIGNED_UP.equals(state) || WAITLISTED.equals(state) || CHECKED_IN.equals(state);
    }

    /** 候补递补：WAITLISTED → SIGNED_UP。 */
    public ActivitySignup promoted(Instant now) {
        if (!WAITLISTED.equals(state)) {
            throw new IllegalStateException("只有 WAITLISTED 可以递补为 SIGNED_UP，当前 " + state);
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, SIGNED_UP, null, createdAt, now, version + 1);
    }

    /** 取消报名。已签到的行不可取消（终态）。 */
    public ActivitySignup cancelled(Instant now) {
        if (CHECKED_IN.equals(state)) {
            throw new IllegalStateException("已签到的报名不能取消，当前 " + state);
        }
        if (CANCELLED.equals(state)) {
            throw new IllegalStateException("报名已经是取消态");
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, CANCELLED, null, createdAt, now, version + 1);
    }

    /** 取消后重新报名：回到 WAITLISTED，再由占座裁决决定是否提升。 */
    public ActivitySignup revived(Instant now) {
        if (!CANCELLED.equals(state)) {
            throw new IllegalStateException("只有 CANCELLED 可以重新报名，当前 " + state);
        }
        return new ActivitySignup(id, tenantId, activityId, accountId, WAITLISTED, null, createdAt, now, version + 1);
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
        return new ActivitySignup(id, tenantId, activityId, accountId, CHECKED_IN, now, createdAt, now, version + 1);
    }
}

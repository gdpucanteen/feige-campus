package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * {@code activity} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / title / body_ciphertext / kind / capacity / waitlist_capacity /
 * fee_minor / currency / start_at / end_at / signup_deadline_at / state / version}。
 *
 * <p>契约 {@code AdminActivityState} 与列声明域同词（{@code DRAFT/OPEN/FULL/CLOSED/CANCELLED/SETTLED}）。
 * 建单入口没有 kind 入参，缺省 SIGNUP（报名型）——表上其余 kind（PARTY/BOUNTY/CLOCK_IN/LOTTERY）
 * 各有专属事实（抽奖轮次/组局/打卡规则），不该从通用建单口混进来。
 * location 与 coverMediaId 在表上没有列：服务端对非空值响亮拒绝，不静默吞。
 */
public record Activity(
        PublicId id,
        long tenantId,
        String title,
        String description,
        String kind,
        int capacity,
        int waitlistCapacity,
        int signedUpCount,
        Money fee,
        Instant startsAt,
        Instant endsAt,
        Instant signupDeadlineAt,
        String state,
        long version) {

    public static final String KIND_SIGNUP = "SIGNUP";
    public static final String STATE_DRAFT = "DRAFT";
    public static final String STATE_OPEN = "OPEN";
    public static final String STATE_FULL = "FULL";
    public static final String STATE_CLOSED = "CLOSED";
    public static final String STATE_CANCELLED = "CANCELLED";
    public static final String STATE_SETTLED = "SETTLED";

    /**
     * {@code capacity = 0} 表示<b>不限名额</b>，不是"0 个座位"。
     *
     * <p>建单入口 {@code capacity} 缺省为 0（契约允许 0~100000），若把 0 读成"零座位"，
     * 任何没填名额的活动都无人可报——那不是校验，是故障。所以"是否满员"必须写成
     * {@code hasSeatLimit() && signedUpCount >= capacity}，不能简化成 {@code signedUpCount >= capacity}。
     *
     * <p>同一口径用在 {@code waitlistCapacity}：0 表示候补不限长度。
     */
    public static final int UNLIMITED_CAPACITY = 0;

    public Activity {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(fee, "fee");
        Objects.requireNonNull(state, "state");
        if (!java.util.Set.of(KIND_SIGNUP, "PARTY", "BOUNTY", "CLOCK_IN", "LOTTERY").contains(kind)) {
            throw new IllegalArgumentException("活动 kind 非法: " + kind);
        }
        if (capacity < 0 || capacity > 100_000) {
            throw new IllegalArgumentException("capacity 必须落在 0~100000: " + capacity);
        }
        if (signedUpCount < 0) {
            throw new IllegalArgumentException("signed_up_count 不得为负: " + signedUpCount);
        }
        if (hasSeatLimit(capacity) && signedUpCount > capacity) {
            // 占座数越过容量是"事实与规则打架"，不能静默当成满员：继续跑下去，
            // 取消一个座位就能让占座数回到容量以内，把一次真实的超卖永久洗白
            throw new IllegalArgumentException("占座数 " + signedUpCount + " 超过容量 " + capacity);
        }
        if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)) {
            throw new IllegalArgumentException("活动起止时间非法");
        }
        if (fee.minor() < 0) {
            throw new IllegalArgumentException("活动票价不得为负");
        }
    }

    /**
     * 建单入口：恒 OPEN（报名型活动"建单即开报"）。调用方必须保证 {@code startsAt} 在未来——
     * 对已开始的时段开放报名没有意义，服务入口（{@code ActivityApplicationService}）对过去的
     * 起期响亮拒绝；后续 FULL/CLOSED/CANCELLED/SETTLED 由报名与结算用例推进。
     */
    public static Activity create(PublicId id, long tenantId, String title, String description, int capacity,
                                  int waitlistCapacity, Money fee, Instant startsAt, Instant endsAt,
                                  Instant signupDeadlineAt, Instant now) {
        if (!startsAt.isAfter(now)) {
            throw new IllegalArgumentException("活动开始时间必须在未来");
        }
        if (signupDeadlineAt != null && signupDeadlineAt.isAfter(endsAt)) {
            throw new IllegalArgumentException("报名截止不能晚于活动结束");
        }
        return new Activity(id, tenantId, title, description, KIND_SIGNUP, capacity, waitlistCapacity, 0, fee,
                startsAt, endsAt, signupDeadlineAt, STATE_OPEN, 1L);
    }

    /** 容量是否为"有限名额"。0 = 不限（见 {@link #UNLIMITED_CAPACITY}）。 */
    public static boolean hasSeatLimit(int capacity) {
        return capacity > UNLIMITED_CAPACITY;
    }

    public boolean hasSeatLimit() {
        return hasSeatLimit(capacity);
    }

    /** 是否已满员：只在有限名额时成立；不限名额的活动永远不满。 */
    public boolean full() {
        return hasSeatLimit() && signedUpCount >= capacity;
    }

    /** 剩余座位；不限名额返回 {@link Integer#MAX_VALUE}（调用方必须先用 {@link #hasSeatLimit()} 判断）。 */
    public int seatsRemaining() {
        return hasSeatLimit() ? Math.max(0, capacity - signedUpCount) : Integer.MAX_VALUE;
    }

    /** 报名是否还开着：状态在 OPEN/FULL，且未过报名截止、未到开始时刻。 */
    public boolean signupOpenAt(Instant now) {
        if (!STATE_OPEN.equals(state) && !STATE_FULL.equals(state)) {
            return false;
        }
        Instant deadline = signupDeadlineAt == null ? startsAt : signupDeadlineAt;
        return now.isBefore(deadline);
    }

    /** 报名截止时刻（缺省 = 活动开始时刻，与 {@code signupOpenAt} 同源，避免两处各写一份）。 */
    public Instant signupClosesAt() {
        return signupDeadlineAt == null ? startsAt : signupDeadlineAt;
    }

    /**
     * 取消退票闸（台账 V-15）：开场时刻之后不接受取消报名/退票，开场前一律放行。
     *
     * <p><b>边界语义（含/不含）</b>：{@code now == startsAt} 视为<b>已开场</b>，取消被拒——
     * 与 {@link #signupOpenAt} 的 {@code isBefore} 同一口径（截止时刻自身属于"已截止"），
     * 两个闸不会在边界上互相矛盾。
     *
     * <p>修复前取消只有状态闸（CANCELLED/CHECKED_IN），{@code startsAt} 不参与判定，
     * 付费出票后"看完再全额退"成立；判定因此写在聚合内，应用服务只做错误码映射。
     * 阶梯手续费是后续迭代，本闸只表达"开场即停退、名单冻结"。
     */
    public boolean cancelOpenAt(Instant now) {
        Objects.requireNonNull(now, "now");
        return now.isBefore(startsAt);
    }

    /**
     * 状态收敛到"事实应有的样子"：满员 → FULL，未满 → OPEN。用于占座/释放座位之后。
     *
     * <p>为什么由派生而不是由调用方指定：FULL 只是 {@code signedUpCount vs capacity} 的一个投影，
     * 让调用方传状态就等于允许"占座数和状态各说各话"。这里幂等，重复调用无副作用。
     */
    public Activity reconciled() {
        if (!STATE_OPEN.equals(state) && !STATE_FULL.equals(state)) {
            return this;
        }
        String target = full() ? STATE_FULL : STATE_OPEN;
        return target.equals(state) ? this : withState(target);
    }

    /**
     * 过期闭：过了报名截止（或已开场的活动）从 OPEN/FULL 落到 CLOSED。
     *
     * <p>这是"过期仍显示报名中"的正面修法：状态由时间事实推进，不靠人去点。
     * SETTLED 不在这里——结算要有资金出口，属未交付能力（见执行文档 CT-A1 的边界说明）。
     */
    public Activity closedIfExpired(Instant now) {
        if (!STATE_OPEN.equals(state) && !STATE_FULL.equals(state)) {
            return this;
        }
        return now.isBefore(signupClosesAt()) ? this : withState(STATE_CLOSED);
    }

    private Activity withState(String target) {
        return new Activity(id, tenantId, title, description, kind, capacity, waitlistCapacity, signedUpCount,
                fee, startsAt, endsAt, signupDeadlineAt, target, version + 1);
    }
}

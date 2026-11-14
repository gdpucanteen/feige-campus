package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * {@code activity} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / title / body_ciphertext / location / cover_media_id / kind /
 * capacity / waitlist_capacity / fee_minor / currency / start_at / end_at / signup_deadline_at / state / version /
 * settled_at}。
 *
 * <p>契约 {@code AdminActivityState} 与列声明域同词（{@code DRAFT/OPEN/FULL/CLOSED/CANCELLED/SETTLED}）。
 * 建单入口没有 kind 入参，缺省 SIGNUP（报名型）——表上其余 kind（PARTY/BOUNTY/CLOCK_IN/LOTTERY）
 * 各有专属事实（抽奖轮次/组局/打卡规则），不该从通用建单口混进来。
 * {@code location} 自 V155 起、{@code coverMediaId} 自 V158 起是真实列（均可空）；封面只存媒体 UUID，
 * 用户端按 mediaId 现签短时效 URL（签名地址不落库）。{@code settledAt} 自 V161 起是真实列：
 * 只有 {@code state=SETTLED} 的封账活动有值，是"何时结的账"的唯一事实来源。
 */
public record Activity(
        PublicId id,
        long tenantId,
        String title,
        String description,
        String location,
        String kind,
        int capacity,
        int waitlistCapacity,
        int signedUpCount,
        Money fee,
        Instant startsAt,
        Instant endsAt,
        Instant signupDeadlineAt,
        String state,
        long version,
        PublicId coverMediaId,
        Instant settledAt) {

    public static final String KIND_SIGNUP = "SIGNUP";
    /** 与契约 {@code description.maxLength} 同值：活动正文（加密落 body_ciphertext）。 */
    public static final int MAX_DESCRIPTION_CHARS = 20_000;
    /** 与 {@code activity.location} 列宽、契约 {@code location.maxLength} 同值。 */
    public static final int MAX_LOCATION_CHARS = 200;
    /** 与契约 {@code title.maxLength} 同值。 */
    public static final int MAX_TITLE_CHARS = 120;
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
        if (STATE_SETTLED.equals(state) != (settledAt != null)) {
            // 结算时刻与状态必须同进同退：SETTLED 却没有时刻=无法回答"何时结的账"；
            // 非 SETTLED 却带时刻=一次没有发生的结算被写进了行里
            throw new IllegalArgumentException("settled_at 只与 SETTLED 同现，当前 state=" + state
                    + " settledAt=" + settledAt);
        }
        if (location != null && location.length() > MAX_LOCATION_CHARS) {
            // 列宽 200 与契约 maxLength 200 同值：超长的地点是请求错误，不该在 INSERT 时炸成 500
            throw new IllegalArgumentException("活动地点 长度不得超过 " + MAX_LOCATION_CHARS);
        }
        if (title.length() > MAX_TITLE_CHARS) {
            throw new IllegalArgumentException("活动标题 长度不得超过 " + MAX_TITLE_CHARS);
        }
        if (description != null && description.length() > MAX_DESCRIPTION_CHARS) {
            throw new IllegalArgumentException("活动正文 长度不得超过 " + MAX_DESCRIPTION_CHARS);
        }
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
    public static Activity create(PublicId id, long tenantId, String title, String description, String location,
                                  int capacity, int waitlistCapacity, Money fee, Instant startsAt, Instant endsAt,
                                  Instant signupDeadlineAt, Instant now, PublicId coverMediaId) {
        if (!startsAt.isAfter(now)) {
            throw new IllegalArgumentException("活动开始时间必须在未来");
        }
        if (signupDeadlineAt != null && signupDeadlineAt.isAfter(endsAt)) {
            throw new IllegalArgumentException("报名截止不能晚于活动结束");
        }
        String place = location == null || location.isBlank() ? null : location.trim();
        return new Activity(id, tenantId, title, description, place, KIND_SIGNUP, capacity, waitlistCapacity, 0, fee,
                startsAt, endsAt, signupDeadlineAt, STATE_OPEN, 1L, coverMediaId, null);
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
     * 结算不在这里——CLOSED 只是"报名关了"，是否封账由 {@link #settled} 在活动真正结束后单独推进。
     */
    public Activity closedIfExpired(Instant now) {
        if (!STATE_OPEN.equals(state) && !STATE_FULL.equals(state)) {
            return this;
        }
        return now.isBefore(signupClosesAt()) ? this : withState(STATE_CLOSED);
    }

    /**
     * 编辑入口（V158/V161）：只允许改"文案三格 + 封面"——标题、正文、地点、封面。
     *
     * <p>为什么不动时间/容量/票价：这三格是用户已经据此报名的承诺条件，改它们等于单方面变更
     * 已成立的报名关系（且可能已经收款）；本迭代没有"变更通知/退款"链路，宁可 409 也不静默改。
     * 文案修正（错别字、地点写清楚、补充说明）与封面换图不改变承诺本身，因此随时可改。
     * 封面传 {@code null} 即清空（PUT 是完整替换语义，不是"缺席=不改"）。
     */
    public Activity withCopy(String editedTitle, String editedDescription, String editedLocation,
                             PublicId editedCoverMediaId) {
        Objects.requireNonNull(editedTitle, "title");
        if (STATE_SETTLED.equals(state)) {
            // 结算是封账：名单与文案都进入只读，改标题会让"结算快照"与页面上的活动对不上
            throw new IllegalStateException("已结算活动不可再编辑");
        }
        String place = editedLocation == null || editedLocation.isBlank() ? null : editedLocation.trim();
        return new Activity(id, tenantId, editedTitle, editedDescription, place, kind, capacity, waitlistCapacity,
                signedUpCount, fee, startsAt, endsAt, signupDeadlineAt, state, version, editedCoverMediaId, settledAt);
    }

    /**
     * 管理端取消（V159）：只允许在开场前把 OPEN/FULL 落到 CANCELLED。
     *
     * <p>开场后不再允许取消：此时名单已冻结、可能已有签到，取消整场等于单方面作废已履行的服务。
     * 已结算（SETTLED）与已取消是终态，重复调用由服务层做幂等返回，这里抛状态错误。
     */
    public Activity cancelled() {
        if (STATE_CANCELLED.equals(state)) {
            return this;
        }
        if (!STATE_OPEN.equals(state) && !STATE_FULL.equals(state)) {
            throw new IllegalStateException("只有 OPEN/FULL 可以取消，当前 " + state);
        }
        return withState(STATE_CANCELLED, null);
    }

    /**
     * 结算封账（V161）：活动真正结束之后，把 OPEN/FULL/CLOSED 落到 SETTLED 并记下结算时刻。
     *
     * <p>为什么必须 {@code now >= endsAt}：结算是"这场活动已经办完"的确认，不是取消。
     * 提前结算会让一场仍在进行的活动失去报名/签到能力，等于用状态字段伪造结束事实。
     * 为什么 CANCELLED 不能再结算：取消已经逐笔作废报名并发起退款，再结一次账会把两份互斥事实叠加。
     * 待支付锁座由应用服务在调用本方法前拒掉——聚合不知道支付事实，只负责状态与时刻。
     *
     * <p>幂等：已 SETTLED 原样返回，不推进版本。
     */
    public Activity settled(Instant now) {
        Objects.requireNonNull(now, "now");
        if (STATE_SETTLED.equals(state)) {
            return this;
        }
        if (STATE_CANCELLED.equals(state)) {
            throw new IllegalStateException("已取消活动不可结算");
        }
        if (STATE_DRAFT.equals(state)) {
            throw new IllegalStateException("未开放活动不可结算");
        }
        if (now.isBefore(endsAt)) {
            throw new IllegalStateException("活动尚未结束，不能结算");
        }
        return withState(STATE_SETTLED, now);
    }

    /** 仓储乐观锁回写后，服务层返回的实体版本号随行 +1。 */
    public Activity withVersion(long nextVersion) {
        return new Activity(id, tenantId, title, description, location, kind, capacity, waitlistCapacity,
                signedUpCount, fee, startsAt, endsAt, signupDeadlineAt, state, nextVersion, coverMediaId, settledAt);
    }

    private Activity withState(String target) {
        return withState(target, settledAt);
    }

    private Activity withState(String target, Instant nextSettledAt) {
        return new Activity(id, tenantId, title, description, location, kind, capacity, waitlistCapacity, signedUpCount,
                fee, startsAt, endsAt, signupDeadlineAt, target, version + 1, coverMediaId, nextSettledAt);
    }
}

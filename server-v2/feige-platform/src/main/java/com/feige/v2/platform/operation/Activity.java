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
        return new Activity(id, tenantId, title, description, KIND_SIGNUP, capacity, waitlistCapacity, fee,
                startsAt, endsAt, signupDeadlineAt, STATE_OPEN, 1L);
    }
}

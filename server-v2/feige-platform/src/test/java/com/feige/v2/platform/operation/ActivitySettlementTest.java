package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.ActivitySignupTest.FakeActivities;
import com.feige.v2.platform.operation.ActivitySignupTest.FakeSignups;
import com.feige.v2.platform.port.ActivitySignupRepository.SignupCounts;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V161 验收：活动结算不是"把 state 改成 SETTLED"，而是四道闸 + 一份封账快照。
 *
 * <p>钉住五条：
 * <ol>
 *   <li>活动未结束不能结算（提前结算=用状态伪造结束事实）；</li>
 *   <li>还有 PENDING_PAYMENT 锁座不能结算（那些座位随时可能变成有效票）；</li>
 *   <li>已取消不能结算（取消已作废报名并发起退款，两份互斥事实不能叠加）；</li>
 *   <li>结算落真实 {@code settledAt}，回执计数与报名行逐类一致；</li>
 *   <li>重复结算幂等：不推进版本、不重复写审计。</li>
 * </ol>
 */
@DisplayName("活动结算：时间闸 / 锁座闸 / 取消闸 / 封账快照 / 幂等")
class ActivitySettlementTest {

    private static final Instant T0 = Instant.parse("2026-11-09T02:00:00Z");
    private static final long SCHOOL = V2PlatformTestFakes.SCHOOL_A;

    private FakeActivities activities;
    private FakeSignups signups;
    private V2PlatformTestFakes.FakeAudit audit;
    private ActivitySettlementApplicationService service;
    private ActiveTenant admin;

    @BeforeEach
    void setUp() {
        activities = new FakeActivities();
        signups = new FakeSignups(activities);
        audit = new V2PlatformTestFakes.FakeAudit();
        service = new ActivitySettlementApplicationService(activities, signups, audit, TimeProvider.fixed(T0));
        admin = new ActiveTenant(V2PlatformTestFakes.id(), SCHOOL, SCHOOL, ActorRole.SCHOOL_ADMIN, 1L,
                java.util.Set.of());
    }

    @Test
    @DisplayName("结束后 CLOSED → SETTLED：落 settledAt 并返回六类计数")
    void settlesClosedActivityAfterEndAndReturnsSnapshot() {
        PublicId activityId = closedActivity(T0.minusSeconds(3600));
        putSignup(activityId, ActivitySignup.SIGNED_UP);
        putSignup(activityId, ActivitySignup.CHECKED_IN);
        putSignup(activityId, ActivitySignup.WAITLISTED);
        putSignup(activityId, ActivitySignup.CANCELLED);
        putSignup(activityId, ActivitySignup.EXPIRED);

        ActivitySettlementApplicationService.SettlementReceipt receipt = service.settle(admin, activityId);

        assertThat(receipt.activity().state()).isEqualTo(Activity.STATE_SETTLED);
        assertThat(receipt.activity().settledAt()).isEqualTo(T0);
        assertThat(receipt.activity().version()).isEqualTo(2L);
        assertThat(receipt.counts()).isEqualTo(new SignupCounts(1, 1, 1, 1, 1, 0));
        assertThat(receipt.counts().total()).isEqualTo(5);
        assertThat(activities.rows.get(activityId).state()).as("状态真落库").isEqualTo(Activity.STATE_SETTLED);
        assertThat(activities.rows.get(activityId).settledAt()).isEqualTo(T0);
        assertThat(audit.entries).hasSize(1);
        assertThat(audit.entries.get(0).action()).isEqualTo("ACTIVITY_SETTLE");
    }

    @Test
    @DisplayName("结束时刻未到：409，状态与版本都不动")
    void rejectsBeforeEnd() {
        PublicId activityId = closedActivity(T0.plusSeconds(60));

        assertThatThrownBy(() -> service.settle(admin, activityId))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CONFLICT);
        assertThat(activities.rows.get(activityId).state()).isEqualTo(Activity.STATE_CLOSED);
        assertThat(activities.rows.get(activityId).version()).isEqualTo(1L);
        assertThat(audit.entries).isEmpty();
    }

    @Test
    @DisplayName("仍有待支付锁座：409，不能把可能变成有效票的座位封成不存在")
    void rejectsWithPendingPaymentHold() {
        PublicId activityId = closedActivity(T0.minusSeconds(3600));
        putSignup(activityId, ActivitySignup.PENDING_PAYMENT);

        assertThatThrownBy(() -> service.settle(admin, activityId))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.settle(admin, activityId))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("待支付锁座");
        assertThat(activities.rows.get(activityId).state()).isEqualTo(Activity.STATE_CLOSED);
    }

    @Test
    @DisplayName("已取消活动：409，取消与结算两份互斥事实不能叠加")
    void rejectsCancelledActivity() {
        PublicId activityId = V2PlatformTestFakes.id();
        activities.rows.put(activityId, new Activity(activityId, SCHOOL, "校园歌手大赛", null, null,
                Activity.KIND_SIGNUP, 20, 0, 0, Money.ofMinor(0, "CNY"),
                T0.minusSeconds(7200), T0.minusSeconds(3600), T0.minusSeconds(3600),
                Activity.STATE_CANCELLED, 1L, null, null));

        assertThatThrownBy(() -> service.settle(admin, activityId))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.settle(admin, activityId))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("已取消");
        assertThat(audit.entries).isEmpty();
    }

    @Test
    @DisplayName("重复结算幂等：不推进版本、不重复写审计、回执仍是同一份快照")
    void repeatedSettlementIsIdempotent() {
        PublicId activityId = closedActivity(T0.minusSeconds(3600));
        ActivitySignup checkedIn = signup(activityId, ActivitySignup.CHECKED_IN);
        signups.rows.put(checkedIn.id(), checkedIn);

        ActivitySettlementApplicationService.SettlementReceipt first = service.settle(admin, activityId);
        ActivitySettlementApplicationService.SettlementReceipt second = service.settle(admin, activityId);

        assertThat(second.activity().state()).isEqualTo(Activity.STATE_SETTLED);
        assertThat(second.activity().version()).as("重放不推进版本").isEqualTo(first.activity().version());
        assertThat(second.activity().settledAt()).isEqualTo(first.activity().settledAt());
        assertThat(second.counts()).isEqualTo(first.counts());
        assertThat(audit.entries).as("重放不重复写审计").hasSize(1);
    }

    @Test
    @DisplayName("跨校活动一律 404：不泄露别校有没有这个活动")
    void crossTenantIsNotFound() {
        PublicId activityId = V2PlatformTestFakes.id();
        activities.rows.put(activityId, new Activity(activityId, SCHOOL + 1, "别校活动", null, null,
                Activity.KIND_SIGNUP, 10, 0, 0, Money.ofMinor(0, "CNY"),
                T0.minusSeconds(7200), T0.minusSeconds(3600), T0.minusSeconds(3600),
                Activity.STATE_CLOSED, 1L, null, null));

        assertThatThrownBy(() -> service.settle(admin, activityId))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode").isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    private PublicId closedActivity(Instant endsAt) {
        PublicId id = V2PlatformTestFakes.id();
        activities.rows.put(id, new Activity(id, SCHOOL, "校园歌手大赛", null, null, Activity.KIND_SIGNUP, 20, 0, 0,
                Money.ofMinor(0, "CNY"), endsAt.minusSeconds(3600), endsAt, endsAt,
                Activity.STATE_CLOSED, 1L, null, null));
        return id;
    }

    private ActivitySignup signup(PublicId activityId, String state) {
        Instant checkedInAt = ActivitySignup.CHECKED_IN.equals(state) ? T0 : null;
        Instant holdExpiresAt = ActivitySignup.PENDING_PAYMENT.equals(state) ? T0.plusSeconds(1800) : null;
        return new ActivitySignup(V2PlatformTestFakes.id(), SCHOOL, activityId, V2PlatformTestFakes.id(), state,
                null, null, holdExpiresAt, checkedInAt, T0, T0, 1L);
    }

    private void putSignup(PublicId activityId, String state) {
        ActivitySignup row = signup(activityId, state);
        signups.rows.put(row.id(), row);
    }
}

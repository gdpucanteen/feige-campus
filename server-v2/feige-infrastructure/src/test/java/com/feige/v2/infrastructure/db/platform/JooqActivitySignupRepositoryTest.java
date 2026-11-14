package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.ActivitySignup;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V94 报名仓储的语句形状断言：<b>名额裁决必须在 SQL 侧的条件 UPDATE 上</b>。
 *
 * <p>这些断言存在的唯一目的，是让"有人把占座改回应用层 COUNT 再 INSERT"这件事
 * 在 CI 上红掉。那种改法在默认隔离级别下是 TOCTOU——两个事务各自读到"还剩 1 个座位"，
 * 然后都插入，名额被击穿，而且不会有任何测试失败（单线程跑永远是对的）。
 *
 * <p>另外钉住两条容易写错的谓词：
 * <ul>
 *   <li>{@code capacity = 0} 是<b>不限名额</b>，所以谓词必须是
 *       {@code capacity = 0 OR signed_up_count < capacity}；写成 {@code < capacity}
 *       会让不限名额的活动永远抢不到座；</li>
 *   <li>报名截止取 {@code coalesce(signup_deadline_at, start_at)}，与
 *       {@code Activity#signupClosesAt()} 同源；少一层 coalesce 就会出现
 *       "没填截止时间的活动在开始后还能报名"。</li>
 * </ul>
 */
@DisplayName("活动报名仓储的 SQL 形状（V94）")
class JooqActivitySignupRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-10-18T00:00:00Z");

    private RecordingDatabase db;
    private JooqActivitySignupRepository signups;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        signups = new JooqActivitySignupRepository(db.dsl());
    }

    @Test
    @DisplayName("claimSeat：占座是一条带容量谓词的单行 UPDATE，不是先查后插")
    void claimSeatIsOneConditionalUpdate() {
        PublicId activityId = PublicId.random();

        assertThat(signups.claimSeat(activityId, 101L, T0)).isTrue();

        RecordingDatabase.Executed increment = db.at(0);
        String set = setPart(increment);
        String where = increment.wherePart();
        // 自增在 SQL 里做，不是"读出来算好再写回"：步长是绑定参数，所以是 + ?
        assertThat(set).as("占座必须是自增，不是读出来算好再写回")
                .contains("`signed_up_count` = (`signed_up_count` + ?)");
        assertThat(increment.bindings()).contains(1);
        assertThat(where).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`state` in (?, ?)");
        assertThat(where).as("capacity = 0 表示不限名额：必须是 OR 谓词，不能只写 <")
                .contains("`capacity` = ?").contains("`signed_up_count` < `capacity`");
        assertThat(where).as("报名截止取 coalesce(signup_deadline_at, start_at)")
                .contains("coalesce(`signup_deadline_at`, `start_at`)");
        // 时刻按 UTC DATETIME(6) 绑定（RecordingDatabase 把 Timestamp 还原成 LocalDateTime）
        assertThat(increment.bindings()).contains(101L, Activity.STATE_OPEN, Activity.STATE_FULL,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("claimSeat：占满后按事实把状态收敛成 FULL（独立语句，不靠 SET 求值顺序）")
    void claimSeatConvergesFullState() {
        signups.claimSeat(PublicId.random(), 101L, T0);

        assertThat(db.executed()).hasSize(2);
        RecordingDatabase.Executed converge = db.at(1);
        assertThat(converge.normalised()).startsWith("update `activity` set `state` = ?");
        assertThat(converge.wherePart()).contains("`state` = ?").contains("`capacity` > ?")
                .contains("`signed_up_count` >= `capacity`");
        assertThat(converge.bindings()).contains(Activity.STATE_FULL, Activity.STATE_OPEN);
    }

    @Test
    @DisplayName("claimSeat：影响 0 行即没抢到（满员/截止/状态不可报），调用方据此进候补")
    void claimSeatReturnsFalseWhenNoRowChanged() {
        db.enqueueUpdateCount(0);

        assertThat(signups.claimSeat(PublicId.random(), 101L, T0)).isFalse();
        assertThat(db.executed()).as("没抢到座就不该再去收敛状态").hasSize(1);
    }

    @Test
    @DisplayName("releaseSeat：只在占座数 > 0 时自减，并把 FULL 收敛回 OPEN")
    void releaseSeatNeverGoesNegative() {
        assertThat(signups.releaseSeat(PublicId.random(), 101L)).isTrue();

        RecordingDatabase.Executed decrement = db.at(0);
        assertThat(setPart(decrement)).contains("`signed_up_count` = (`signed_up_count` - ?)");
        assertThat(decrement.bindings()).contains(1);
        assertThat(decrement.wherePart()).contains("`signed_up_count` > ?");

        RecordingDatabase.Executed converge = db.at(1);
        assertThat(converge.bindings()).contains(Activity.STATE_OPEN, Activity.STATE_FULL);
        assertThat(converge.wherePart()).contains("`capacity` = ?").contains("`signed_up_count` < `capacity`");
    }

    @Test
    @DisplayName("insert：撞 uk_activity_signup 返回 false（交给服务层报冲突），其他异常照抛")
    void insertTranslatesOnlyDuplicateKey() {
        db.enqueueDuplicateKey("uk_activity_signup");
        assertThat(signups.insert(waitlisted())).isFalse();

        db.enqueueFailure(new IllegalStateException("连接断了"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> signups.insert(waitlisted()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("updateState：CAS 绑的是期望版本，状态与版本一起落 SET")
    void updateStateIsCasOnExpectedVersion() {
        ActivitySignup row = waitlisted();
        ActivitySignup seated = row.promoted(T0);

        assertThat(signups.updateState(seated, row.version())).isTrue();

        assertThat(setPart(db.last())).contains("`state` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");
        assertThat(db.lastBindings()).contains(ActivitySignup.SIGNED_UP, seated.version(), row.version());
    }

    @Test
    @DisplayName("付费出票：insert 落支付三列；绑定支付单后 updateState 一并回写锁座截止")
    void ticketColumnsRoundTrip() {
        PublicId activityId = PublicId.random();
        ActivitySignup pending = ActivitySignup.pendingPayment(PublicId.random(), 101L, activityId,
                PublicId.random(), T0.plusSeconds(1800), T0);

        assertThat(signups.insert(pending)).isTrue();
        assertThat(db.lastBindings()).contains(ActivitySignup.PENDING_PAYMENT,
                java.time.LocalDateTime.ofInstant(T0.plusSeconds(1800), java.time.ZoneOffset.UTC));

        PublicId paymentId = PublicId.random();
        ActivitySignup attached = pending.paymentAttached(paymentId, T0.plusSeconds(1200), T0.plusSeconds(5));
        assertThat(signups.updateState(attached, pending.version())).isTrue();
        assertThat(setPart(db.last())).contains("`payment_order_id` = ?").contains("`paid_at` = ?")
                .contains("`hold_expires_at` = ?");
        assertThat(db.lastBindings()).contains(
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(paymentId.uuid()),
                java.time.LocalDateTime.ofInstant(T0.plusSeconds(1200), java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("锁座清扫查询：只取 PENDING_PAYMENT 且截止已到，按 id 升序 limit")
    void findExpiredHoldsScopesByStateAndDeadline() {
        signups.findExpiredHolds(T0, 50);

        assertThat(db.wherePart()).contains("`state` = ?").contains("`hold_expires_at` <= ?");
        assertThat(db.last().normalised()).contains("order by `id`").contains("limit ?");
        assertThat(db.lastBindings()).contains(ActivitySignup.PENDING_PAYMENT,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), 50L);
    }

    @Test
    @DisplayName("listMine / listOfActivity：租户谓词固定，游标落在 id 键集上")
    void listsBindTenantAndKeyset() {
        signups.listMine(101L, PublicId.random(), null, 20);
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`account_id` = ?");
        assertThat(db.last().normalised()).contains("order by `id`").contains("limit ?");

        signups.listOfActivity(101L, PublicId.random(), PublicId.random(), 20);
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`activity_id` = ?")
                .contains("`id` > ?");
    }

    @Test
    @DisplayName("nextWaitlisted：只取候补，按 updated_at（重新排队时刻）升序，id 决胜")
    void nextWaitlistedOrdersByEnqueueTime() {
        signups.nextWaitlisted(PublicId.random());

        assertThat(db.wherePart()).contains("`state` = ?");
        assertThat(db.lastBindings()).contains(ActivitySignup.WAITLISTED);
        assertThat(db.last().normalised()).contains("order by `updated_at`, `id`").contains("limit ?");
    }

    @Test
    @DisplayName("countsOf：按 state 聚合，租户与活动谓词固定（结算快照不能跨校/跨活动混算）")
    void countsOfGroupsByStateWithinTenantAndActivity() {
        signups.countsOf(101L, PublicId.random());

        assertThat(db.last().normalised()).contains("group by `state`")
                .contains("`tenant_id` = ?").contains("`activity_id` = ?");
        assertThat(db.lastBindings()).contains(101L);
    }

    private static ActivitySignup waitlisted() {
        return ActivitySignup.waitlisted(PublicId.random(), 101L, PublicId.random(), PublicId.random(), T0);
    }

    private static String setPart(RecordingDatabase.Executed executed) {
        String sql = executed.normalised();
        int set = sql.indexOf(" set ");
        int where = sql.lastIndexOf(" where ");
        return set < 0 ? "" : sql.substring(set, where < 0 ? sql.length() : where);
    }
}

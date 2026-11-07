package com.feige.v2.infrastructure.db.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.identity.domain.InviteCode;
import com.feige.v2.identity.domain.InviteRedemption;
import com.feige.v2.identity.domain.InviteTier;
import com.feige.v2.identity.domain.InviteTierAward;
import com.feige.v2.identity.domain.InviterRank;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("邀请码仓储 SQL 形状（V133）")
class JooqInviteRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-10-31T00:00:00Z");
    private static final long TENANT = 101L;
    private static final LocalDateTime T0_UTC = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqInviteRepository repository = new JooqInviteRepository(db.dsl());

    @Test
    @DisplayName("claimUse：次数自增是带状态/次数/过期谓词的单行 UPDATE，不是先查后写")
    void claimUseIsConditionalUpdate() {
        PublicId codeId = PublicId.random();

        assertThat(repository.claimUse(codeId, TENANT, T0)).isTrue();

        String set = db.setPart();
        assertThat(set).contains("`used_count` = (`used_count` + ?)")
                .contains("`version` = (`version` + ?)").contains("`updated_at` = ?");
        String where = db.wherePart();
        assertThat(where).contains("`id` = ?").contains("`tenant_id` = ?").contains("`state` = ?")
                .contains("`used_count` < `max_uses`").contains("`expires_at` is null")
                .contains("`expires_at` > ?");
        assertThat(db.lastBindings()).contains(1, 1, T0_UTC, UuidBytes.toBytes(codeId.uuid()), TENANT,
                InviteCode.ACTIVE, T0_UTC);
    }

    @Test
    @DisplayName("claimUse：影响 0 行即没抢到（用尽/过期/作废），调用方据此报 409")
    void claimUseReturnsFalseWhenNoRowChanged() {
        db.enqueueUpdateCount(0);
        assertThat(repository.claimUse(PublicId.random(), TENANT, T0)).isFalse();
    }

    @Test
    @DisplayName("insertCode：撞唯一键（随机码碰撞/并发建码）返回 false，其余异常照抛")
    void insertTranslatesOnlyDuplicateKey() {
        InviteCode code = InviteCode.create(PublicId.random(), TENANT, PublicId.random(), "ABCD2345", 20,
                T0.plusSeconds(3600), T0);

        assertThat(repository.insertCode(code)).isTrue();
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(code.id().uuid()), TENANT,
                UuidBytes.toBytes(code.inviterId().uuid()), "ABCD2345", InviteCode.ACTIVE, 20, 0, T0_UTC);

        db.enqueueDuplicateKey("uk_invite_code");
        assertThat(repository.insertCode(code)).as("随机码碰撞不是异常").isFalse();

        db.enqueueFailure(new IllegalStateException("invite_code table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insertCode(code))
                .withMessageContaining("table missing");
    }

    @Test
    @DisplayName("updateCode：CAS 绑期望版本，状态/次数/过期一起落 SET")
    void updateCodeIsCas() {
        InviteCode code = InviteCode.create(PublicId.random(), TENANT, PublicId.random(), "ABCD2345", 20,
                null, T0);
        InviteCode disabled = code.disabled(T0.plusSeconds(1));

        assertThat(repository.updateCode(disabled, code.version())).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`used_count` = ?")
                .contains("`expires_at` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?").contains("`version` = ?");
        assertThat(db.lastBindings()).contains(InviteCode.DISABLED, 0, code.version());
    }

    @Test
    @DisplayName("insertRedemption：uk_invite_invitee 冲突返回 false（一人终身一次）")
    void insertRedemptionTranslatesDuplicate() {
        InviteRedemption redemption = new InviteRedemption(PublicId.random(), TENANT, PublicId.random(),
                PublicId.random(), PublicId.random(), 30, 10, T0);

        db.enqueueDuplicateKey("uk_invite_invitee");
        assertThat(repository.insertRedemption(redemption)).isFalse();
    }

    @Test
    @DisplayName("按被邀请人读事实 + 邀请人计数/积分求和：谓词固定")
    void readsAndAggregates() {
        PublicId invitee = PublicId.random();
        PublicId codeId = PublicId.random();
        PublicId inviter = PublicId.random();
        db.enqueueRows(new Field<?>[]{
                        DSL.field(DSL.name("id"), byte[].class),
                        DSL.field(DSL.name("tenant_id"), Long.class),
                        DSL.field(DSL.name("code_id"), byte[].class),
                        DSL.field(DSL.name("inviter_id"), byte[].class),
                        DSL.field(DSL.name("invitee_id"), byte[].class),
                        DSL.field(DSL.name("inviter_points"), Integer.class),
                        DSL.field(DSL.name("invitee_points"), Integer.class),
                        DSL.field(DSL.name("created_at"), LocalDateTime.class)},
                new Object[]{UuidBytes.toBytes(PublicId.random().uuid()), TENANT,
                        UuidBytes.toBytes(codeId.uuid()), UuidBytes.toBytes(inviter.uuid()),
                        UuidBytes.toBytes(invitee.uuid()), 30, 10, T0_UTC});

        InviteRedemption row = repository.findRedemptionByInvitee(invitee).orElseThrow();
        assertThat(db.wherePart()).contains("`invitee_id` = ?");
        assertThat(row.inviterPoints()).isEqualTo(30);
        assertThat(row.inviteePoints()).isEqualTo(10);
        assertThat(row.inviterId()).isEqualTo(inviter);
        assertThat(row.createdAt()).isEqualTo(T0);

        db.enqueueRows(new Field<?>[]{DSL.field(DSL.name("count"), Long.class)}, new Object[]{3L});
        assertThat(repository.countRedemptions(TENANT, inviter)).isEqualTo(3L);
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`inviter_id` = ?");

        db.enqueueRows(new Field<?>[]{DSL.field(DSL.name("sum"), Long.class)}, new Object[]{90L});
        assertThat(repository.sumInviterPoints(TENANT, inviter)).isEqualTo(90L);
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`inviter_id` = ?");
    }

    @Test
    @DisplayName("lockByCode：与 findByCode 同一行集但带 FOR UPDATE——兑换开头必须走它")
    void lockByCodeIsLockingRead() {
        db.enqueueEmptySelect();
        assertThat(repository.lockByCode("ABCD2345")).isEmpty();

        assertThat(db.lastSql()).contains("from `invite_code`").contains("`code` = ?").contains("for update");

        // 对照：普通读不加锁，只给"错误消息回读"那种路径用
        db.enqueueEmptySelect();
        repository.findByCode("ABCD2345");
        assertThat(db.lastSql()).doesNotContain("for update");
    }

    @Test
    @DisplayName("insertTierAward：SET 落满快照四列，撞 uk_tier_award 返回 false，其余异常照抛")
    void insertTierAwardIsUniqueKeyArbiter() {
        PublicId account = PublicId.random();
        InviteTierAward award = InviteTierAward.of(InviteTier.TIER_1, PublicId.random(), TENANT, account, 3L, T0);

        assertThat(repository.insertTierAward(award)).isTrue();
        assertThat(db.lastSql()).contains("insert into `invite_tier_award`")
                .contains("`tier`").contains("`threshold`").contains("`bonus_points`").contains("`invited_count`")
                .contains("`created_at`");
        assertThat(db.lastBindings()).contains(1, 3, 30, 3, T0_UTC);

        db.enqueueDuplicateKey("uk_tier_award");
        assertThat(repository.insertTierAward(award)).as("这一档已经发过").isFalse();

        db.enqueueFailure(new IllegalStateException("invite_tier_award table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insertTierAward(award))
                .withMessageContaining("table missing");
    }

    @Test
    @DisplayName("listTierAwards：按校 + 账号读、档位升序，快照列回读不丢")
    void listTierAwardsReadsSnapshots() {
        PublicId account = PublicId.random();
        db.enqueueRows(new Field<?>[]{
                        DSL.field(DSL.name("id"), byte[].class),
                        DSL.field(DSL.name("tenant_id"), Long.class),
                        DSL.field(DSL.name("account_id"), byte[].class),
                        DSL.field(DSL.name("tier"), Integer.class),
                        DSL.field(DSL.name("threshold"), Integer.class),
                        DSL.field(DSL.name("bonus_points"), Integer.class),
                        DSL.field(DSL.name("invited_count"), Integer.class),
                        DSL.field(DSL.name("created_at"), LocalDateTime.class)},
                new Object[]{UuidBytes.toBytes(PublicId.random().uuid()), TENANT,
                        UuidBytes.toBytes(account.uuid()), 1, 3, 30, 3, T0_UTC});

        InviteTierAward row = repository.listTierAwards(TENANT, account).get(0);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`account_id` = ?");
        assertThat(db.lastSql()).contains("from `invite_tier_award`").contains("order by `tier` asc");
        assertThat(row.tier()).isEqualTo(1);
        assertThat(row.threshold()).isEqualTo(3);
        assertThat(row.bonusPoints()).isEqualTo(30);
        assertThat(row.invitedCount()).isEqualTo(3L);
        assertThat(row.createdAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("rankInviters：按校 + 窗口下界分组，人数倒序、同数先达成者前，且带 limit")
    void rankInvitersIsGroupedOrderedAndCapped() {
        PublicId inviter = PublicId.random();
        db.enqueueRows(new Field<?>[]{
                        DSL.field(DSL.name("inviter_id"), byte[].class),
                        DSL.field(DSL.name("invited_count"), Long.class),
                        DSL.field(DSL.name("first_invited_at"), LocalDateTime.class)},
                new Object[]{UuidBytes.toBytes(inviter.uuid()), 3L, T0_UTC});

        InviterRank row =
                repository.rankInviters(TENANT, T0.minusSeconds(604_800), 20).get(0);

        assertThat(db.lastSql())
                .contains("from `invite_redemption`")
                .as("分组键只有邀请人：租户与窗口的收敛留在 WHERE，不进 GROUP BY")
                .contains("group by `inviter_id`")
                .as("ORDER BY 用聚合表达式而不是 select 别名（别名可见性是方言差异）")
                .contains("order by count(*) desc, min(`created_at`) asc")
                .contains("limit ?")
                .contains("`created_at` >= ?");
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`created_at` >= ?");
        assertThat(db.lastBindings()).contains(TENANT, LocalDateTime.ofInstant(
                T0.minusSeconds(604_800), ZoneOffset.UTC), 20L);
        assertThat(row.inviterId()).isEqualTo(inviter);
        assertThat(row.invitedCount()).isEqualTo(3L);
        assertThat(row.firstInvitedAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("rankInviters：limit 必须为正——0 或负数是一条会画出空榜却自称成功了的 SQL")
    void rankInvitersRejectsNonPositiveLimit() {
        assertThatExceptionOfType(IllegalArgumentException.class)
                .isThrownBy(() -> repository.rankInviters(TENANT, T0, 0))
                .withMessageContaining("正数");
        assertThatExceptionOfType(IllegalArgumentException.class)
                .isThrownBy(() -> repository.rankInviters(TENANT, T0, -1));
    }

    @Test
    @DisplayName("inviterRankOf：分组后没有匹配行就是零行，窗口内没邀请过天然是 empty 而非 0 人行")
    void inviterRankOfIsShapedByGroupBy() {
        PublicId inviter = PublicId.random();
        db.enqueueEmptySelect();
        assertThat(repository.inviterRankOf(TENANT, inviter, T0.minusSeconds(604_800))).isEmpty();

        assertThat(db.lastSql()).contains("group by `inviter_id`").contains("limit ?");
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`inviter_id` = ?")
                .contains("`created_at` >= ?");

        db.enqueueRows(new Field<?>[]{
                        DSL.field(DSL.name("inviter_id"), byte[].class),
                        DSL.field(DSL.name("invited_count"), Long.class),
                        DSL.field(DSL.name("first_invited_at"), LocalDateTime.class)},
                new Object[]{UuidBytes.toBytes(inviter.uuid()), 2L, T0_UTC});
        assertThat(repository.inviterRankOf(TENANT, inviter, T0.minusSeconds(604_800)))
                .get().satisfies(row -> {
                    assertThat(row.inviterId()).isEqualTo(inviter);
                    assertThat(row.invitedCount()).isEqualTo(2L);
                });
    }

    @Test
    @DisplayName("countInvitersAbove：数的是派生表里成绩严格大于我的组数，比较基准进绑定不进 SQL")
    void countInvitersAboveCountsGroupsFromDerivedTable() {
        db.enqueueRows(new Field<?>[]{DSL.field(DSL.name("count"), Long.class)}, new Object[]{2L});

        assertThat(repository.countInvitersAbove(TENANT, 3L, T0.minusSeconds(604_800))).isEqualTo(2L);

        assertThat(db.lastSql())
                .contains("from (select")
                .as("分组在派生表里做一次，外层只数组数")
                .contains("group by `inviter_id`")
                .contains("`invited_count` > ?");
        assertThat(db.lastSql()).as("基准值只能是绑定，不许拼进 SQL").doesNotContain("`invited_count` > 3");
        assertThat(db.lastBindings()).contains(TENANT, LocalDateTime.ofInstant(
                T0.minusSeconds(604_800), ZoneOffset.UTC), 3L);

        assertThatExceptionOfType(IllegalArgumentException.class)
                .as("负基准会让全校都'大于我'，是调用方算错了而不是数据如此")
                .isThrownBy(() -> repository.countInvitersAbove(TENANT, -1L, T0));
    }
}

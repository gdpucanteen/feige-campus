package com.feige.v2.infrastructure.db.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.identity.domain.GrowthReward;
import com.feige.v2.identity.domain.RewardRedemption;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V135 兑换仓储的 SQL 形状：门禁级断言"裁决真的落在数据库上"。
 *
 * <p>这里最值钱的是三条谓词是否真的进了 WHERE：
 * {@code claimStock} 的 {@code stock_used < stock_total}（否则最后一件会超发）、
 * {@code lockForRedeem} 的 {@code for update}（否则限购计数与写入不同序）、
 * {@code releaseStock} 的 {@code stock_used > 0}（否则还库存能把行压成负数）。
 * 少任何一条，服务层的预读都只是在"看着像对"。
 */
@DisplayName("积分兑换仓储 SQL 形状（V135）")
class JooqRewardRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-10-31T04:00:00Z");
    private static final LocalDateTime T0_UTC = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long SCHOOL = 101L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqRewardRepository repository = new JooqRewardRepository(db.dsl());

    @Test
    @DisplayName("lockForRedeem：SELECT ... FOR UPDATE 带租户谓词；无行返回 false")
    void lockIsSelectForUpdate() {
        PublicId rewardId = PublicId.random();
        db.enqueueRows(new Field<?>[]{DSL.field(DSL.name("id"), byte[].class)},
                new Object[]{UuidBytes.toBytes(rewardId.uuid())});

        assertThat(repository.lockForRedeem(SCHOOL, rewardId)).isTrue();
        assertThat(db.lastSql().toLowerCase()).contains("for update");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?");

        db.enqueueEmptySelect();
        assertThat(repository.lockForRedeem(SCHOOL, PublicId.random())).isFalse();
    }

    @Test
    @DisplayName("claimStock：库存与在售窗口都在同一条条件 UPDATE 的 WHERE 里")
    void claimStockCarriesEveryGuard() {
        PublicId rewardId = PublicId.random();

        assertThat(repository.claimStock(rewardId, SCHOOL, T0)).isTrue();

        String sql = db.lastSql().toLowerCase();
        assertThat(sql).startsWith("update `growth_reward`");
        assertThat(sql).contains("set `stock_used` = (`stock_used` + ?)");
        assertThat(db.wherePart())
                .contains("`id` = ?")
                .contains("`tenant_id` = ?")
                .contains("`state` = ?")
                .contains("(`stock_total` is null")
                .contains("`stock_used` < `stock_total`")
                .contains("(`starts_at` is null")
                .contains("(`expires_at` is null");
        assertThat(db.lastBindings()).contains("ACTIVE");
        // 时间绑定是 UTC 的 LocalDateTime，不是 Instant（列是 DATETIME(6)）
        assertThat(db.lastBindings()).contains(T0_UTC);
    }

    @Test
    @DisplayName("claimStock：CAS 判 0 行 = 没占到，不抛异常")
    void claimStockReportsZeroRowsAsFalse() {
        db.enqueueUpdateCount(0);
        assertThat(repository.claimStock(PublicId.random(), SCHOOL, T0)).isFalse();
    }

    @Test
    @DisplayName("releaseStock：带 stock_used > 0 下限，绝不把已兑数量压成负数")
    void releaseStockHasLowerBound() {
        PublicId rewardId = PublicId.random();

        assertThat(repository.releaseStock(rewardId, SCHOOL, T0)).isTrue();

        assertThat(db.lastSql().toLowerCase()).contains("set `stock_used` = (`stock_used` - ?)");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`stock_used` > ?");
    }

    @Test
    @DisplayName("insertReward：撞 uk_reward_code 返回 false，其它异常原样抛")
    void insertRewardTranslatesOnlyDuplicateKey() {
        GrowthReward reward = reward(PublicId.random(), "MUG");

        assertThat(repository.insertReward(reward)).isTrue();
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(reward.id().uuid()), SCHOOL, "MUG",
                "马克杯", 400, 5, 0, 1, "ACTIVE");

        db.enqueueDuplicateKey("uk_reward_code");
        assertThat(repository.insertReward(reward)).isFalse();

        db.enqueueFailure(new IllegalStateException("column too narrow"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insertReward(reward))
                .withMessageContaining("column too narrow");
    }

    @Test
    @DisplayName("insertRedemption：撞 uk_redemption_idem / uk_redemption_claim 都返回 false")
    void insertRedemptionTranslatesBothUniqueKeys() {
        RewardRedemption redemption = redemption("ABCDEFGH", "reward-key-0001");

        assertThat(repository.insertRedemption(redemption)).isTrue();
        assertThat(db.lastBindings()).contains("ABCDEFGH", "reward-key-0001", "REDEEMED",
                UuidBytes.toBytes(redemption.accountId().uuid()), "COFFEE", "咖啡券", 300);

        db.enqueueDuplicateKey("uk_redemption_idem");
        assertThat(repository.insertRedemption(redemption)).isFalse();
        db.enqueueDuplicateKey("uk_redemption_claim");
        assertThat(repository.insertRedemption(redemption)).isFalse();
    }

    @Test
    @DisplayName("updateRedemption：CAS 钉住 id + tenant_id + version，判 0 行即冲突")
    void redemptionStateUpdateIsCas() {
        RewardRedemption current = redemption("ABCDEFGH", "reward-key-0001");
        PublicId operator = PublicId.random();
        RewardRedemption next = current.fulfilled(operator, T0);

        assertThat(repository.updateRedemption(next, current.version())).isTrue();
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`version` = ?");
        assertThat(db.lastBindings()).contains("FULFILLED", T0_UTC, UuidBytes.toBytes(operator.uuid()));

        db.enqueueUpdateCount(0);
        assertThat(repository.updateRedemption(next, 99L)).isFalse();
    }

    @Test
    @DisplayName("pageRedemptions：只按给定账号/状态收窄，游标是 id 倒序翻页")
    void redemptionPagingIsScopedAndCursorBacked() {
        PublicId account = PublicId.random();
        PublicId cursor = PublicId.random();

        repository.pageRedemptions(SCHOOL, account, "REDEEMED", cursor, 20);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`account_id` = ?")
                .contains("`state` = ?").contains("`id` < ?");
        assertThat(db.lastSql().toLowerCase()).contains("order by `id` desc");
        // limit+1 探测：多取一条只用来判 hasMore，不返回给调用方
        assertThat(db.lastSql()).contains("limit ?");
        assertThat(db.lastBindings()).contains(21L);

        repository.pageRedemptions(SCHOOL, null, null, null, 20);
        assertThat(db.wherePart()).doesNotContain("`account_id`").doesNotContain("`state`")
                .doesNotContain("`id` < ?");
    }

    @Test
    @DisplayName("listOpenFor：只出 ACTIVE 且此刻落在窗口内的行（不限量行靠 IS NULL 分支放行）")
    void openCatalogQueryCarriesWindow() {
        repository.listOpenFor(SCHOOL, T0, 100);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`state` = ?")
                .contains("(`starts_at` is null").contains("(`expires_at` is null");
        assertThat(db.lastBindings()).contains("ACTIVE", T0_UTC);
        assertThat(db.lastSql().toLowerCase()).contains("order by `id`");
    }

    @Test
    @DisplayName("quotaUsedBy：已撤销行不计入额度（state <> CANCELLED + 按奖励分组）")
    void quotaCountExcludesCancelled() {
        PublicId account = PublicId.random();

        repository.quotaUsedBy(SCHOOL, account);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`account_id` = ?")
                .contains("`state` <> ?");
        assertThat(db.lastBindings()).contains("CANCELLED", UuidBytes.toBytes(account.uuid()));
        assertThat(db.lastSql().toLowerCase()).contains("group by `reward_id`");
    }

    @Test
    @DisplayName("行映射：不限量（stock_total 为 NULL）读回来仍是 null，不会被折成 0")
    void unlimitedStockMapsBackAsNull() {
        PublicId rewardId = PublicId.random();
        Field<?>[] columns = {
                DSL.field(DSL.name("id"), byte[].class),
                DSL.field(DSL.name("tenant_id"), Long.class),
                DSL.field(DSL.name("code"), String.class),
                DSL.field(DSL.name("name"), String.class),
                DSL.field(DSL.name("description"), String.class),
                DSL.field(DSL.name("cost_points"), Integer.class),
                DSL.field(DSL.name("stock_total"), Integer.class),
                DSL.field(DSL.name("stock_used"), Integer.class),
                DSL.field(DSL.name("per_account_limit"), Integer.class),
                DSL.field(DSL.name("starts_at"), LocalDateTime.class),
                DSL.field(DSL.name("expires_at"), LocalDateTime.class),
                DSL.field(DSL.name("state"), String.class),
                DSL.field(DSL.name("created_at"), LocalDateTime.class),
                DSL.field(DSL.name("updated_at"), LocalDateTime.class),
                DSL.field(DSL.name("version"), Long.class)};
        db.enqueueRows(columns, new Object[]{UuidBytes.toBytes(rewardId.uuid()), SCHOOL, "STICKER",
                "贴纸", null, 50, null, 7, 3, null, null, "ACTIVE", T0_UTC, T0_UTC, 2L});

        GrowthReward row = repository.findById(SCHOOL, rewardId).orElseThrow();

        assertThat(row.stockTotal()).as("NULL 是不限量，不是零库存").isNull();
        assertThat(row.remainingStock()).isNull();
        assertThat(row.stockUsed()).isEqualTo(7);
        assertThat(row.description()).isNull();
        assertThat(row.version()).isEqualTo(2L);
    }

    private static GrowthReward reward(PublicId id, String code) {
        return new GrowthReward(id, SCHOOL, code, "马克杯", null, 400, 5, 0, 1, null, null,
                GrowthReward.ACTIVE, T0, T0, 1L);
    }

    private static RewardRedemption redemption(String claimCode, String idemKey) {
        PublicId rewardId = PublicId.random();
        return new RewardRedemption(PublicId.random(), SCHOOL, PublicId.random(), rewardId, "COFFEE",
                "咖啡券", 300, claimCode, idemKey, RewardRedemption.REDEEMED,
                LocalDate.parse("2026-10-31").atStartOfDay(ZoneOffset.UTC).toInstant(), null, null, 1L);
    }
}

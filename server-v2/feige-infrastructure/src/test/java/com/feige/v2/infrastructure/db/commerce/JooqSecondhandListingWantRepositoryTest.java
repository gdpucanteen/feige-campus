package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqSecondhandListingWantRepository} 的 SQL 形状断言。
 *
 * <p>"想要"是商品页上的公开计数，也是买卖双端的去重依据。四条语句里任何一条把
 * {@code tenant_id} 从 WHERE 里漏掉，跨校的商品就会共享同一份计数与同一把去重键——
 * 而 {@code wherePart()} 只截 WHERE 之后的片段，所以"列名出现在 SELECT 投影里"这种
 * 假阳性在本表根本不成立（投影只有 count(*) / exists）。
 *
 * <p>另一半要钉的是失败口径：唯一键冲突（同一人已想要）当幂等重放返回 {@code false}，
 * 其余失败照抛——曾经有一版把 {@code INSERT IGNORE} 式吞异常当成幂等，把外键失败读成"已存在"。
 */
class JooqSecondhandListingWantRepositoryTest {

    private static final long TENANT = 1001L;
    private static final Instant T0 = Instant.parse("2026-09-19T06:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSecondhandListingWantRepository repository =
            new JooqSecondhandListingWantRepository(db.dsl());

    @Test
    @DisplayName("写入：绑 tenant/listing/user 三值；唯一键冲突按幂等重放返回 false，其余失败照抛")
    void insertTreatsOnlyDuplicateKeyAsReplay() {
        PublicId listingId = PublicId.random();
        PublicId userId = PublicId.random();

        assertThat(repository.insertWant(TENANT, listingId, userId, T0)).isTrue();
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `secondhand_listing_want`");
        assertThat(sql).contains("`tenant_id`").contains("`listing_id`").contains("`user_id`");
        Object[] binds = db.lastBindings();
        // 绑定顺序 = .set() 顺序：行主键（仓储自己生成）、租户、商品、用户、时间。
        // 按"哪一列拿到哪个值"断言而不是只数个数：错位会把租户写进用户列。
        assertThat(binds).hasSize(5);
        assertThat((byte[]) binds[0]).hasSize(16);
        assertThat(binds[1]).isEqualTo(TENANT);
        assertThat((byte[]) binds[2]).isEqualTo(UuidBytes.toBytes(listingId.uuid()));
        assertThat((byte[]) binds[3]).isEqualTo(UuidBytes.toBytes(userId.uuid()));
        assertThat(binds[4]).isEqualTo(java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));

        db.enqueueDuplicateKey("uk_secondhand_listing_want");
        assertThat(repository.insertWant(TENANT, listingId, userId, T0)).as("同一人重复想要不是错误").isFalse();

        db.enqueueFailure(new IllegalStateException("secondhand_listing_want table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .as("非唯一键失败不得被当成幂等重放吞掉")
                .isThrownBy(() -> repository.insertWant(TENANT, listingId, userId, T0))
                .withMessageContaining("table missing");
    }

    @Test
    @DisplayName("取消想要：DELETE 谓词必须同时锁 tenant + listing + user，少一个就能删掉别校同 ID 的行")
    void deleteRequiresAllThreeCoordinates() {
        PublicId listingId = PublicId.random();
        PublicId userId = PublicId.random();

        repository.deleteWant(TENANT, listingId, userId);

        String where = db.last().wherePart();
        assertThat(where).contains("`tenant_id`").contains("`listing_id`").contains("`user_id`");
        assertThat(db.lastBindings()).containsExactly(TENANT, UuidBytes.toBytes(listingId.uuid()),
                UuidBytes.toBytes(userId.uuid()));
    }

    @Test
    @DisplayName("存在性与计数：两条读路径都带 tenant_id（计数是公开面，跨校串数就是错数）")
    void readsAreTenantScoped() {
        PublicId listingId = PublicId.random();
        PublicId userId = PublicId.random();

        // 台架对未预置响应的 SELECT 返回空集，fetchExists 会拿不到布尔：先给答案再看 SQL 形状
        db.enqueueExists(true);
        assertThat(repository.existsWant(TENANT, listingId, userId)).isTrue();
        assertThat(db.last().wherePart()).contains("`tenant_id`").contains("`listing_id`").contains("`user_id`");

        db.enqueueRows(new org.jooq.Field<?>[]{org.jooq.impl.DSL.field("count")}, new Object[]{7L});
        assertThat(repository.countWant(TENANT, listingId)).as("计数取的是库里的数，不是调用方递进来的")
                .isEqualTo(7L);
        String countWhere = db.last().wherePart();
        assertThat(countWhere).contains("`tenant_id`").contains("`listing_id`");
        assertThat(countWhere).as("计数按商品汇总，不能按用户过滤，否则公开数字变成个人状态")
                .doesNotContain("`user_id`");
    }
}

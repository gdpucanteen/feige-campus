package com.feige.v2.infrastructure.db.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code user_consent}（V144）jOOQ 仓储 SQL 形状：插入按唯一键裁决、读侧只按 account_id
 * （同意是账号级事实，不按租户收窄）。
 */
@DisplayName("用户同意仓储 SQL 形状（V144）")
class JooqConsentRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");
    private static final LocalDateTime T0_UTC = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long TENANT = 101L;

    private final RecordingDatabase db = new RecordingDatabase(org.jooq.SQLDialect.MYSQL);
    private final JooqConsentRepository repository = new JooqConsentRepository(db.dsl());

    private ConsentRecord record(PublicId accountId, String docKey, String version) {
        return new ConsentRecord(PublicId.random(), TENANT, accountId, docKey, version, T0);
    }

    @Test
    @DisplayName("insert：一次 INSERT 绑定 id/tenant/account/docKey/version/consentedAt 全列")
    void insertBindsAllColumns() {
        PublicId accountId = PublicId.random();
        ConsentRecord record = record(accountId, "USER_AGREEMENT", "v1.0");

        assertThat(repository.insert(record)).isTrue();

        String sql = db.last().normalised();
        assertThat(sql).startsWith("insert into `user_consent`").contains("doc_key").contains("doc_version");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(record.id().uuid()), TENANT,
                UuidBytes.toBytes(accountId.uuid()), "USER_AGREEMENT", "v1.0", T0_UTC);
    }

    @Test
    @DisplayName("insert：撞 uk_user_consent（同账号同协议同版本重复同意）返回 false，其余异常照抛")
    void insertTranslatesOnlyDuplicateKey() {
        PublicId accountId = PublicId.random();
        ConsentRecord record = record(accountId, "PRIVACY_POLICY", "v1.0");

        db.enqueueDuplicateKey("uk_user_consent");
        assertThat(repository.insert(record)).as("幂等重放不是异常").isFalse();

        db.enqueueFailure(new IllegalStateException("user_consent table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> repository.insert(record))
                .withMessageContaining("table missing");
    }

    @Test
    @DisplayName("listByAccount：where 只有 account_id（不按租户收窄），按同意时间倒序 + docKey 稳定排序")
    void listByAccountIsAccountScopedAndOrdered() {
        PublicId accountId = PublicId.random();

        repository.listByAccount(accountId);

        assertThat(db.last().normalised()).startsWith("select").contains("from `user_consent`");
        assertThat(db.wherePart()).contains("`account_id` = ?").doesNotContain("tenant_id");
        assertThat(db.last().normalised()).contains("order by `consented_at` desc, `doc_key` asc");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(accountId.uuid()));
    }

    @Test
    @DisplayName("find：按 account + docKey + docVersion 三键等值查询（撞唯一键后的回读源）")
    void findUsesThreeKeyEquality() {
        PublicId accountId = PublicId.random();

        repository.find(accountId, "USER_AGREEMENT", "v1.0");

        assertThat(db.wherePart()).contains("`account_id` = ?")
                .contains("`doc_key` = ?").contains("`doc_version` = ?");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(accountId.uuid()),
                "USER_AGREEMENT", "v1.0");
    }

    @Test
    @DisplayName("listByAccount：行映射要求 tenant/docKey/version 非空（库 NULL 撑不起聚合不变量）")
    void listByAccountMapsRows() {
        PublicId accountId = PublicId.random();
        PublicId consentId = PublicId.random();
        db.enqueueRows(new org.jooq.Field<?>[]{
                        org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("id"), byte[].class),
                        org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("tenant_id"), Long.class),
                        org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("account_id"), byte[].class),
                        org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("doc_key"), String.class),
                        org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("doc_version"), String.class),
                        org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("consented_at"), LocalDateTime.class)},
                new Object[]{UuidBytes.toBytes(consentId.uuid()), TENANT, UuidBytes.toBytes(accountId.uuid()),
                        "RIDER_AGREEMENT", "v2.0", java.sql.Timestamp.valueOf(T0_UTC)});

        List<ConsentRecord> rows = repository.listByAccount(accountId);

        assertThat(rows).hasSize(1);
        ConsentRecord only = rows.get(0);
        assertThat(only.docKey()).isEqualTo("RIDER_AGREEMENT");
        assertThat(only.docVersion()).isEqualTo("v2.0");
        assertThat(only.consentedAt()).isEqualTo(T0);
        assertThat(only.tenantId()).isEqualTo(TENANT);
    }
}

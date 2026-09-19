package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentRejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.domain.ShareGrant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.infrastructure.db.UuidBytes;

/**
 * {@link JooqShareGrantRepository} 的 SQL 断言：签发全列绑定、token 谓词、
 * 作废的 CAS 落在 revoked_at IS NULL、租户级作废带策略版本谓词。
 */
class JooqShareGrantRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-18T08:00:00Z");
    private static final Instant T1 = Instant.parse("2026-10-18T08:00:00Z");
    private static final Instant REVOKE_AT = Instant.parse("2026-09-19T09:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqShareGrantRepository repository =
            new JooqShareGrantRepository(db.dsl(), TimeProvider.fixed(REVOKE_AT));

    private ShareGrant grant() {
        return new ShareGrant(PublicId.random(), PublicId.random(), PublicId.random(), 7L,
                PublicId.random(), 4L, T0, T1, null);
    }

    @Test
    @DisplayName("签发绑定全部事实列：token/grant 双 ID、签发策略版本、有效期与未作废")
    void issueBindsAllColumns() {
        ShareGrant grant = grant();

        repository.issue(grant);

        RecordingDatabase.Executed insert = db.last();
        assertThat(insert.sql()).containsIgnoringCase("insert into `share_grant`");
        assertThat(ContentRows.bindingsContainId(insert.bindings(), grant.grantId())).isTrue();
        assertThat(ContentRows.bindingsContainId(insert.bindings(), grant.token())).isTrue();
        assertThat(ContentRows.bindingsContainId(insert.bindings(), grant.contentId())).isTrue();
        assertThat(ContentRows.bindingsContainId(insert.bindings(), grant.createdBy())).isTrue();
        assertThat(insert.bindings()).contains(7L, 4L);
    }

    @Test
    @DisplayName("签发唯一键冲突（token 重复）→ CONFLICT 带索引明细")
    void issueDuplicateBecomesConflict() {
        db.enqueueDuplicateKey("uk_share_grant_token");

        assertRejected(ErrorCode.CONFLICT, "uk_share_grant_token", () -> repository.issue(grant()));
    }

    @Test
    @DisplayName("按 token 查找：谓词落在 token 列，令牌与 grantId 都按 BINARY(16) 绑定")
    void findByTokenUsesTokenPredicate() {
        Field<byte[]> grantId = DSL.field(DSL.name("share_grant", "grant_id"), byte[].class);
        Field<byte[]> token = DSL.field(DSL.name("share_grant", "token"), byte[].class);
        Field<Long> tenantId = DSL.field(DSL.name("share_grant", "tenant_id"), Long.class);
        Field<byte[]> contentId = DSL.field(DSL.name("share_grant", "content_id"), byte[].class);
        Field<byte[]> createdBy = DSL.field(DSL.name("share_grant", "created_by"), byte[].class);
        Field<Long> policyVersion = DSL.field(DSL.name("share_grant", "policy_version_at_issue"), Long.class);
        Field<java.time.LocalDateTime> issuedAt = DSL.field(DSL.name("share_grant", "issued_at"),
                java.time.LocalDateTime.class);
        Field<java.time.LocalDateTime> expiresAt = DSL.field(DSL.name("share_grant", "expires_at"),
                java.time.LocalDateTime.class);
        Field<java.time.LocalDateTime> revokedAt = DSL.field(DSL.name("share_grant", "revoked_at"),
                java.time.LocalDateTime.class);
        ShareGrant grant = grant();
        db.enqueueRows(new Field<?>[] {grantId, token, tenantId, contentId, createdBy, policyVersion,
                        issuedAt, expiresAt, revokedAt},
                new Object[] {UuidBytes.toBytes(grant.grantId().uuid()),
                        UuidBytes.toBytes(grant.token().uuid()), 7L,
                        UuidBytes.toBytes(grant.contentId().uuid()),
                        UuidBytes.toBytes(grant.createdBy().uuid()), 4L,
                        java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC),
                        java.time.LocalDateTime.ofInstant(T1, java.time.ZoneOffset.UTC), null});

        Optional<ShareGrant> loaded = repository.findByToken(grant.token());

        assertThat(loaded).isPresent();
        assertThat(loaded.get().grantId()).isEqualTo(grant.grantId());
        assertThat(loaded.get().policyVersionAtIssue()).isEqualTo(4L);
        assertThat(loaded.get().revokedAt()).isNull();
        assertThat(db.wherePart()).contains("`token` = ?");
    }

    @Test
    @DisplayName("单条作废：CAS 落在 revoked_at IS NULL，绑定作废时刻")
    void revokeUsesNullPredicate() {
        ShareGrant grant = grant();

        repository.revoke(grant.grantId(), grant.revokeAt(REVOKE_AT));

        assertThat(db.wherePart()).contains("`grant_id` = ?").contains("`revoked_at` is null");
        assertThat(db.lastBindings()).contains(java.time.LocalDateTime.ofInstant(REVOKE_AT,
                java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("重复作废幂等成功；令牌不存在 RESOURCE_NOT_FOUND")
    void revokeIdempotentVsMissing() {
        ShareGrant grant = grant();
        db.enqueueUpdateCount(0);
        db.enqueueExists(true);
        repository.revoke(grant.grantId(), grant.revokeAt(REVOKE_AT));

        db.enqueueUpdateCount(0);
        db.enqueueExists(false);
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, "分享令牌不存在",
                () -> repository.revoke(grant.grantId(), grant.revokeAt(REVOKE_AT)));
    }

    @Test
    @DisplayName("内容级作废：全部未作废链接，返回受影响行数供 worker 记录")
    void revokeAllForContentReturnsCount() {
        db.enqueueUpdateCount(3);

        int revoked = repository.revokeAllForContent(PublicId.random(), 9L);

        assertThat(revoked).isEqualTo(3);
        assertThat(db.wherePart()).contains("`content_id` = ?").contains("`revoked_at` is null");
        assertThat(db.lastBindings()).contains(java.time.LocalDateTime.ofInstant(REVOKE_AT,
                java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("租户级作废：只作废 policy_version_at_issue < 阈值 的旧链接")
    void revokeAllForTenantFiltersPolicyVersion() {
        db.enqueueUpdateCount(5);

        int revoked = repository.revokeAllForTenant(7L, 9L);

        assertThat(revoked).isEqualTo(5);
        assertThat(db.wherePart()).contains("`tenant_id` = ?")
                .contains("`policy_version_at_issue` < ?")
                .contains("`revoked_at` is null");
        assertThat(db.lastBindings()).contains(7L, 9L);
    }
}

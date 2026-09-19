package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentValues.bytes;
import static com.feige.v2.infrastructure.db.content.ContentValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.content.ContentValues.id;
import static com.feige.v2.infrastructure.db.content.ContentValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireColumn;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireInstant;
import static com.feige.v2.infrastructure.db.content.ContentValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.content.domain.ShareGrant;
import com.feige.v2.content.port.ShareGrantRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code share_grant}（V12）的 jOOQ 仓储：令牌→内容映射只存服务端，令牌本身不编码 contentId。
 *
 * <p>作废语义（与聚合的 {@code policyVersionAtIssue} 对齐）：
 * <ul>
 *   <li>{@link #revoke}：CAS 在 {@code revoked_at IS NULL} 上——0 行时区分"行没了"
 *       （RESOURCE_NOT_FOUND）与"已作废"（幂等成功，重复作废不改变任何事实）；</li>
 *   <li>{@link #revokeAllForContent}：内容删除/下架后作废其<b>全部</b>未过期链接
 *       （与 feige-content 测试替身的口径一致——单条内容被删时，链接多留一秒都多一秒风险），
 *       返回作废条数供调用方记录；</li>
 *   <li>{@link #revokeAllForTenant}：学校级策略变更只作废
 *       {@code policy_version_at_issue < beforePolicyVersion} 的链接——
 *       策略版本一变旧链接的授权前提就不成立，但版本未跨过的链接仍有效。</li>
 * </ul>
 */
public final class JooqShareGrantRepository implements ShareGrantRepository {

    private static final Table<?> GRANT = table(name("share_grant"));
    private static final Field<byte[]> GRANT_ID = field(name("share_grant", "grant_id"), byte[].class);
    private static final Field<byte[]> TOKEN = field(name("share_grant", "token"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("share_grant", "tenant_id"), Long.class);
    private static final Field<byte[]> CONTENT_ID = field(name("share_grant", "content_id"), byte[].class);
    private static final Field<byte[]> CREATED_BY = field(name("share_grant", "created_by"), byte[].class);
    private static final Field<Long> POLICY_VERSION_AT_ISSUE =
            field(name("share_grant", "policy_version_at_issue"), Long.class);
    private static final Field<LocalDateTime> ISSUED_AT =
            field(name("share_grant", "issued_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT =
            field(name("share_grant", "expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED_AT =
            field(name("share_grant", "revoked_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {GRANT_ID, TOKEN, TENANT_ID, CONTENT_ID, CREATED_BY,
            POLICY_VERSION_AT_ISSUE, ISSUED_AT, EXPIRES_AT, REVOKED_AT};

    private final DSLContext dsl;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public JooqShareGrantRepository(DSLContext dsl, com.feige.v2.kernel.time.TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public void issue(ShareGrant grant) {
        Objects.requireNonNull(grant, "grant");
        try {
            dsl.insertInto(GRANT)
                    .set(GRANT_ID, bytes(grant.grantId()))
                    .set(TOKEN, bytes(requireColumn(grant.token(), "token", "分享令牌", grant.grantId())))
                    .set(TENANT_ID, grant.tenantId())
                    .set(CONTENT_ID, bytes(grant.contentId()))
                    .set(CREATED_BY, bytes(grant.createdBy()))
                    .set(POLICY_VERSION_AT_ISSUE, grant.policyVersionAtIssue())
                    .set(ISSUED_AT, utc(grant.issuedAt()))
                    .set(EXPIRES_AT, utc(grant.expiresAt()))
                    .set(REVOKED_AT, utc(grant.revokedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("分享令牌 " + grant.grantId() + " 已存在："
                    + duplicateKeyDetail(ex));
        }
    }

    @Override
    public Optional<ShareGrant> findByToken(PublicId token) {
        Objects.requireNonNull(token, "token");
        return fetchOne(TOKEN.eq(bytes(token)));
    }

    @Override
    public Optional<ShareGrant> findById(PublicId grantId) {
        Objects.requireNonNull(grantId, "grantId");
        return fetchOne(GRANT_ID.eq(bytes(grantId)));
    }

    @Override
    public void revoke(PublicId grantId, ShareGrant revoked) {
        Objects.requireNonNull(grantId, "grantId");
        Objects.requireNonNull(revoked, "revoked");
        if (!grantId.equals(revoked.grantId())) {
            throw ErrorCode.VALIDATION_FAILED.of("作废对象与令牌 " + grantId + " 不一致");
        }
        int affected = dsl.update(GRANT)
                .set(REVOKED_AT, utc(revoked.revokedAt()))
                .where(GRANT_ID.eq(bytes(grantId)))
                .and(REVOKED_AT.isNull())
                .execute();
        if (affected == 0) {
            if (dsl.fetchExists(dsl.selectOne().from(GRANT).where(GRANT_ID.eq(bytes(grantId))))) {
                // 已作废：重复作废幂等成功（事实不变），不是错误。
                return;
            }
            throw ErrorCode.RESOURCE_NOT_FOUND.of("分享令牌不存在: " + grantId);
        }
    }

    @Override
    public int revokeAllForContent(PublicId contentId, long beforePolicyVersion) {
        Objects.requireNonNull(contentId, "contentId");
        return dsl.update(GRANT)
                .set(REVOKED_AT, utc(time.now()))
                .where(CONTENT_ID.eq(bytes(contentId)))
                .and(REVOKED_AT.isNull())
                .execute();
    }

    @Override
    public int revokeAllForTenant(long tenantId, long beforePolicyVersion) {
        return dsl.update(GRANT)
                .set(REVOKED_AT, utc(time.now()))
                .where(TENANT_ID.eq(tenantId))
                .and(POLICY_VERSION_AT_ISSUE.lt(beforePolicyVersion))
                .and(REVOKED_AT.isNull())
                .execute();
    }

    private Optional<ShareGrant> fetchOne(org.jooq.Condition condition) {
        Record row = dsl.select(COLUMNS).from(GRANT).where(condition).limit(1).fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        PublicId grantId = requireColumn(id(row.get(GRANT_ID)), "grant_id", "分享令牌", null);
        return Optional.of(new ShareGrant(grantId,
                requireColumn(id(row.get(TOKEN)), "token", "分享令牌", grantId),
                requireColumn(id(row.get(CONTENT_ID)), "content_id", "分享令牌", grantId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "分享令牌", grantId),
                requireColumn(id(row.get(CREATED_BY)), "created_by", "分享令牌", grantId),
                requireColumn(row.get(POLICY_VERSION_AT_ISSUE), "policy_version_at_issue", "分享令牌", grantId),
                requireInstant(row.get(ISSUED_AT), "issued_at", "分享令牌", grantId),
                requireInstant(row.get(EXPIRES_AT), "expires_at", "分享令牌", grantId),
                ContentValues.instant(row.get(REVOKED_AT))));
    }
}

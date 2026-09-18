package com.feige.v2.infrastructure.db;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

import com.feige.v2.infrastructure.security.TokenRevocationStore;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code token_revocation} 的 jOOQ 实现：撤销清单以数据库为事实，Redis 只能做热点加速。
 *
 * <p>原因：撤销条目一旦因缓存驱逐丢失，被登出/封禁主体的 access 令牌就会"复活"到自然过期，
 * 这类失效在日志里看起来完全正常，是最难发现的一类越权。
 */
public final class JooqTokenRevocationStore implements TokenRevocationStore {

    private static final Table<?> REVOCATION = table(name("token_revocation"));
    private static final Field<String> TOKEN_ID = field(name("token_id"), String.class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> REASON = field(name("reason"), String.class);
    private static final Field<LocalDateTime> REVOKED_AT = field(name("revoked_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> NOT_AFTER = field(name("not_after"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqTokenRevocationStore(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void revoke(String tokenId, Instant notAfter, String reason) {
        revoke(tokenId, null, null, notAfter, reason, Instant.now());
    }

    /** 带归属信息的完整入口：审计需要知道这次撤销属于哪个租户/账号，但查询永远只按 jti。 */
    public void revoke(String tokenId, Long tenantId, PublicId accountId, Instant notAfter, String reason,
                       Instant revokedAt) {
        String safeReason = reason == null ? "UNSPECIFIED" : reason;
        var insert = dsl.insertInto(REVOCATION)
                .set(TOKEN_ID, Objects.requireNonNull(tokenId, "tokenId"))
                .set(REASON, safeReason)
                .set(REVOKED_AT, utc(revokedAt))
                .set(NOT_AFTER, utc(Objects.requireNonNull(notAfter, "notAfter")));
        if (tenantId != null) {
            insert = insert.set(TENANT_ID, tenantId);
        }
        if (accountId != null) {
            insert = insert.set(ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid()));
        }
        // 同一 jti 重复登出是正常事件（客户端重试），后写覆盖前写即可，不应抛主键冲突。
        insert.onDuplicateKeyUpdate().set(NOT_AFTER, utc(notAfter)).set(REASON, safeReason).execute();
    }

    @Override
    public boolean isRevoked(String tokenId, Instant now) {
        if (tokenId == null || tokenId.isBlank()) {
            return false;
        }
        return dsl.fetchExists(dsl.selectOne().from(REVOCATION)
                .where(TOKEN_ID.eq(tokenId).and(NOT_AFTER.ge(utc(now)))));
    }

    @Override
    public int purgeExpired(Instant now) {
        return dsl.deleteFrom(REVOCATION).where(NOT_AFTER.lt(utc(now))).execute();
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}

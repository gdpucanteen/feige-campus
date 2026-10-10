package com.feige.v2.infrastructure.db.identity;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.PasswordResetChallenge;
import com.feige.v2.identity.port.PasswordResetChallengeStore;
import com.feige.v2.infrastructure.db.UuidBytes;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code auth_reset_challenge} 的 jOOQ 实现（V71）。
 *
 * <p>{@link #replaceIfStatus} 按 {@code WHERE status = 期望态} 收窄写入：并发 confirm 只有
 * 一个能把 PENDING 换成 CONSUMED；答案错误计数由应用层读—改—写后整行替换，
 * 期望态不匹配即失败，绝不覆盖并发方已写入的终态。
 */
public final class JooqPasswordResetChallengeStore implements PasswordResetChallengeStore {

    private static final Table<?> CHALLENGE = table(name("auth_reset_challenge"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<Integer> FAILED_ATTEMPTS = field(name("failed_attempts"), Integer.class);
    private static final Field<Integer> MAX_ATTEMPTS = field(name("max_attempts"), Integer.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CONSUMED_AT = field(name("consumed_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> INVALIDATED_AT = field(name("invalidated_at"), LocalDateTime.class);
    private static final Field<String> INVALIDATED_REASON = field(name("invalidated_reason"), String.class);

    private final DSLContext dsl;

    public JooqPasswordResetChallengeStore(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public PasswordResetChallenge insert(PasswordResetChallenge challenge) {
        dsl.insertInto(CHALLENGE)
                .set(ID, UuidBytes.toBytes(challenge.challengeId().uuid()))
                .set(ACCOUNT_ID, UuidBytes.toBytes(challenge.accountId().uuid()))
                .set(STATUS, challenge.status())
                .set(FAILED_ATTEMPTS, challenge.failedAttempts())
                .set(MAX_ATTEMPTS, challenge.maxAttempts())
                .set(CREATED_AT, utc(challenge.createdAt()))
                .set(EXPIRES_AT, utc(challenge.expiresAt()))
                .execute();
        return challenge;
    }

    @Override
    public Optional<PasswordResetChallenge> find(com.feige.v2.kernel.id.PublicId challengeId) {
        Record row = dsl.select(ACCOUNT_ID, STATUS, FAILED_ATTEMPTS, MAX_ATTEMPTS, CREATED_AT, EXPIRES_AT,
                        CONSUMED_AT, INVALIDATED_AT, INVALIDATED_REASON)
                .from(CHALLENGE)
                .where(ID.eq(UuidBytes.toBytes(challengeId.uuid())))
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new PasswordResetChallenge(challengeId,
                new com.feige.v2.kernel.id.PublicId(UuidBytes.fromBytes(row.get(ACCOUNT_ID))),
                row.get(STATUS), row.get(FAILED_ATTEMPTS), row.get(MAX_ATTEMPTS),
                utc(row.get(CREATED_AT)), utc(row.get(EXPIRES_AT)),
                row.get(CONSUMED_AT) == null ? null : utc(row.get(CONSUMED_AT)),
                row.get(INVALIDATED_AT) == null ? null : utc(row.get(INVALIDATED_AT)),
                row.get(INVALIDATED_REASON)));
    }

    @Override
    public boolean replaceIfStatus(com.feige.v2.kernel.id.PublicId challengeId, String expected,
                                   PasswordResetChallenge next) {
        return dsl.update(CHALLENGE)
                .set(STATUS, next.status())
                .set(FAILED_ATTEMPTS, next.failedAttempts())
                .set(CONSUMED_AT, next.consumedAt() == null ? null : utc(next.consumedAt()))
                .set(INVALIDATED_AT, next.invalidatedAt() == null ? null : utc(next.invalidatedAt()))
                .set(INVALIDATED_REASON, truncate(next.invalidatedReason()))
                .where(ID.eq(UuidBytes.toBytes(challengeId.uuid())))
                .and(STATUS.eq(expected))
                .execute() > 0;
    }

    @Override
    public void purgeFinished(Instant now) {
        dsl.deleteFrom(CHALLENGE)
                .where(STATUS.in(PasswordResetChallenge.STATUS_CONSUMED, PasswordResetChallenge.STATUS_INVALIDATED))
                .or(EXPIRES_AT.le(utc(now)))
                .execute();
    }

    private static String truncate(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.length() <= 128 ? reason : reason.substring(0, 128);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant utc(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}

package com.feige.v2.infrastructure.db.identity;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.CaptchaChallenge;
import com.feige.v2.identity.port.CaptchaStore;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code auth_captcha} 的 jOOQ 实现（V71）。
 *
 * <p>一次性语义（无论对错一次尝试即作废）落在 {@link #consume} 的
 * {@code WHERE consumed_at IS NULL} CAS 上：两个并发校验只有一个把 NULL 换成时刻，
 * 输家按"验证码已作废"拒绝——4 位码的搜索空间不允许给同码第二次尝试。
 */
public final class JooqCaptchaStore implements CaptchaStore {

    private static final Table<?> CAPTCHA = table(name("auth_captcha"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> PURPOSE = field(name("purpose"), String.class);
    private static final Field<String> CODE_HASH = field(name("code_hash"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CONSUMED_AT = field(name("consumed_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqCaptchaStore(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public CaptchaChallenge insert(CaptchaChallenge challenge) {
        dsl.insertInto(CAPTCHA)
                .set(ID, UuidBytes.toBytes(challenge.captchaId().uuid()))
                .set(PURPOSE, challenge.purpose())
                .set(CODE_HASH, challenge.codeHash())
                .set(CREATED_AT, utc(challenge.createdAt()))
                .set(EXPIRES_AT, utc(challenge.expiresAt()))
                .execute();
        return challenge;
    }

    @Override
    public Optional<CaptchaChallenge> find(PublicId captchaId) {
        Record row = dsl.select(PURPOSE, CODE_HASH, CREATED_AT, EXPIRES_AT, CONSUMED_AT)
                .from(CAPTCHA)
                .where(ID.eq(UuidBytes.toBytes(captchaId.uuid())))
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new CaptchaChallenge(captchaId, row.get(PURPOSE), row.get(CODE_HASH),
                utc(row.get(CREATED_AT)), utc(row.get(EXPIRES_AT)),
                row.get(CONSUMED_AT) == null ? null : utc(row.get(CONSUMED_AT))));
    }

    @Override
    public boolean consume(PublicId captchaId, Instant now) {
        return dsl.update(CAPTCHA)
                .set(CONSUMED_AT, utc(now))
                .where(ID.eq(UuidBytes.toBytes(captchaId.uuid())))
                .and(CONSUMED_AT.isNull())
                .execute() > 0;
    }

    @Override
    public void purgeExpired(Instant now) {
        dsl.deleteFrom(CAPTCHA)
                .where(CONSUMED_AT.isNotNull())
                .or(EXPIRES_AT.le(utc(now)))
                .execute();
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant utc(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}

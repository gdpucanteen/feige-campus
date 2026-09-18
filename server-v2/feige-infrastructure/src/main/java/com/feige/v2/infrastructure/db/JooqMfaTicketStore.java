package com.feige.v2.infrastructure.db;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.MfaTicketStore;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code mfa_enrollment_ticket} 的 jOOQ 实现（V8 建表，V9 之前无法使用）。
 *
 * <p>两个易错点都按 CAS 处理：
 * <ul>
 *   <li>{@link #consumeCode} 用 {@code WHERE last_used_code_hash <=> 期望值} 的 NULL 安全比较，
 *       否则"读—比—写"的间隙里同一个校验码可以被并发用掉两次；</li>
 *   <li>{@link #transition} 按期望态收窄，PENDING→CONFIRMED 在并发下只会成功一次。</li>
 * </ul>
 */
public final class JooqMfaTicketStore implements MfaTicketStore {

    private static final Table<?> TICKET = table(name("mfa_enrollment_ticket"));
    private static final Field<byte[]> SECRET_REF = field(name("secret_ref"), byte[].class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> SECRET_CT = field(name("secret_ciphertext"), byte[].class);
    private static final Field<String> URI_DIGEST = field(name("provisioning_uri_digest"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CONFIRMED_AT = field(name("confirmed_at"), LocalDateTime.class);
    private static final Field<String> LAST_CODE = field(name("last_used_code_hash"), String.class);
    private static final Field<String> INVALIDATED_REASON = field(name("invalidated_reason"), String.class);

    private final DSLContext dsl;

    public JooqMfaTicketStore(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Ticket> find(String secretRef) {
        Record row = dsl.select(SECRET_REF, ACCOUNT_ID, TENANT_ID, SECRET_CT, URI_DIGEST, STATE, CREATED_AT,
                        EXPIRES_AT, CONFIRMED_AT, LAST_CODE, INVALIDATED_REASON)
                .from(TICKET)
                .where(SECRET_REF.eq(refBytes(secretRef)))
                .fetchOne();
        return row == null ? Optional.empty() : Optional.of(map(row));
    }

    @Override
    public void insert(Ticket ticket) {
        try {
            dsl.insertInto(TICKET)
                    .set(SECRET_REF, refBytes(ticket.secretRef()))
                    .set(ACCOUNT_ID, UuidBytes.toBytes(ticket.accountId().uuid()))
                    .set(TENANT_ID, ticket.tenantId())
                    .set(SECRET_CT, ticket.secretCiphertext())
                    .set(URI_DIGEST, ticket.provisioningUriDigest())
                    .set(STATE, ticket.state().name())
                    .set(CREATED_AT, utc(ticket.createdAt()))
                    .set(EXPIRES_AT, utc(ticket.expiresAt()))
                    .set(CONFIRMED_AT, ticket.confirmedAt() == null ? null : utc(ticket.confirmedAt()))
                    .set(LAST_CODE, ticket.lastUsedCodeHash())
                    .execute();
        } catch (RuntimeException ex) {
            // "0 行"当冲突是错的：INSERT IGNORE 下摘要超列宽也会 0 行，那时告诉调用者
            // "票据引用重复"会把一个写入 bug 伪装成用户可重试的冲突。只认数据库判定的唯一键冲突。
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("绑定票据引用重复: " + ticket.secretRef());
        }
    }

    @Override
    public boolean transition(String secretRef, Ticket.State expected, Ticket.State target, Instant at,
                              String reason) {
        if (!expected.canTransitionTo(target)) {
            throw ErrorCode.CONFLICT.of("MFA 票据不允许从 " + expected + " 迁移到 " + target);
        }
        // 所有 SET 必须在 WHERE 之前链完：UpdateConditionStep 上没有 set()，
        // 先 where 再想补一列就只能在类型上另起一支语句。
        var set = dsl.update(TICKET).set(STATE, target.name());
        if (target == Ticket.State.CONFIRMED) {
            set = set.set(CONFIRMED_AT, utc(at));
        }
        if (target == Ticket.State.INVALIDATED) {
            set = set.set(INVALIDATED_REASON, truncate(reason));
        }
        return set.where(SECRET_REF.eq(refBytes(secretRef)))
                .and(STATE.eq(expected.name()))
                .execute() > 0;
    }

    @Override
    public boolean consumeCode(String secretRef, String expectedPrevious, String newCodeHash) {
        var step = dsl.update(TICKET)
                .set(LAST_CODE, newCodeHash)
                .where(SECRET_REF.eq(refBytes(secretRef)));
        // MySQL 的 <=> 才能把"上次没用过"(NULL) 也当成一个可比对的期望值。
        step = expectedPrevious == null
                ? step.and(LAST_CODE.isNull())
                : step.and(LAST_CODE.eq(expectedPrevious));
        return step.execute() > 0;
    }

    private Ticket map(Record row) {
        return new Ticket(utf8(row.get(SECRET_REF)),
                new PublicId(UuidBytes.fromBytes(row.get(ACCOUNT_ID))),
                row.get(TENANT_ID),
                row.get(SECRET_CT),
                row.get(URI_DIGEST),
                Ticket.State.require(row.get(STATE)),
                row.get(CREATED_AT).toInstant(ZoneOffset.UTC),
                row.get(EXPIRES_AT).toInstant(ZoneOffset.UTC),
                row.get(CONFIRMED_AT) == null ? null : row.get(CONFIRMED_AT).toInstant(ZoneOffset.UTC),
                row.get(LAST_CODE),
                row.get(INVALIDATED_REASON));
    }

    private static byte[] refBytes(String secretRef) {
        return secretRef.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String utf8(byte[] value) {
        return new String(value, java.nio.charset.StandardCharsets.UTF_8);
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
}

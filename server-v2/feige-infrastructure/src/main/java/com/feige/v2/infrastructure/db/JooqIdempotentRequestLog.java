package com.feige.v2.infrastructure.db;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.observability.V2Metrics;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code idempotency_record} 的 jOOQ 实现：幂等以数据库唯一主键为事实，Redis 只做热点加速。
 *
 * <p>{@code record} 用 {@code INSERT ... ON DUPLICATE KEY UPDATE scoped_key=scoped_key} 而不是先查后写：
 * 并发下"查不到就写"会让同一笔提交产生两个账号或两条认证记录，而这一次用户真的被扣了钱。
 * 因此本方法返回"是否由本次调用首次写入"，调用方必须据此决定是重放旧结果还是继续执行。
 */
public final class JooqIdempotentRequestLog implements IdempotentRequestLog {

    private static final Table<?> RECORD = table(name("idempotency_record"));
    private static final Field<String> SCOPED_KEY = field(name("scoped_key"), String.class);
    private static final Field<String> REQUEST_HASH = field(name("request_hash"), String.class);
    private static final Field<byte[]> SNAPSHOT = field(name("response_snapshot_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;
    private final java.time.Duration retention;
    private V2Metrics metrics = V2Metrics.noop();

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public JooqIdempotentRequestLog(DSLContext dsl, AesGcmCipher cipher, java.time.Duration retention) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.retention = Objects.requireNonNull(retention, "retention");
    }

    @Override
    public Optional<RecordedResult> find(String scopedKey) {
        if (scopedKey == null || scopedKey.isBlank()) {
            return Optional.empty();
        }
        Record row = dsl.select(REQUEST_HASH, SNAPSHOT, CREATED_AT)
                .from(RECORD)
                .where(SCOPED_KEY.eq(scopedKey))
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        byte[] snapshot = row.get(SNAPSHOT);
        String resultRef = snapshot == null ? null
                : cipher.decryptToText(snapshot, aad(scopedKey));
        return Optional.of(new RecordedResult(row.get(REQUEST_HASH), resultRef,
                row.get(CREATED_AT).toInstant(ZoneOffset.UTC)));
    }

    @Override
    public void record(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt) {
        Objects.requireNonNull(occurredAt, "occurredAt");
        dsl.insertInto(RECORD)
                .set(SCOPED_KEY, requireKey(scopedKey))
                .set(REQUEST_HASH, hashOf(requestFingerprint))
                .set(SNAPSHOT, resultRef == null ? null : cipher.encrypt(resultRef, aad(scopedKey)))
                .set(CREATED_AT, utc(occurredAt))
                .set(EXPIRES_AT, utc(occurredAt.plus(retention)))
                // 已存在即视为重放：绝不覆盖首次结果，否则"重放返回首次响应"这条保证失去依据。
                .onDuplicateKeyUpdate().set(SCOPED_KEY, scopedKey)
                .execute();
    }

    @Override
    public void complete(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt) {
        String key = requireKey(scopedKey);
        int updated = dsl.update(RECORD)
                .set(REQUEST_HASH, hashOf(requestFingerprint))
                .set(SNAPSHOT, resultRef == null ? null : cipher.encrypt(resultRef, aad(key)))
                .set(CREATED_AT, utc(occurredAt))
                .set(EXPIRES_AT, utc(occurredAt.plus(retention)))
                .where(SCOPED_KEY.eq(key).and(SNAPSHOT.isNull()))
                .execute();
        if (updated == 0 && find(key).isEmpty()) {
            record(key, requestFingerprint, resultRef, occurredAt);
        }
    }

    @Override
    public void abandon(String scopedKey) {
        dsl.deleteFrom(RECORD).where(SCOPED_KEY.eq(requireKey(scopedKey)).and(SNAPSHOT.isNull())).execute();
    }

    /** @return true 表示这一行由本次调用首次写入，调用方才可以继续执行副作用 */
    public boolean tryReserve(String scopedKey, String requestFingerprint, Instant occurredAt) {
        String key = requireKey(scopedKey);
        try {
            dsl.insertInto(RECORD)
                    .set(SCOPED_KEY, key)
                    .set(REQUEST_HASH, hashOf(requestFingerprint))
                    .set(SNAPSHOT, (byte[]) null)
                    .set(CREATED_AT, utc(occurredAt))
                    .set(EXPIRES_AT, utc(occurredAt.plus(retention)))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            // 只有数据库确认的唯一键冲突才是"重放"。原先 INSERT IGNORE 下任何被降级成 warning
            // 的写入失败都会返回 0 行，调用方据此把一次从未登记的请求当成重放放过（或反之跳过副作用）。
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
            metrics.idempotentReplay("identity");
            return false;
        }
    }

    /** 同键不同体必须拒绝：由调用方在拿到首次 hash 后比对，这里只提供写入与读取。 */
    public String requestHashOf(String scopedKey) {
        return dsl.select(REQUEST_HASH).from(RECORD).where(SCOPED_KEY.eq(scopedKey))
                .fetchOne(REQUEST_HASH);
    }

    public int purgeExpired(Instant now) {
        return dsl.deleteFrom(RECORD).where(EXPIRES_AT.lt(utc(now))).execute();
    }

    private static String requireKey(String scopedKey) {
        if (scopedKey == null || scopedKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等作用域键不得为空");
        }
        if (scopedKey.length() > 320) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等作用域键超过 320 字符列宽");
        }
        return scopedKey;
    }

    private static String hashOf(String fingerprint) {
        if (fingerprint == null) {
            throw ErrorCode.VALIDATION_FAILED.of("请求指纹不得为空");
        }
        // 调用方已给出规范化指纹；这里仍统一压成 64 位十六进制，避免列宽被超长指纹撑爆。
        return fingerprint.length() == 64 && fingerprint.chars().allMatch(JooqIdempotentRequestLog::isHexDigit)
                ? fingerprint
                : AesGcmCipher.sha256Hex(fingerprint.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isHexDigit(int ch) {
        return (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
    }

    private static String aad(String scopedKey) {
        return "idempotency:" + scopedKey;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}

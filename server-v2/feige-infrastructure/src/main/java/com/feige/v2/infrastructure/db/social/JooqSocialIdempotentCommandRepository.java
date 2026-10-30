package com.feige.v2.infrastructure.db.social;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.social.port.IdempotentCommandRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 社交命令幂等的 jOOQ 实现：复用 GLOBAL 表 {@code idempotency_record}（V2），
 * 键加 {@code social-cmd:} 前缀与其它上下文的幂等键隔离（表按 scoped_key 主键共享，
 * 无前缀则评论与登录可能撞出假重放）。
 *
 * <p>三态协议（端口 {@link IdempotentCommandRepository}）：占位、结果与释放都是数据库事实——
 * <ul>
 *   <li>{@link #start}：裸 INSERT（禁 onConflictDoNothing，理由见
 *       {@link DuplicateKeys}），1062 后重读区分三态：快照已写 = REPLAY、
 *       未写 = IN_FLIGHT、指纹不同 = {@code IDEMPOTENT_KEY_REUSED}（同键不同体）。</li>
 *   <li>{@link #complete}：CAS 写首次结果（{@code WHERE response_snapshot_ciphertext IS NULL}，
 *       查影响行数）；二次 complete 是调用方 bug，必须可见地失败。</li>
 *   <li>{@link #abandon}：只删除未写结果的占位；已完成的结果绝不释放（重放保证不可回退）。</li>
 * </ul>
 * 结果快照按 AES-256-GCM 加密（列已登记 PII），AAD 绑完整作用域键。
 */
public final class JooqSocialIdempotentCommandRepository implements IdempotentCommandRepository {

    private static final Table<?> RECORD = table(name("idempotency_record"));
    private static final Field<String> SCOPED_KEY = field(name("scoped_key"), String.class);
    private static final Field<String> REQUEST_HASH = field(name("request_hash"), String.class);
    private static final Field<byte[]> SNAPSHOT = field(name("response_snapshot_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);

    static final String KEY_PREFIX = "social-cmd:";
    static final int KEY_WIDTH = 320;

    private final DSLContext dsl;
    private final AesGcmCipher cipher;
    private final com.feige.v2.kernel.time.TimeProvider time;
    private final java.time.Duration retention;
    private V2Metrics metrics = V2Metrics.noop();

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public JooqSocialIdempotentCommandRepository(DSLContext dsl, AesGcmCipher cipher,
                                                 com.feige.v2.kernel.time.TimeProvider time,
                                                 java.time.Duration retention) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.time = Objects.requireNonNull(time, "time");
        if (retention == null || retention.isZero() || retention.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等占位的保留期必须为正");
        }
        this.retention = retention;
    }

    @Override
    public State start(String scopedKey, PublicId actorId, String action) {
        String key = socialKey(scopedKey);
        Instant now = time.now();
        try {
            dsl.insertInto(RECORD)
                    .set(SCOPED_KEY, key)
                    .set(REQUEST_HASH, fingerprint(actorId, action))
                    .set(SNAPSHOT, (byte[]) null)
                    .set(CREATED_AT, utc(now))
                    .set(EXPIRES_AT, utc(now.plus(retention)))
                    .execute();
            return State.PROCEED;
        } catch (RuntimeException ex) {
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
            return classifyExisting(key, actorId, action);
        }
    }

    private State classifyExisting(String key, PublicId actorId, String action) {
        // 当前读：判重必须看见别的事务刚提交的占有行（money 侧教训的纵深防御）。
        Record row = dsl.select(REQUEST_HASH, SNAPSHOT).from(RECORD).where(SCOPED_KEY.eq(key)).limit(1)
                .forUpdate().fetchOne();
        if (row == null) {
            throw ErrorCode.INTERNAL_ERROR.of("幂等占位 " + key + " 报唯一键冲突后重读不到行，数据库状态异常");
        }
        String storedHash = row.get(REQUEST_HASH);
        if (!fingerprint(actorId, action).equals(storedHash)) {
            // 同键不同体：操作者或动作不一致，不能把它误判成重放。
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键已被不同请求占用（操作者/动作不一致）: " + key);
        }
        if (row.get(SNAPSHOT) == null) {
            return State.IN_FLIGHT;
        }
        metrics.idempotentReplay("social");
        return State.REPLAY;
    }

    @Override
    public Optional<String> existingResult(String scopedKey) {
        Record row = dsl.select(SNAPSHOT).from(RECORD).where(SCOPED_KEY.eq(socialKey(scopedKey))).limit(1).fetchOne();
        if (row == null || row.get(SNAPSHOT) == null) {
            return Optional.empty();
        }
        return Optional.of(cipher.decryptToText(row.get(SNAPSHOT), aad(socialKey(scopedKey))));
    }

    @Override
    public void complete(String scopedKey, String resultRef) {
        String key = socialKey(scopedKey);
        Objects.requireNonNull(resultRef, "resultRef");
        int affected = dsl.update(RECORD)
                .set(SNAPSHOT, cipher.encrypt(resultRef, aad(key)))
                .where(SCOPED_KEY.eq(key))
                .and(SNAPSHOT.isNull())
                .execute();
        if (affected == 0) {
            Record row = dsl.select(SNAPSHOT).from(RECORD).where(SCOPED_KEY.eq(key)).limit(1).fetchOne();
            if (row == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("幂等占位 " + key + " 不存在，无法登记结果");
            }
            throw ErrorCode.CONFLICT.of("幂等键 " + key + " 的结果已被登记（二次 complete）");
        }
    }

    @Override
    public void abandon(String scopedKey) {
        // 只释放"没有结果"的占位：已完成的结果不可释放，否则重放保证出现缺口。
        dsl.deleteFrom(RECORD)
                .where(SCOPED_KEY.eq(socialKey(scopedKey)))
                .and(SNAPSHOT.isNull())
                .execute();
    }

    private static String socialKey(String scopedKey) {
        if (scopedKey == null || scopedKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等作用域键不得为空");
        }
        String key = KEY_PREFIX + scopedKey;
        if (key.length() > KEY_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等作用域键超过 " + KEY_WIDTH + " 字符列宽");
        }
        return key;
    }

    /** 操作者 + 动作的指纹：作用域键本身已含客户端键，指纹用于检测"同键换体"。 */
    private static String fingerprint(PublicId actorId, String action) {
        if (action == null || action.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等动作不得为空");
        }
        Objects.requireNonNull(actorId, "actorId");
        return AesGcmCipher.sha256Hex((actorId.value() + "|" + action).getBytes(StandardCharsets.UTF_8));
    }

    private static String aad(String key) {
        return "idempotency:" + key;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** 供测试核对：键命名空间不可省略。 */
    static String exposeKey(String scopedKey) {
        return socialKey(scopedKey);
    }
}

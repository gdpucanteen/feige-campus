package com.feige.v2.infrastructure.db.content;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.content.port.IdempotentCommandRepository;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code idempotency_record}（V2，GLOBAL 表）的内容命令幂等实现，
 * 照身份侧已真库验证过的 {@code JooqIdempotentRequestLog} 写法：
 * <ul>
 *   <li>{@link #start} 用普通 INSERT 抢占——唯一主键兜底并发，绝不"先查后插"；
 *     1062 冲突后回读 {@code response_snapshot_ciphertext}：非空即 {@code REPLAY}，
 *     空即 {@code IN_FLIGHT}（同一键仍在执行，客户端按可重试错误退避）；</li>
 *   <li>{@link #complete} 只允许写一次（{@code WHERE response_snapshot_ciphertext IS NULL}）：
 *     "重放返回首次结果"这条保证的前提是首次结果不可被覆盖；0 行时区分"占位已被 abandon"
 *     （RESOURCE_NOT_FOUND）与"已 complete"（CONFLICT）；</li>
 *   <li>{@link #abandon} 只删除未完成的占位（快照仍为 NULL）：业务已成功后再释放占位
 *     会让同一键第二次真的重复创建内容；</li>
 *   <li>{@code request_hash} 绑 {@code actorId:action}：端口的 start 没有请求体指纹入参，
 *     这里以"操作者+动作"为最小指纹满足 NOT NULL 列（不同请求体共键的细化校验留给调用方，
 *     与 identity 的 {@code requestHashOf} 比对路径同理，见交接报告）。</li>
 * </ul>
 */
public final class JooqContentIdempotentCommandRepository implements IdempotentCommandRepository {

    private static final Table<?> RECORD = table(name("idempotency_record"));
    private static final Field<String> SCOPED_KEY = field(name("idempotency_record", "scoped_key"), String.class);
    private static final Field<String> REQUEST_HASH =
            field(name("idempotency_record", "request_hash"), String.class);
    private static final Field<byte[]> SNAPSHOT =
            field(name("idempotency_record", "response_snapshot_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("idempotency_record", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT =
            field(name("idempotency_record", "expires_at"), LocalDateTime.class);

    static final int KEY_MAX_WIDTH = 320;

    private final DSLContext dsl;
    private final AesGcmCipher cipher;
    private final TimeProvider time;
    private final Duration retention;
    private V2Metrics metrics = V2Metrics.noop();

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public JooqContentIdempotentCommandRepository(DSLContext dsl, AesGcmCipher cipher, TimeProvider time,
                                                  Duration retention) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.time = Objects.requireNonNull(time, "time");
        this.retention = Objects.requireNonNull(retention, "retention");
    }

    @Override
    public State start(String scopedKey, PublicId actorId, String action) {
        String key = requireKey(scopedKey);
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(action, "action");
        try {
            dsl.insertInto(RECORD)
                    .set(SCOPED_KEY, key)
                    .set(REQUEST_HASH, hashOf(actorId.value() + ":" + action))
                    .set(SNAPSHOT, (byte[]) null)
                    .set(CREATED_AT, ContentValues.utc(time.now()))
                    .set(EXPIRES_AT, ContentValues.utc(time.now().plus(retention)))
                    .execute();
            return State.PROCEED;
        } catch (RuntimeException ex) {
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
            // 冲突后必须问数据库"它在哪个阶段"：快照非空=已完成（REPLAY），空=仍在执行（IN_FLIGHT）。
            // 当前读：判重必须看见别的事务刚提交的占有行（READ COMMITTED 下普通读也安全，
            // 加锁读是纵深防御——隔离级别被调回 RR 时判重不会静默漏判，money 侧教训）。
            byte[] snapshot = dsl.select(SNAPSHOT).from(RECORD).where(SCOPED_KEY.eq(key))
                    .forUpdate()
                    .fetchOne(SNAPSHOT);
            if (snapshot == null) {
                return State.IN_FLIGHT;
            }
            metrics.idempotentReplay("content");
            return State.REPLAY;
        }
    }

    @Override
    public Optional<String> existingResult(String scopedKey) {
        byte[] snapshot = dsl.select(SNAPSHOT).from(RECORD)
                .where(SCOPED_KEY.eq(requireKey(scopedKey)))
                .fetchOne(SNAPSHOT);
        if (snapshot == null) {
            return Optional.empty();
        }
        return Optional.of(cipher.decryptToText(snapshot, aad(scopedKey)));
    }

    @Override
    public void complete(String scopedKey, String resultRef) {
        String key = requireKey(scopedKey);
        Objects.requireNonNull(resultRef, "resultRef");
        int affected = dsl.update(RECORD)
                .set(SNAPSHOT, cipher.encrypt(resultRef, aad(key)))
                .where(SCOPED_KEY.eq(key))
                .and(SNAPSHOT.isNull())
                .execute();
        if (affected == 0) {
            boolean exists = dsl.fetchExists(dsl.selectOne().from(RECORD).where(SCOPED_KEY.eq(key)));
            if (exists) {
                throw ErrorCode.CONFLICT.of("幂等键已完成，首次结果不可覆盖: " + key);
            }
            throw ErrorCode.RESOURCE_NOT_FOUND.of("幂等占位不存在，无法完成: " + key);
        }
    }

    @Override
    public void abandon(String scopedKey) {
        String key = requireKey(scopedKey);
        // 只释放未完成的占位：已完成的结果是"重放返回首次结果"的事实，删除它等于作废该保证。
        dsl.deleteFrom(RECORD)
                .where(SCOPED_KEY.eq(key))
                .and(SNAPSHOT.isNull())
                .execute();
    }

    /** 供 worker 清理过期记录：幂等记录保留期到点即可回收，重放窗口随之关闭。 */
    @Override
    public int purgeExpired(java.time.Instant now) {
        return dsl.deleteFrom(RECORD).where(EXPIRES_AT.lt(ContentValues.utc(now))).execute();
    }

    private static String requireKey(String scopedKey) {
        if (scopedKey == null || scopedKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等作用域键不得为空");
        }
        if (scopedKey.length() > KEY_MAX_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等作用域键超过 " + KEY_MAX_WIDTH + " 字符列宽");
        }
        return scopedKey;
    }

    private static String hashOf(String fingerprint) {
        return AesGcmCipher.sha256Hex(fingerprint.getBytes(StandardCharsets.UTF_8));
    }

    private static String aad(String scopedKey) {
        return "idempotency:" + scopedKey;
    }
}

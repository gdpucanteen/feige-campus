package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.money.port.IdempotentCommandRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code idempotency_record} 的命令级幂等仓储（与身份侧 {@code JooqIdempotentRequestLog}
 * 共表但互不踩线：本项目利用 AAD 把两边的密文按 scoped_key 绑行，密文互换必解不开）。
 *
 * <p>三条资金语义：
 * <ul>
 *   <li>{@link #reserve} 直接 INSERT 抢占：命中主键后回读校验请求指纹——同请求体返回既有记录
 *       （{@code createdThisCall=false}），不同请求体抛 {@code IDEMPOTENT_KEY_REUSED}。
 *       绝不用"INSERT 略过冲突"伪装幂等：列宽溢出、非空违规这类真 bug 必须照抛。</li>
 *   <li>请求指纹原文以密文另存（{@code request_hash} 只存 SHA-256）：
 *       重放时能原样取回指纹填充 {@link CommandRecord#requestDigest}，
 *       让 {@code requireSameRequest} 在应用层也能完成一致性校验。</li>
 *   <li>{@link #abandon} 只清除未完成的占有（WHERE completed_at IS NULL）：
 *       已落资金事实的失败绝不撤销占位，否则同一把键会开出第二笔。</li>
 * </ul>
 */
public final class JooqIdempotentCommandRepository implements IdempotentCommandRepository {

    private static final Table<?> RECORD = table(name("idempotency_record"));

    private static final Field<String> SCOPED_KEY = field(name("idempotency_record", "scoped_key"), String.class);
    private static final Field<String> REQUEST_HASH =
            field(name("idempotency_record", "request_hash"), String.class);
    private static final Field<byte[]> SNAPSHOT =
            field(name("idempotency_record", "response_snapshot_ciphertext"), byte[].class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("idempotency_record", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> EXPIRES_AT =
            field(name("idempotency_record", "expires_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> ACTOR_ID = field(name("idempotency_record", "actor_id"), byte[].class);
    private static final Field<byte[]> DIGEST_CIPHERTEXT =
            field(name("idempotency_record", "request_digest_ciphertext"), byte[].class);
    private static final Field<java.time.LocalDateTime> COMPLETED_AT =
            field(name("idempotency_record", "completed_at"), java.time.LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {SCOPED_KEY, REQUEST_HASH, ACTOR_ID, DIGEST_CIPHERTEXT, SNAPSHOT,
            CREATED_AT, COMPLETED_AT, EXPIRES_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;
    private final Duration retention;
    private V2Metrics metrics = V2Metrics.noop();

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public JooqIdempotentCommandRepository(DSLContext dsl, AesGcmCipher cipher, Duration retention) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.retention = Objects.requireNonNull(retention, "retention");
        if (retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("幂等记录保留期必须为正");
        }
    }

    @Override
    public Optional<CommandRecord> find(String scopedKey) {
        if (scopedKey == null || scopedKey.isBlank()) {
            return Optional.empty();
        }
        Record row = dsl.select(COLUMNS).from(RECORD)
                .where(SCOPED_KEY.eq(scopedKey))
                .limit(1)
                .fetchOne();
        return row == null ? Optional.empty() : Optional.of(map(scopedKey, row, null, null, false));
    }

    @Override
    public CommandRecord reserve(String scopedKey, PublicId actorId, String requestDigest, Instant now) {
        Objects.requireNonNull(actorId, "actorId");
        requireDigest(requestDigest);
        Objects.requireNonNull(now, "now");
        try {
            dsl.insertInto(RECORD)
                    .set(SCOPED_KEY, requireKey(scopedKey))
                    .set(REQUEST_HASH, sha256Hex(requestDigest))
                    .set(ACTOR_ID, UuidBytes.toBytes(actorId.uuid()))
                    .set(DIGEST_CIPHERTEXT, sealDigest(scopedKey, requestDigest))
                    .set(SNAPSHOT, (byte[]) null)
                    .set(CREATED_AT, utc(now))
                    .set(EXPIRES_AT, utc(now.plus(retention)))
                    .set(COMPLETED_AT, (java.time.LocalDateTime) null)
                    .execute();
            return new CommandRecord(scopedKey, actorId, requestDigest, null, now, null, true);
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 判重分支必须当前读：可重复读快照里的普通 SELECT 看不见"刚赢下这把键"的那个事务
            // 提交的行——重复键错误只证明有那么一行，而本事务的快照可能早于它的提交
            // （多步写接上 UnitOfWork 后这一步就在同一事务内，实测会 NPE）。
            // 锁读会等对方事务结束：看到已提交的行就按重放处理，一行都没有说明对方回滚了。
            Record existing = fetchRowForUpdate(scopedKey);
            if (existing == null) {
                // 重复键与锁读之间占有行被并发清掉（过期接管/回滚）：这是可恢复的争用窗口，
                // 按"可重试 409"返回而不是不可重试的 CONFLICT——客户端带同一把键原样重放，
                // 会重新竞争占有并收敛到首次结果（W2-E2E-P0-3：争用不得变 500，也不得假死）。
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT
                        .of("幂等键 " + requireKey(scopedKey) + " 的占有方尚未提交或已回滚，请重试");
            }
            String storedDigest = openDigest(scopedKey, existing);
            boolean sameRequest = sha256Hex(requestDigest).equals(existing.get(REQUEST_HASH))
                    && (storedDigest == null || storedDigest.equals(requestDigest));
            if (!sameRequest) {
                // 同键不同请求体：必须拒绝——否则一个泄露的幂等键能把 100 元的支付换成 1 元。
                throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键 " + scopedKey + " 被不同请求体复用");
            }
            CommandRecord replayed = map(requireKey(scopedKey), existing, actorId, now, false);
            if (replayed.completed()) {
                metrics.idempotentReplay("money");
                return replayed;
            }
            if (isExpired(existing, now)) {
                // 过期接管（HANDOFF §15.5.5）：占有未完成但保留期已过——发单方已死。
                // §16 起 reserve 与 complete 在同一事务里提交，新代码不会产生这种行；
                // 这里兜的是历史遗留行。不接管的话，这把键会永久返回 IDEMPOTENT_REPLAY，
                // 客户端只能换键重试——而换键在支付/退款上等于绕开幂等。
                // FOR UPDATE 持有期间删除再重占：并发接管的另一方会在插入时撞新行、
                // 回读到"未过期的受理中"记录，按重放等待，不会双占。
                dsl.deleteFrom(RECORD)
                        .where(SCOPED_KEY.eq(requireKey(scopedKey)))
                        .and(COMPLETED_AT.isNull())
                        .execute();
                return reserve(scopedKey, actorId, requestDigest, now);
            }
            // 仍在受理中：返回"非本次创建"的占位，调用方按 IDEMPOTENT_REPLAY 提示稍后重试。
            return replayed;
        }
    }

    /** 占有是否已过期：expires_at 为空的行（身份侧/历史行）永不接管，保守优先。 */
    private boolean isExpired(Record row, Instant now) {
        java.time.LocalDateTime expiresAt = row.get(EXPIRES_AT);
        return expiresAt != null && expiresAt.isBefore(utc(now));
    }

    @Override
    public CommandRecord complete(String scopedKey, String resultRef, Instant now) {
        requireKey(scopedKey);
        Objects.requireNonNull(resultRef, "resultRef");
        Objects.requireNonNull(now, "now");
        Record existing = fetchRow(scopedKey);
        if (existing == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("幂等键未占有: " + scopedKey);
        }
        if (existing.get(COMPLETED_AT) != null && existing.get(SNAPSHOT) != null) {
            // 已完成：幂等地返回首次结果，绝不覆盖——那是"重放返回首次响应"保证的根基。
            return map(requireKey(scopedKey), existing, null, now, false);
        }
        dsl.update(RECORD)
                .set(SNAPSHOT, cipher.encrypt(resultRef, aad(scopedKey, "result")))
                .set(COMPLETED_AT, utc(now))
                .where(SCOPED_KEY.eq(scopedKey))
                .and(COMPLETED_AT.isNull())
                .execute();
        return map(requireKey(scopedKey), fetchRow(scopedKey), null, now, false);
    }

    @Override
    public void abandon(String scopedKey) {
        // 只撤销"正在受理中"的占位；已完成（已有资金事实）的记录必须保留。
        dsl.deleteFrom(RECORD)
                .where(SCOPED_KEY.eq(requireKey(scopedKey)))
                .and(COMPLETED_AT.isNull())
                .and(SNAPSHOT.isNull())
                .execute();
    }

    private Record fetchRow(String scopedKey) {
        return dsl.select(COLUMNS).from(RECORD)
                .where(SCOPED_KEY.eq(scopedKey))
                .limit(1)
                .fetchOne();
    }

    /** 当前读（{@code FOR UPDATE}）：判重之后只有它能保证看见别的事务刚提交的占有行。 */
    private Record fetchRowForUpdate(String scopedKey) {
        return dsl.select(COLUMNS).from(RECORD)
                .where(SCOPED_KEY.eq(scopedKey))
                .limit(1)
                .forUpdate()
                .fetchOne();
    }

    private CommandRecord map(String scopedKey, Record row, PublicId fallbackActor, Instant fallbackNow,
                              boolean createdThisCall) {
        byte[] digestSealed = row.get(DIGEST_CIPHERTEXT);
        String digest = digestSealed == null ? null : cipher.decryptToText(digestSealed, aad(scopedKey, "digest"));
        byte[] snapshot = row.get(SNAPSHOT);
        String resultRef = snapshot == null ? null : cipher.decryptToText(snapshot, aad(scopedKey, "result"));
        Instant createdAt = MoneyValues.instant(row.get(CREATED_AT));
        Instant completedAt = MoneyValues.instant(row.get(COMPLETED_AT));
        PublicId actor = row.get(ACTOR_ID) == null ? fallbackActor
                : PublicId.of(UuidBytes.fromBytes(row.get(ACTOR_ID)));
        return new CommandRecord(scopedKey,
                actor,
                digest,
                resultRef,
                createdAt == null ? fallbackNow : createdAt,
                completedAt,
                createdThisCall);
    }

    private byte[] sealDigest(String scopedKey, String digest) {
        return cipher.encrypt(digest, aad(scopedKey, "digest"));
    }

    private String openDigest(String scopedKey, Record row) {
        byte[] sealed = row.get(DIGEST_CIPHERTEXT);
        if (sealed == null) {
            // 历史行/身份侧行没有指纹原文：退化为只按 hash 比对（reserve 的调用方已先查 hash）。
            return null;
        }
        return cipher.decryptToText(sealed, aad(scopedKey, "digest"));
    }

    private static String aad(String scopedKey, String purpose) {
        return "money:idempotency:" + scopedKey + ":" + purpose;
    }

    private static String requireKey(String scopedKey) {
        if (scopedKey == null || scopedKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等键作用域不得为空");
        }
        return scopedKey;
    }

    private static void requireDigest(String digest) {
        if (digest == null || digest.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等命令必须携带请求指纹");
        }
    }

    /** {@code request_hash} 是 CHAR(64)：指纹必须定长摘要化，原文进密文列。 */
    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }
}

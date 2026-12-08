package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandReceiptCodeRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_receipt_code} 的 jOOQ 仓储：一个订单一条收货码事实（PK order_id），明文永不落库。
 *
 * <p>错误计数与重置全部走条件更新（expected attempts + version 同时进 WHERE）——并发提交错误码时
 * 只有一个 UPDATE 能推进计数，0 行受影响返回 false 由应用层翻译成"重读后重试"，
 * 绝不用读改写覆盖（那是把计数倒回去、让攻击者多试几次的经典漏洞）。
 */
public final class JooqErrandReceiptCodeRepository implements ErrandReceiptCodeRepository {

    private static final Table<?> CODE = table(name("errand_receipt_code"));

    private static final Field<byte[]> ORDER_ID = field(name("errand_receipt_code", "order_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_receipt_code", "tenant_id"), Long.class);
    private static final Field<String> CODE_HASH = field(name("errand_receipt_code", "code_hash"), String.class);
    private static final Field<String> CODE_SALT = field(name("errand_receipt_code", "code_salt"), String.class);
    private static final Field<byte[]> CODE_CIPHERTEXT =
            field(name("errand_receipt_code", "code_ciphertext"), byte[].class);
    private static final Field<Integer> MAX_ATTEMPTS =
            field(name("errand_receipt_code", "max_attempts"), Integer.class);
    private static final Field<Integer> ATTEMPTS = field(name("errand_receipt_code", "attempts"), Integer.class);
    private static final Field<LocalDateTime> LOCKED_UNTIL =
            field(name("errand_receipt_code", "locked_until"), LocalDateTime.class);
    private static final Field<Integer> RESET_COUNT =
            field(name("errand_receipt_code", "reset_count"), Integer.class);
    private static final Field<LocalDateTime> LAST_ATTEMPT_AT =
            field(name("errand_receipt_code", "last_attempt_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> GENERATED_AT =
            field(name("errand_receipt_code", "generated_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("errand_receipt_code", "version"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_receipt_code", "updated_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ORDER_ID, TENANT_ID, CODE_HASH, CODE_SALT, CODE_CIPHERTEXT,
            MAX_ATTEMPTS, ATTEMPTS, LOCKED_UNTIL, RESET_COUNT, LAST_ATTEMPT_AT, GENERATED_AT, VERSION,
            UPDATED_AT};

    private final DSLContext dsl;

    public JooqErrandReceiptCodeRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(ReceiptCode code) {
        Objects.requireNonNull(code, "code");
        requireFreshVersion(code.version(), "收货码", code.orderId());
        try {
            dsl.insertInto(CODE)
                    .set(ORDER_ID, UuidBytes.toBytes(code.orderId().uuid()))
                    .set(TENANT_ID, code.tenantId())
                    .set(CODE_HASH, code.hash())
                    .set(CODE_SALT, code.saltVersion())
                    .set(CODE_CIPHERTEXT, code.displayCiphertext())
                    .set(MAX_ATTEMPTS, code.maxAttempts())
                    .set(ATTEMPTS, code.attempts())
                    .set(LOCKED_UNTIL, utc(code.lockedUntil()))
                    .set(RESET_COUNT, code.resetCount())
                    .set(LAST_ATTEMPT_AT, utc(code.lastAttemptAt()))
                    .set(GENERATED_AT, utc(code.generatedAt()))
                    .set(VERSION, code.version())
                    .set(UPDATED_AT, utc(code.generatedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            // 送达重放的并发兜底：唯一键（PK order_id）冲突 → false，应用层先 exists 判幂等。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public Optional<ReceiptCode> find(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(COLUMNS)
                .from(CODE)
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Status> status(long tenantId, PublicId orderId) {
        return dsl.select(ATTEMPTS, MAX_ATTEMPTS, LOCKED_UNTIL, RESET_COUNT).from(CODE)
                .where(TENANT_ID.eq(tenantId).and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid()))))
                .fetchOptional(row -> new Status(row.value1(), row.value2(), instant(row.value3()), row.value4()));
    }

    @Override
    public boolean exists(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        Integer counted = dsl.selectCount()
                .from(CODE)
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .fetchOne(0, Integer.class);
        return counted != null && counted > 0;
    }

    /**
     * 记一次错误尝试：attempts 推进必须从 expectedAttempts 出发，锁定时刻由应用层按快照上限算好传入。
     *
     * <p>本次失败触达上限（{@code lockedUntil != null}）时<b>同时把计数清零</b>：锁定状态由
     * {@code locked_until} 独立承载，锁定期满即解锁，此后就是一整轮新的尝试机会。不这样做时
     * （只递增不清零）解锁后 attempts 仍停在 maxAttempts，下一次失败立刻再锁——「解锁即再锁、
     * 实质只剩 1 次机会」（P2-25）。这与 {@link #reset} 的 {@code ATTEMPTS = 0} + 清锁口径对称。
     */
    @Override
    public boolean recordFailedAttempt(long tenantId, PublicId orderId, int expectedAttempts, Instant at,
                                       Instant lockedUntil, long expectVersion) {
        Objects.requireNonNull(orderId, "orderId");
        int affected = dsl.update(CODE)
                .set(ATTEMPTS, lockedUntil == null ? expectedAttempts + 1 : 0)
                .set(LOCKED_UNTIL, utc(lockedUntil))
                .set(LAST_ATTEMPT_AT, utc(at))
                .set(VERSION, expectVersion + 1)
                .set(UPDATED_AT, utc(at))
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(ATTEMPTS.eq(expectedAttempts))
                .and(VERSION.eq(expectVersion))
                .execute();
        return affected > 0;
    }

    /** 成功核验：审计事实保留 attempts 终值与锁定历史，不删行、不清零。 */
    @Override
    public boolean markVerified(long tenantId, PublicId orderId, int expectedAttempts, Instant at,
                                long expectVersion) {
        Objects.requireNonNull(orderId, "orderId");
        int affected = dsl.update(CODE)
                .set(LAST_ATTEMPT_AT, utc(at))
                .set(VERSION, expectVersion + 1)
                .set(UPDATED_AT, utc(at))
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(ATTEMPTS.eq(expectedAttempts))
                .and(VERSION.eq(expectVersion))
                .execute();
        return affected > 0;
    }

    /** 重置：新哈希 + 计数清零 + 解锁 + reset_count 递增；旧哈希被覆盖（旧码即废）。 */
    @Override
    public boolean reset(long tenantId, PublicId orderId, String nextHash, String saltVersion, byte[] displayCiphertext, int maxAttempts,
                         Instant at, long expectVersion) {
        Objects.requireNonNull(orderId, "orderId");
        int affected = dsl.update(CODE)
                .set(CODE_HASH, nextHash)
                .set(CODE_CIPHERTEXT, displayCiphertext)
                .set(CODE_SALT, saltVersion)
                .set(MAX_ATTEMPTS, maxAttempts)
                .set(ATTEMPTS, 0)
                .set(LOCKED_UNTIL, (LocalDateTime) null)
                .set(RESET_COUNT, field(name("errand_receipt_code", "reset_count"), Integer.class).add(1))
                .set(GENERATED_AT, utc(at))
                .set(VERSION, expectVersion + 1)
                .set(UPDATED_AT, utc(at))
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                .execute();
        return affected > 0;
    }

    private ReceiptCode map(Record row) {
        PublicId codeOrderId = requireColumn(id(row.get(ORDER_ID)), "order_id", "收货码", null);
        return new ReceiptCode(
                codeOrderId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "收货码", codeOrderId),
                requireColumn(row.get(CODE_HASH), "code_hash", "收货码", codeOrderId),
                requireColumn(row.get(CODE_SALT), "code_salt", "收货码", codeOrderId),
                row.get(CODE_CIPHERTEXT),
                requireColumn(row.get(MAX_ATTEMPTS), "max_attempts", "收货码", codeOrderId),
                requireColumn(row.get(ATTEMPTS), "attempts", "收货码", codeOrderId),
                instant(row.get(LOCKED_UNTIL)),
                requireColumn(row.get(RESET_COUNT), "reset_count", "收货码", codeOrderId),
                instant(row.get(LAST_ATTEMPT_AT)),
                requireInstant(row.get(GENERATED_AT), "generated_at", "收货码", codeOrderId),
                requireColumn(row.get(VERSION), "version", "收货码", codeOrderId));
    }
}

package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code commerce_command_claim} 的 jOOQ 实现：命令幂等照
 * {@code db.JooqIdempotentRequestLog#tryReserve} 的语义——抢占即普通 INSERT，
 * 只有数据库判定的唯一键冲突才是"已被抢占"，调用方据此走重放分支。
 *
 * <p>"已处理"记录携带首次结果 {@code result_id}（预生成的聚合 ID）：
 * 进程在 complete 前崩溃时重放方拿到的仍是同一个聚合 ID，不会产生第二条订单。
 * {@link #abandon} 只删除 completed_at IS NULL 的行——与 complete 互斥是谓词保证的，
 * 完成/释放赛跑时输家影响 0 行，已完成的结果绝不会被误删。
 */
public final class JooqIdempotentCommandRepository implements IdempotentCommandRepository {

    private static final Table<?> CLAIMS = table(name("commerce_command_claim"));
    private static final int KEY_WIDTH = 320;
    private static final int ACTION_WIDTH = 64;

    private static final Field<String> SCOPED_KEY = field(name("commerce_command_claim", "scoped_key"),
            String.class);
    private static final Field<byte[]> ACTOR_ID = field(name("commerce_command_claim", "actor_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("commerce_command_claim", "tenant_id"), Long.class);
    private static final Field<String> ACTION = field(name("commerce_command_claim", "action"), String.class);
    private static final Field<byte[]> RESULT_ID = field(name("commerce_command_claim", "result_id"),
            byte[].class);
    private static final Field<java.time.LocalDateTime> CLAIMED_AT =
            field(name("commerce_command_claim", "claimed_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> COMPLETED_AT =
            field(name("commerce_command_claim", "completed_at"), java.time.LocalDateTime.class);
    private static final Field<String> REQUEST_FINGERPRINT =
            field(name("commerce_command_claim", "request_fingerprint"), String.class);

    private static final Field<?>[] COLUMNS = {ACTOR_ID, TENANT_ID, ACTION, RESULT_ID, CLAIMED_AT, COMPLETED_AT,
            REQUEST_FINGERPRINT};

    private final DSLContext dsl;
    private V2Metrics metrics = V2Metrics.noop();

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public JooqIdempotentCommandRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Claim> lookup(String scopedKey) {
        Record row = dsl.select(COLUMNS)
                .from(CLAIMS)
                .where(SCOPED_KEY.eq(requireKey(scopedKey)))
                // 当前读：重放判定必须看见别的事务刚提交的占有行（READ COMMITTED 下普通读
                // 也安全，这里加锁读是纵深防御——隔离级别被调回 RR 时判重不会静默漏判）。
                .forUpdate()
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new Claim(
                scopedKey,
                requireColumn(id(row.get(ACTOR_ID)), "actor_id", "命令幂等", scopedKey),
                requireColumn(row.get(TENANT_ID), "tenant_id", "命令幂等", scopedKey),
                requireColumn(row.get(ACTION), "action", "命令幂等", scopedKey),
                requireColumn(id(row.get(RESULT_ID)), "result_id", "命令幂等", scopedKey),
                requireInstant(row.get(CLAIMED_AT), "claimed_at", "命令幂等", scopedKey),
                row.get(COMPLETED_AT) == null ? null : requireInstant(row.get(COMPLETED_AT), "completed_at",
                        "命令幂等", scopedKey),
                row.get(REQUEST_FINGERPRINT)));
    }

    @Override
    public boolean tryClaim(Claim claim) {
        Objects.requireNonNull(claim, "claim");
        try {
            dsl.insertInto(CLAIMS)
                    .set(SCOPED_KEY, requireKey(claim.scopedKey()))
                    .set(ACTOR_ID, UuidBytes.toBytes(claim.actorId().uuid()))
                    .set(TENANT_ID, claim.tenantId())
                    .set(ACTION, CommerceValues.truncate(claim.action(), ACTION_WIDTH))
                    .set(RESULT_ID, UuidBytes.toBytes(claim.resultId().uuid()))
                    .set(CLAIMED_AT, utc(claim.claimedAt()))
                    .set(COMPLETED_AT, utc(claim.completedAt()))
                    .set(REQUEST_FINGERPRINT, claim.requestFingerprint())
                    .execute();
        } catch (RuntimeException ex) {
            // 只有唯一键冲突才算"已被抢占/已完成"；其余写入失败原样上抛，
            // 绝不能把"这条数据根本写不进去"误判成重放（JooqIdempotentRequestLog 的教训）。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            metrics.idempotentReplay("commerce");
            return false;
        }
        return true;
    }

    @Override
    public void complete(String scopedKey, PublicId resultId, Instant completedAt) {
        Objects.requireNonNull(resultId, "resultId");
        Objects.requireNonNull(completedAt, "completedAt");
        dsl.update(CLAIMS)
                .set(RESULT_ID, UuidBytes.toBytes(resultId.uuid()))
                .set(COMPLETED_AT, utc(completedAt))
                .where(SCOPED_KEY.eq(requireKey(scopedKey)))
                .execute();
    }

    @Override
    public void abandon(String scopedKey) {
        dsl.deleteFrom(CLAIMS)
                .where(SCOPED_KEY.eq(requireKey(scopedKey)))
                .and(COMPLETED_AT.isNull())
                .execute();
    }

    private static String requireKey(String scopedKey) {
        if (scopedKey == null || scopedKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等作用域键不得为空");
        }
        if (scopedKey.length() > KEY_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("幂等作用域键超过 " + KEY_WIDTH + " 字符列宽");
        }
        return scopedKey;
    }
}

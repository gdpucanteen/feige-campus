package com.feige.v2.infrastructure.db;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.infrastructure.ratelimit.RateLimitPolicy;
import com.feige.v2.platform.port.RateLimitDecision;
import com.feige.v2.platform.port.RateLimitStore;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code rate_limit_bucket} 表的令牌桶存储（限流兜底层；Redis 热路径是另一层，尚未接线）。
 *
 * <p>并发语义与 {@code JooqDeviceSessionRepository} 的版本 CAS 同源，但这里没有 version 列，
 * 用 {@code updated_at} 充当乐观锁标记：读出 {@code (tokens, updated_at)} → 按
 * {@link RateLimitPolicy.TokenBucket#take} 重算 → {@code UPDATE ... WHERE id=? AND updated_at=?}。
 * 0 行受影响即被并发写者抢先，回到重读；读不到行则 INSERT，撞上 {@code uk_bucket} 唯一键
 * （只认 {@link DuplicateKeys#isDuplicateKey} 的 1062 判定，禁止 INSERT IGNORE 把真 bug 伪装成"已存在"）
 * 后同样回到重读。重试耗尽返回拒绝：同一桶键被连续抢走，说明该主体正在并发打这个桶。
 *
 * <p>行不做过期清理：令牌桶没有"窗口"，陈年旧行在下一次访问时按流逝时间整桶补满即自然失效，
 * 按主体维度行数上限可预期（每主体每档位一行），不引入定时任务依赖。
 *
 * <p>档位参数（capacity/refill）以目录为准、每次落库自愈：改了目录后旧行的旧参数会在下一次
 * 取令牌时被覆盖，不需要迁移脚本。
 */
public final class JooqRateLimitStore implements RateLimitStore {

    /** 与 V2__v2_money_and_audit.sql 的 rate_limit_bucket 列一一对应；bootstrap 的 schema 测试按 DDL 复核。 */
    public static final List<String> COLUMN_NAMES = List.of(
            "id", "scope", "principal_hash", "tenant_id",
            "capacity", "refill_per_second", "tokens", "updated_at");

    /** DECIMAL(10,4)：与 DDL 同刻度，持久化舍入用 DOWN——宁可少给 0.0001 个令牌，不可多给。 */
    private static final int TOKEN_SCALE = 4;

    private static final Table<?> BUCKET = table(name("rate_limit_bucket"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> SCOPE = field(name("scope"), String.class);
    private static final Field<String> PRINCIPAL_HASH = field(name("principal_hash"), String.class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<Integer> CAPACITY = field(name("capacity"), Integer.class);
    private static final Field<BigDecimal> REFILL_PER_SECOND = field(name("refill_per_second"), BigDecimal.class);
    private static final Field<BigDecimal> TOKENS = field(name("tokens"), BigDecimal.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);

    /** 同一桶键的重试上限。真库上 2 次内必然收敛；连续 3 次竞争 = 主体在并发打桶，按超限处理。 */
    private static final int MAX_ATTEMPTS = 3;

    private final DSLContext dsl;
    private final List<RateLimitPolicy> catalog;

    public JooqRateLimitStore(DSLContext dsl) {
        this(dsl, RateLimitPolicy.defaults());
    }

    public JooqRateLimitStore(DSLContext dsl, List<RateLimitPolicy> catalog) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.catalog = List.copyOf(Objects.requireNonNull(catalog, "catalog"));
    }

    @Override
    public RateLimitDecision tryAcquire(String scope, String principalHash, Long tenantId, Instant now) {
        // 未登记的档位在这里抛 IllegalArgumentException：装配错误必须响，不允许静默放行。
        RateLimitPolicy policy = RateLimitPolicy.byScope(catalog, requireScope(scope));
        Objects.requireNonNull(principalHash, "principalHash");
        if (principalHash.isBlank() || principalHash.length() > 64) {
            throw new IllegalArgumentException("principalHash 必须是 1~64 字符的摘要值");
        }
        LocalDateTime nowUtc = utc(now);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            Record row = dsl.select(ID, TOKENS, UPDATED_AT).from(BUCKET)
                    .where(SCOPE.eq(scope).and(PRINCIPAL_HASH.eq(principalHash)))
                    .fetchOne();
            RateLimitPolicy.TakeResult taken;
            if (row == null) {
                taken = policy.emptyBucket(now).take(policy, now);
                if (insertFresh(scope, principalHash, tenantId, policy, taken, nowUtc)) {
                    return decisionOf(taken);
                }
                // 1062：并发创建者赢了 uk_bucket，下一轮改走 CAS 更新
                continue;
            }
            // 行里可能留着改档前的旧 capacity：以目录为准重算，令牌超出新容量时 take 内部会截断
            RateLimitPolicy.TokenBucket state = new RateLimitPolicy.TokenBucket(
                    policy.capacity(), policy.refillPerSecond(), row.get(TOKENS).doubleValue(),
                    instant(row.get(UPDATED_AT)));
            taken = state.take(policy, now);
            if (casUpdate(row.get(ID), tenantId, policy, taken, nowUtc, row.get(UPDATED_AT))) {
                return decisionOf(taken);
            }
        }
        return RateLimitDecision.reject(1);
    }

    private boolean insertFresh(String scope, String principalHash, Long tenantId, RateLimitPolicy policy,
                                RateLimitPolicy.TakeResult taken, LocalDateTime nowUtc) {
        try {
            var insert = dsl.insertInto(BUCKET)
                    .set(ID, UuidBytes.toBytes(UUID.randomUUID()))
                    .set(SCOPE, scope)
                    .set(PRINCIPAL_HASH, principalHash)
                    .set(CAPACITY, policy.capacity())
                    .set(REFILL_PER_SECOND, decimal(policy.refillPerSecond()))
                    .set(TOKENS, decimal(taken.state().tokens()))
                    .set(UPDATED_AT, nowUtc);
            if (tenantId != null) {
                insert = insert.set(TENANT_ID, tenantId);
            }
            insert.execute();
            return true;
        } catch (RuntimeException ex) {
            if (DuplicateKeys.isDuplicateKey(ex)) {
                return false;
            }
            throw ex;
        }
    }

    private boolean casUpdate(byte[] rowId, Long tenantId, RateLimitPolicy policy,
                              RateLimitPolicy.TakeResult taken, LocalDateTime nowUtc,
                              LocalDateTime expectedUpdatedAt) {
        var update = dsl.update(BUCKET)
                .set(CAPACITY, policy.capacity())
                .set(REFILL_PER_SECOND, decimal(policy.refillPerSecond()))
                .set(TOKENS, decimal(taken.state().tokens()))
                .set(UPDATED_AT, nowUtc);
        if (tenantId != null) {
            update = update.set(TENANT_ID, tenantId);
        }
        return update.where(ID.eq(rowId).and(UPDATED_AT.eq(expectedUpdatedAt))).execute() == 1;
    }

    private static RateLimitDecision decisionOf(RateLimitPolicy.TakeResult taken) {
        return taken.allowed() ? RateLimitDecision.allow() : RateLimitDecision.reject(taken.retryAfterSeconds());
    }

    private static String requireScope(String scope) {
        Objects.requireNonNull(scope, "scope");
        if (scope.isBlank()) {
            throw new IllegalArgumentException("限流档位名不能为空");
        }
        return scope;
    }

    private static BigDecimal decimal(double value) {
        return BigDecimal.valueOf(value).setScale(TOKEN_SCALE, RoundingMode.DOWN);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime localDateTime) {
        if (localDateTime == null) {
            throw new IllegalArgumentException("rate_limit_bucket.updated_at 为空：令牌桶 CAS 依赖该列，禁止 NULL");
        }
        return localDateTime.toInstant(ZoneOffset.UTC);
    }
}

package com.feige.v2.infrastructure.db.money;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.identity.port.TenantAccountProvisioningPort;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * 建校区时给资金侧备好平台收入户（{@link TenantAccountProvisioningPort} 的实现）。
 *
 * <p>行的形状与 {@code V97__seed_platform_revenue_account.sql} 完全一致：按租户一行、
 * {@code account_nature='REVENUE'}、CNY、余额 0，id 由租户 id 确定性派生。
 * 两处必须保持同一形状——V97 补的是存量学校，本类补的是新建学校，各自幂等：
 *
 * <ul>
 *   <li>确定性 id（合法 UUIDv7 形状：时间戳段置零 + 版本位 7 + 变体位 8 + 低 15 位十六进制放租户 id）
 *       让重复调用撞主键而不是插出第二行；</li>
 *   <li>主键冲突按"已开过户"吞掉，其余失败照抛——建校用例据此整体回滚，
 *       宁可建不出来，也不要建出一所收不了钱的学校。</li>
 * </ul>
 */
public final class JooqTenantAccountProvisioning implements TenantAccountProvisioningPort {

    private static final Table<?> ACCOUNT = DSL.table(DSL.name("ledger_account"));
    private static final Field<byte[]> ID = DSL.field(DSL.name("ledger_account", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = DSL.field(DSL.name("ledger_account", "tenant_id"), Long.class);
    private static final Field<String> KIND = DSL.field(DSL.name("ledger_account", "kind"), String.class);
    private static final Field<String> CURRENCY = DSL.field(DSL.name("ledger_account", "currency"), String.class);
    private static final Field<String> NATURE =
            DSL.field(DSL.name("ledger_account", "account_nature"), String.class);
    private static final Field<Long> BALANCE = DSL.field(DSL.name("ledger_account", "balance_minor"), Long.class);
    private static final Field<Long> FROZEN_AMOUNT =
            DSL.field(DSL.name("ledger_account", "frozen_minor"), Long.class);
    private static final Field<Long> VERSION = DSL.field(DSL.name("ledger_account", "version"), Long.class);
    private static final Field<Boolean> FROZEN = DSL.field(DSL.name("ledger_account", "frozen"), Boolean.class);
    private static final Field<LocalDateTime> OPENED_AT =
            DSL.field(DSL.name("ledger_account", "opened_at"), LocalDateTime.class);

    /** 低于 2^48 的租户 id 才能无损放进 UUID 的低 15 位十六进制。 */
    private static final long MAX_TENANT_ID = 1L << 48;

    private final DSLContext dsl;

    public JooqTenantAccountProvisioning(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void provisionPlatformRevenue(long tenantId, Instant at) {
        requireTenantId(tenantId);
        provision(tenantId, at, "PLATFORM_REVENUE", "REVENUE", accountIdOf(tenantId));
    }

    @Override
    public void provisionPlatformSubsidy(long tenantId, Instant at) {
        requireTenantId(tenantId);
        provision(tenantId, at, "PLATFORM_SUBSIDY", "LIABILITY", subsidyAccountIdOf(tenantId));
    }

    private void provision(long tenantId, Instant at, String kind, String nature, PublicId accountId) {
        Objects.requireNonNull(at, "at");
        try {
            dsl.insertInto(ACCOUNT)
                    .set(ID, UuidBytes.toBytes(accountId.uuid()))
                    .set(TENANT_ID, tenantId)
                    .set(KIND, kind)
                    .set(CURRENCY, "CNY")
                    .set(NATURE, nature)
                    .set(BALANCE, 0L)
                    .set(FROZEN_AMOUNT, 0L)
                    .set(VERSION, 1L)
                    .set(FROZEN, false)
                    .set(OPENED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                    .execute();
        } catch (RuntimeException ex) {
            // 同一租户重试/运维补播种撞确定性主键 = 已经开过户，不是错误
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
        }
    }

    /** 与 V97 同一套派生：00000000-0000-7000-8000-{租户 id 的低 48 位}。 */
    static PublicId accountIdOf(long tenantId) {
        return PublicId.of(UUID.fromString(String.format("00000000-0000-7000-8000-%012x", tenantId)));
    }

    /** 与 V273 同形，使用 UUIDv7 rand_a 的下一个取值避免和收入户主键碰撞。 */
    static PublicId subsidyAccountIdOf(long tenantId) {
        return PublicId.of(UUID.fromString(String.format("00000000-0000-7000-8001-%012x", tenantId)));
    }

    private static void requireTenantId(long tenantId) {
        if (tenantId <= 0 || tenantId >= MAX_TENANT_ID) {
            throw ErrorCode.TENANT_MISMATCH.of("租户 id 超出平台科目 id 的派生范围: " + tenantId);
        }
    }
}

package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.DSLContext;

/**
 * {@link OrderNumberGenerator} 的 jOOQ 实现：{@code commerce_order_counter} 水位发号。
 *
 * <p>发号是单条原子语句（MySQL 官方序列模式）：
 * <pre>
 * INSERT INTO commerce_order_counter (tenant_id, channel, next_value, updated_at)
 *   VALUES (?, ?, LAST_INSERT_ID(1), ?)
 *   ON DUPLICATE KEY UPDATE next_value = LAST_INSERT_ID(next_value + 1), updated_at = ?;
 * SELECT LAST_INSERT_ID();
 * </pre>
 * 全新水位从 1 起；既有水位条件自增。两条语句必须在同一事务/连接内执行
 * （{@code LAST_INSERT_ID()} 是会话变量；调用方使用 {@code JooqUnitOfWork} 时天然满足），
 * 并发下每个会话拿到自己那份号，不存在 {@code MAX+1} 的读—改—写竞态。
 *
 * <p>格式 {@code <SH|ER>-<tenantId>-<yyyyMMdd>-<序号 8 位>}：租户 + 渠道前缀可检索，
 * 序号水位永不回收，因此全局唯一与回放无关地成立。数据库自增主键不出现在任何契约里。
 */
public final class JooqOrderNumberAllocator implements OrderNumberGenerator {

    private static final String ALLOCATE_SQL =
            "insert into `commerce_order_counter` (`tenant_id`, `channel`, `next_value`, `updated_at`) "
                    + "values (?, ?, last_insert_id(?), ?) "
                    + "on duplicate key update `next_value` = last_insert_id(`next_value` + ?), "
                    + "`updated_at` = ?";

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqOrderNumberAllocator(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public String nextOrderNo(long tenantId, Channel channel, Instant at) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(at, "at");
        // LAST_INSERT_ID(expr) 在 VALUES 分支写入 1 并置会话值；冲突分支水位 +1 并置会话值。
        dsl.execute(ALLOCATE_SQL,
                tenantId, channel.name(), 1L, CommerceValues.utc(time.now()), 1L, CommerceValues.utc(time.now()));
        Long allocated = dsl.select(field("last_insert_id()", Long.class)).fetchOne(0, Long.class);
        if (allocated == null || allocated <= 0) {
            throw new IllegalStateException("订单号发号器未返回序号: tenant=" + tenantId + " channel=" + channel);
        }
        String day = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd", java.util.Locale.ROOT)
                .format(at.atZone(java.time.ZoneOffset.UTC).toLocalDate());
        return prefix(channel) + tenantId + "-" + day + "-" + String.format("%08d", allocated);
    }

    @Override
    public PublicId nextPublicId() {
        return PublicId.random();
    }

    private static String prefix(Channel channel) {
        return channel == Channel.SECONDHAND ? "SH-" : "ER-";
    }
}

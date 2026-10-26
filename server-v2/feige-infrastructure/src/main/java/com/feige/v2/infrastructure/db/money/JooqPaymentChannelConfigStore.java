package com.feige.v2.infrastructure.db.money;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.PaymentChannelConfigStore;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code payment_channel_config} 的 jOOQ 仓储：按渠道唯一行，保存走乐观版本
 * （首存 insert，之后 UPDATE ... WHERE version=?；并发保存只有一方生效，另一方 409）。
 */
public final class JooqPaymentChannelConfigStore implements PaymentChannelConfigStore {

    private static final Table<?> CONFIG = table(name("payment_channel_config"));
    private static final org.jooq.Field<String> CHANNEL =
            field(name("payment_channel_config", "channel"), String.class);
    private static final org.jooq.Field<Boolean> ENABLED =
            field(name("payment_channel_config", "enabled"), Boolean.class);
    private static final org.jooq.Field<byte[]> CIPHERTEXT =
            field(name("payment_channel_config", "bundle_ciphertext"), byte[].class);
    private static final org.jooq.Field<Long> VERSION =
            field(name("payment_channel_config", "version"), Long.class);
    private static final org.jooq.Field<String> UPDATED_BY =
            field(name("payment_channel_config", "updated_by"), String.class);
    private static final org.jooq.Field<LocalDateTime> UPDATED_AT =
            field(name("payment_channel_config", "updated_at"), LocalDateTime.class);
    private static final org.jooq.Field<LocalDateTime> CREATED_AT =
            field(name("payment_channel_config", "created_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqPaymentChannelConfigStore(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public ChannelConfigEntry save(ChannelConfigEntry entry, long expectedVersion) {
        Objects.requireNonNull(entry, "entry");
        LocalDateTime now = MoneyValues.utc(time.now());
        if (expectedVersion < 0) {
            dsl.insertInto(CONFIG)
                    .set(CHANNEL, entry.channel().name())
                    .set(ENABLED, entry.enabled())
                    .set(CIPHERTEXT, entry.bundleCiphertext())
                    .set(VERSION, 0L)
                    .set(UPDATED_BY, entry.updatedBy())
                    .set(CREATED_AT, now)
                    .set(UPDATED_AT, now)
                    .execute();
            return new ChannelConfigEntry(entry.channel(), entry.enabled(), entry.bundleCiphertext(),
                    0L, entry.updatedBy(), time.now());
        }
        int affected = dsl.update(CONFIG)
                .set(ENABLED, entry.enabled())
                .set(CIPHERTEXT, entry.bundleCiphertext())
                .set(VERSION, expectedVersion + 1)
                .set(UPDATED_BY, entry.updatedBy())
                .set(UPDATED_AT, now)
                .where(CHANNEL.eq(entry.channel().name())).and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                    "渠道 " + entry.channel() + " 的凭据已被他人更新（版本 " + expectedVersion
                            + " 不再是最新的），刷新状态后重试");
        }
        return new ChannelConfigEntry(entry.channel(), entry.enabled(), entry.bundleCiphertext(),
                expectedVersion + 1, entry.updatedBy(), time.now());
    }

    @Override
    public Optional<ChannelConfigEntry> findByChannel(PaymentChannel channel) {
        Objects.requireNonNull(channel, "channel");
        Record row = dsl.select(CHANNEL, ENABLED, CIPHERTEXT, VERSION, UPDATED_BY, UPDATED_AT)
                .from(CONFIG)
                .where(CHANNEL.eq(channel.name()))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new ChannelConfigEntry(
                PaymentChannel.valueOf(row.get(CHANNEL)),
                Boolean.TRUE.equals(row.get(ENABLED)),
                row.get(CIPHERTEXT),
                row.get(VERSION) == null ? 0L : row.get(VERSION),
                row.get(UPDATED_BY) == null ? "system" : row.get(UPDATED_BY),
                MoneyValues.instant(row.get(UPDATED_AT))));
    }
}

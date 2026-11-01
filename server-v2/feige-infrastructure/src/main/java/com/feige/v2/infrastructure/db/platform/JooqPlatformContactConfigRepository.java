package com.feige.v2.infrastructure.db.platform;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.PlatformContactConfigService;
import com.feige.v2.platform.operation.PlatformContactConfigStore;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code platform_contact_config}（V137，GLOBAL 单行）的 jOOQ 存储，与
 * {@code JooqNavConfigRepository} 同一口径：CAS 按 version 谓词，0 行区分
 * "首次保存"（expectedVersion=0 时建行）与"并发冲突"。
 *
 * <p>单行哨兵主键是 UNHEX('00000000000000000000000000000001')（15 个 0x00 +
 * 最低位 0x01），与迁移 V137 头注同值。媒体列只存 PublicId 字节（大端，见
 * {@link UuidBytes}），不存短时效签名 URL——签名由端上按需批量换取，配置表永不落过期地址。
 */
public final class JooqPlatformContactConfigRepository implements PlatformContactConfigStore {

    private static final Field<byte[]> ID = DSL.field(DSL.name("id"), byte[].class);
    private static final Field<byte[]> SERVICE_QR_MEDIA_ID =
            DSL.field(DSL.name("service_qr_media_id"), byte[].class);
    private static final Field<String> ANNOUNCEMENT = DSL.field(DSL.name("announcement"), String.class);
    private static final Field<Long> VERSION = DSL.field(DSL.name("version"), Long.class);
    private static final Field<byte[]> UPDATED_BY = DSL.field(DSL.name("updated_by"), byte[].class);
    private static final Field<LocalDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), LocalDateTime.class);

    /** 全局单行哨兵：15 个 0x00 + 最低位 0x01（与 V137 迁移头注一致）。 */
    private static final byte[] SENTINEL_ID = sentinelId();

    private final DSLContext dsl;

    public JooqPlatformContactConfigRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    private static byte[] sentinelId() {
        byte[] id = new byte[16];
        id[15] = 0x01;
        return id;
    }

    @Override
    public Optional<StoredConfig> load() {
        var row = dsl.select(SERVICE_QR_MEDIA_ID, ANNOUNCEMENT, VERSION, UPDATED_BY, UPDATED_AT)
                .from(DSL.table(DSL.name("platform_contact_config")))
                .where(ID.eq(SENTINEL_ID))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new StoredConfig(
                new PlatformContactConfigService.ContactConfig(
                        UuidBytes.toNullableString(row.get(SERVICE_QR_MEDIA_ID)),
                        row.get(ANNOUNCEMENT)),
                Objects.requireNonNull(row.get(VERSION), "version"),
                UuidBytes.toNullableString(row.get(UPDATED_BY)),
                toInstant(row.get(UPDATED_AT))));
    }

    @Override
    public long casUpdate(PlatformContactConfigService.ContactConfig config, long expectedVersion,
                          String updatedBy, Instant at) {
        LocalDateTime updatedAt = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        byte[] mediaId = UuidBytes.toNullableBytes(config.serviceQrMediaId());
        int updated = dsl.update(DSL.table(DSL.name("platform_contact_config")))
                .set(SERVICE_QR_MEDIA_ID, mediaId)
                .set(ANNOUNCEMENT, config.announcement())
                .set(VERSION, expectedVersion + 1)
                .set(UPDATED_BY, UuidBytes.toNullableBytes(updatedBy))
                .set(UPDATED_AT, updatedAt)
                .where(ID.eq(SENTINEL_ID))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (updated > 0) {
            return expectedVersion + 1;
        }
        // 0 行 = 行不存在（首次保存）或版本冲突：回查区分这两种，不把"没初始化"谎报成并发冲突。
        Integer current = dsl.select(VERSION).from(DSL.table(DSL.name("platform_contact_config")))
                .where(ID.eq(SENTINEL_ID)).limit(1).fetchOne(0, Integer.class);
        if (current == null) {
            if (expectedVersion != 0L) {
                throw ErrorCode.CONFLICT.of("客服联系方式尚未初始化，请以 expectedVersion=0 首次保存");
            }
            dsl.insertInto(DSL.table(DSL.name("platform_contact_config")))
                    .set(ID, SENTINEL_ID)
                    .set(SERVICE_QR_MEDIA_ID, mediaId)
                    .set(ANNOUNCEMENT, config.announcement())
                    .set(VERSION, 1L)
                    .set(UPDATED_BY, UuidBytes.toNullableBytes(updatedBy))
                    .set(UPDATED_AT, updatedAt)
                    .execute();
            return 1L;
        }
        throw ErrorCode.CONFLICT.of("客服联系方式并发保存冲突：期望 version=" + expectedVersion
                + "，实际 " + current);
    }

    private static Instant toInstant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}

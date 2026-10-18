package com.feige.v2.infrastructure.db.identity;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.feige.v2.identity.port.AdminIpWhitelistPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code admin_ip_whitelist}（V88）的 jOOQ 适配器：管理后台 IP 白名单的唯一读写方。
 *
 * <p>主键是 BINARY(16) UUIDv7（全库规约，无自增列）：新增由应用侧生成 id 与 created_at 后
 * 普通 INSERT 并就地组装返回值——MySQL 没有 INSERT..RETURNING，靠返回子句取回默认列本就
 * 不可行。撞 {@code uk_admin_ip_whitelist_cidr} 唯一键时由调用方转 409，不用 INSERT IGNORE
 * 把列宽溢出降级成 warning。
 */
public final class JooqAdminIpWhitelistRepository implements AdminIpWhitelistPort {

    private static final Table<?> IP_WHITELIST = table(name("admin_ip_whitelist"));

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> CIDR = field(name("cidr"), String.class);
    private static final Field<String> NOTE = field(name("note"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, CIDR, NOTE, CREATED_AT};

    private final DSLContext dsl;

    public JooqAdminIpWhitelistRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<Entry> list() {
        return dsl.select(COLUMNS).from(IP_WHITELIST)
                .orderBy(ID.asc())
                .fetch(JooqAdminIpWhitelistRepository::map);
    }

    @Override
    public Entry add(String cidr, String note) {
        String normalized = IdentityValues.requireWidth(cidr == null ? null : cidr.trim(), 64,
                "cidr", "IP 白名单");
        if (normalized == null || normalized.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("白名单条目不能为空");
        }
        String trimmedNote = note == null || note.isBlank() ? null
                : IdentityValues.requireWidth(note.trim(), 256, "note", "IP 白名单");
        PublicId id = PublicId.random();
        Instant createdAt = Instant.now();
        dsl.insertInto(IP_WHITELIST)
                .set(ID, UuidBytes.toBytes(id.uuid()))
                .set(CIDR, normalized)
                .set(NOTE, trimmedNote)
                .set(CREATED_AT, IdentityValues.utc(createdAt))
                .execute();
        return new Entry(id.value(), normalized, trimmedNote, createdAt);
    }

    @Override
    public boolean delete(String id) {
        if (id == null || !PublicId.isValid(id)) {
            return false;
        }
        int affected = dsl.deleteFrom(IP_WHITELIST)
                .where(ID.eq(UuidBytes.toBytes(id)))
                .execute();
        return affected > 0;
    }

    private static Entry map(Record row) {
        byte[] id = IdentityValues.requireColumn(row.get(ID), "id", "IP 白名单", null);
        String cidr = IdentityValues.requireColumn(row.get(CIDR), "cidr", "IP 白名单", null);
        LocalDateTime createdAt = IdentityValues.requireColumn(row.get(CREATED_AT), "created_at",
                "IP 白名单", null);
        return new Entry(PublicId.of(UuidBytes.fromBytes(id)).value(), cidr, row.get(NOTE),
                IdentityValues.instant(createdAt));
    }
}

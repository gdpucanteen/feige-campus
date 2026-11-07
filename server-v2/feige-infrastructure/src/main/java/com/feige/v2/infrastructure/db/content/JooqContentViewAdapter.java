package com.feige.v2.infrastructure.db.content;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

import com.feige.v2.content.port.ContentViewPort;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@code content_view_user}（V147，2026-11-06）的 jOOQ 适配器：UV/新用户维度的唯一事实。
 *
 * <p>写入是 INSERT IGNORE 语义（撞主键 = 已看过，返回 false）；读取是 PK 前缀点查。
 * 当日窗口用 UTC（与库内所有 DATETIME(6) 一致），起课前先对齐 {@code CommerceValues.utc} 的
 * 微秒截断口径。
 */
public final class JooqContentViewAdapter implements ContentViewPort {

    private static final Field<byte[]> CONTENT_ID =
            field(name("content_view_user", "content_id"), byte[].class);
    private static final Field<Long> TENANT_ID =
            field(name("content_view_user", "tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID =
            field(name("content_view_user", "account_id"), byte[].class);
    private static final Field<LocalDateTime> FIRST_VIEW_AT =
            field(name("content_view_user", "first_view_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqContentViewAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean record(long tenantId, PublicId contentId, PublicId accountId, Instant now) {
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(accountId, "accountId");
        try {
            dsl.insertInto(DSL.table(name("content_view_user")))
                    .set(CONTENT_ID, UuidBytes.toBytes(contentId.uuid()))
                    .set(TENANT_ID, tenantId)
                    .set(ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid()))
                    .set(FIRST_VIEW_AT, utc(now))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (DuplicateKeys.isDuplicateKey(ex)) {
                return false;
            }
            throw ex;
        }
    }

    @Override
    public long countViewers(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        Long total = dsl.selectCount()
                .from(DSL.table(name("content_view_user")))
                .where(field(name("content_id")).eq(UuidBytes.toBytes(contentId.uuid())))
                .fetchOne(r -> r.get(0, Long.class));
        return total == null ? 0L : total;
    }

    @Override
    public long countNewViewersSince(PublicId contentId, Instant since) {
        Objects.requireNonNull(contentId, "contentId");
        Long total = dsl.selectCount()
                .from(DSL.table(name("content_view_user")))
                .where(field(name("content_id")).eq(UuidBytes.toBytes(contentId.uuid())))
                .and(field(name("first_view_at")).ge(utc(since)))
                .fetchOne(r -> r.get(0, Long.class));
        return total == null ? 0L : total;
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null
                : LocalDateTime.ofInstant(instant.truncatedTo(java.time.temporal.ChronoUnit.MICROS), ZoneOffset.UTC);
    }
}

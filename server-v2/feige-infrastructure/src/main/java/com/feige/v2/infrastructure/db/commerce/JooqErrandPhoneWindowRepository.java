package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.truncate;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandPhoneWindowRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_phone_window} 的 jOOQ 仓储：完成事务内 upsert（一个订单一行，PK order_id）。
 *
 * <p>先查后写而不是 INSERT ... ON DUPLICATE KEY：窗口事实由完成用例在同一事务里写，
 * 重放时"读到既有行 → 原样保留（首窗不因重放被推后）"的幂等语义在应用层一句话说清；
 * 数据库方言的 upsert 会把 visible_from 一起覆盖，让重放悄悄延长展示窗口。
 */
public final class JooqErrandPhoneWindowRepository implements ErrandPhoneWindowRepository {

    private static final Table<?> WINDOW = table(name("errand_phone_window"));

    private static final Field<byte[]> ORDER_ID = field(name("errand_phone_window", "order_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_phone_window", "tenant_id"), Long.class);
    private static final Field<String> AUDIENCE = field(name("errand_phone_window", "audience"), String.class);
    private static final Field<LocalDateTime> VISIBLE_FROM =
            field(name("errand_phone_window", "visible_from"), LocalDateTime.class);
    private static final Field<LocalDateTime> VISIBLE_UNTIL =
            field(name("errand_phone_window", "visible_until"), LocalDateTime.class);
    private static final Field<String> HIDDEN_REASON =
            field(name("errand_phone_window", "hidden_reason"), String.class);
    private static final Field<Long> VERSION = field(name("errand_phone_window", "version"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_phone_window", "updated_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ORDER_ID, TENANT_ID, AUDIENCE, VISIBLE_FROM, VISIBLE_UNTIL,
            HIDDEN_REASON, VERSION, UPDATED_AT};

    private final DSLContext dsl;

    public JooqErrandPhoneWindowRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    /** 已有行原样保留（重放幂等：首次窗口不被推后），无行则落首窗。 */
    @Override
    public boolean upsert(Window window) {
        Objects.requireNonNull(window, "window");
        if (find(window.tenantId(), window.orderId()).isPresent()) {
            return false;
        }
        dsl.insertInto(WINDOW)
                .set(ORDER_ID, UuidBytes.toBytes(window.orderId().uuid()))
                .set(TENANT_ID, window.tenantId())
                .set(AUDIENCE, window.audience())
                .set(VISIBLE_FROM, utc(window.visibleFrom()))
                .set(VISIBLE_UNTIL, utc(window.visibleUntil()))
                .set(HIDDEN_REASON, truncate(window.hiddenReason(), 64))
                .set(VERSION, window.version())
                .set(UPDATED_AT, utc(window.visibleFrom()))
                .execute();
        return true;
    }

    @Override
    public Optional<Window> find(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(COLUMNS)
                .from(WINDOW)
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private Window map(Record row) {
        PublicId windowOrderId = requireColumn(id(row.get(ORDER_ID)), "order_id", "手机号窗口", null);
        return new Window(
                windowOrderId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "手机号窗口", windowOrderId),
                requireColumn(row.get(AUDIENCE), "audience", "手机号窗口", windowOrderId),
                requireInstant(row.get(VISIBLE_FROM), "visible_from", "手机号窗口", windowOrderId),
                requireInstant(row.get(VISIBLE_UNTIL), "visible_until", "手机号窗口", windowOrderId),
                row.get(HIDDEN_REASON),
                requireColumn(row.get(VERSION), "version", "手机号窗口", windowOrderId));
    }
}

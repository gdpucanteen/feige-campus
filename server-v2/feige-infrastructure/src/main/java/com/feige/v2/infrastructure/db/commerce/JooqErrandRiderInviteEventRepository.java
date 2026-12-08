package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.errand.ErrandRiderInviteEvent;
import com.feige.v2.commerce.port.ErrandRiderInviteEventRepository;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/** {@code errand_rider_invite_event} 的只追加仓储；租户范围由每次读取的可信 tenantId 提供。 */
public final class JooqErrandRiderInviteEventRepository implements ErrandRiderInviteEventRepository {

    private static final Table<?> TABLE = table(name("errand_rider_invite_event"));
    private static final Field<byte[]> EVENT_ID = field(name("errand_rider_invite_event", "event_id"), byte[].class);
    private static final Field<byte[]> ATTEMPT_ID = field(name("errand_rider_invite_event", "attempt_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_rider_invite_event", "tenant_id"), Long.class);
    private static final Field<byte[]> INVITE_ID = field(name("errand_rider_invite_event", "invite_id"), byte[].class);
    private static final Field<byte[]> ORDER_ID = field(name("errand_rider_invite_event", "order_id"), byte[].class);
    private static final Field<byte[]> RIDER_ID = field(name("errand_rider_invite_event", "rider_id"), byte[].class);
    private static final Field<byte[]> ACTOR_ID = field(name("errand_rider_invite_event", "actor_id"), byte[].class);
    private static final Field<String> EVENT_TYPE = field(name("errand_rider_invite_event", "event_type"),
            String.class);
    private static final Field<LocalDateTime> OCCURRED_AT = field(name("errand_rider_invite_event", "occurred_at"),
            LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("errand_rider_invite_event", "expires_at"),
            LocalDateTime.class);

    private final DSLContext dsl;

    public JooqErrandRiderInviteEventRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void append(ErrandRiderInviteEvent event) {
        Objects.requireNonNull(event, "event");
        try {
            dsl.insertInto(TABLE)
                    .set(EVENT_ID, bytes(event.eventId()))
                    .set(ATTEMPT_ID, bytes(event.attemptId()))
                    .set(TENANT_ID, event.tenantId())
                    .set(INVITE_ID, bytes(event.inviteId()))
                    .set(ORDER_ID, bytes(event.orderId()))
                    .set(RIDER_ID, bytes(event.riderId()))
                    .set(ACTOR_ID, bytes(event.actorId()))
                    .set(EVENT_TYPE, event.type().name())
                    .set(OCCURRED_AT, utc(event.occurredAt()))
                    .set(EXPIRES_AT, utc(event.expiresAt()))
                    .execute();
        } catch (RuntimeException failure) {
            // 只有逻辑幂等键 (tenant, attempt, type) 已存在时才折叠重放。
            // 事件 ID 主键或其他唯一键冲突不得被误报为成功，否则会静默丢失一条历史事实。
            if (DuplicateKeys.conflictsOn(failure, "uk_errand_invite_event_attempt_type")) {
                return;
            }
            throw failure;
        }
    }

    @Override
    public List<ErrandRiderInviteEvent> listByInvite(long tenantId, PublicId inviteId) {
        Objects.requireNonNull(inviteId, "inviteId");
        return dsl.select(EVENT_ID, ATTEMPT_ID, TENANT_ID, INVITE_ID, ORDER_ID, RIDER_ID, ACTOR_ID,
                        EVENT_TYPE, OCCURRED_AT, EXPIRES_AT)
                .from(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(INVITE_ID.eq(bytes(inviteId)))
                .orderBy(OCCURRED_AT.asc(), EVENT_ID.asc())
                .fetch(JooqErrandRiderInviteEventRepository::map);
    }

    private static ErrandRiderInviteEvent map(Record row) {
        return new ErrandRiderInviteEvent(
                id(row.get(EVENT_ID)),
                id(row.get(ATTEMPT_ID)),
                row.get(TENANT_ID),
                id(row.get(INVITE_ID)),
                id(row.get(ORDER_ID)),
                id(row.get(RIDER_ID)),
                id(row.get(ACTOR_ID)),
                ErrandRiderInviteEvent.Type.valueOf(row.get(EVENT_TYPE)),
                instant(row.get(OCCURRED_AT)),
                instant(row.get(EXPIRES_AT)));
    }
}

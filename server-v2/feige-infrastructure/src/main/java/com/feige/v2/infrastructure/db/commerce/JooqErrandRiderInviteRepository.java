package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.commerce.port.ErrandRiderInviteRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_rider_invite}（V175）的 jOOQ 仓储。
 *
 * <p>写只有 upsert 一种语义：(tenant_id, order_id, rider_id) 唯一，重复邀约刷新有效期并把
 * DECLINED 改回 PENDING。骑手待办列表 join {@code errand_order}，按"订单还没有骑手"过滤——
 * 接单事实只在订单上，本表不记录"他接了"，因此不会出现两处状态不一致。
 */
public final class JooqErrandRiderInviteRepository implements ErrandRiderInviteRepository {

    private static final Table<?> TABLE = table(name("errand_rider_invite"));
    private static final Field<Long> TENANT_ID = field(name("errand_rider_invite", "tenant_id"), Long.class);
    private static final Field<byte[]> INVITE_ID = field(name("errand_rider_invite", "invite_id"), byte[].class);
    private static final Field<byte[]> ORDER_ID = field(name("errand_rider_invite", "order_id"), byte[].class);
    private static final Field<byte[]> RIDER_ID = field(name("errand_rider_invite", "rider_id"), byte[].class);
    private static final Field<String> STATUS = field(name("errand_rider_invite", "status"), String.class);
    private static final Field<LocalDateTime> EXPIRES_AT =
            field(name("errand_rider_invite", "expires_at"), LocalDateTime.class);
    private static final Field<byte[]> INVITED_BY = field(name("errand_rider_invite", "invited_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("errand_rider_invite", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_rider_invite", "updated_at"), LocalDateTime.class);

    private static final Table<?> ORDER_TABLE = table(name("errand_order"));
    private static final Field<byte[]> ORDER_PK = field(name("errand_order", "id"), byte[].class);
    private static final Field<Long> ORDER_TENANT = field(name("errand_order", "tenant_id"), Long.class);
    private static final Field<String> ORDER_NO = field(name("errand_order", "order_no"), String.class);
    private static final Field<byte[]> ORDER_RIDER = field(name("errand_order", "rider_id"), byte[].class);
    private static final Field<Long> ORDER_FEE_MINOR = field(name("errand_order", "fee_minor"), Long.class);
    private static final Field<String> ORDER_CURRENCY = field(name("errand_order", "currency"), String.class);
    private static final Field<LocalDateTime> ORDER_WINDOW_START =
            field(name("errand_order", "service_window_start"), LocalDateTime.class);
    private static final Field<LocalDateTime> ORDER_WINDOW_END =
            field(name("errand_order", "service_window_end"), LocalDateTime.class);
    private static final Field<String> ORDER_PICKUP = field(name("errand_order", "pickup_point"), String.class);
    private static final Field<Integer> ORDER_DISTANCE =
            field(name("errand_order", "distance_meters"), Integer.class);

    private final DSLContext dsl;

    public JooqErrandRiderInviteRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<ErrandRiderInvite> find(long tenantId, PublicId inviteId) {
        return dsl.select(INVITE_ID, TENANT_ID, ORDER_ID, RIDER_ID, STATUS, EXPIRES_AT, INVITED_BY, CREATED_AT,
                        UPDATED_AT)
                .from(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(INVITE_ID.eq(bytes(inviteId)))
                .fetchOptional()
                .map(JooqErrandRiderInviteRepository::mapInvite);
    }

    @Override
    public List<ErrandRiderInvite> listByOrder(long tenantId, PublicId orderId) {
        return dsl.select(INVITE_ID, TENANT_ID, ORDER_ID, RIDER_ID, STATUS, EXPIRES_AT, INVITED_BY, CREATED_AT,
                        UPDATED_AT)
                .from(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(ORDER_ID.eq(bytes(orderId)))
                .orderBy(CREATED_AT.asc(), INVITE_ID.asc())
                .fetch(JooqErrandRiderInviteRepository::mapInvite);
    }

    @Override
    public List<InboxRow> listPendingForRider(long tenantId, PublicId riderId, Instant now, int limit) {
        LocalDateTime nowUtc = utc(now);
        return dsl.select(INVITE_ID, TENANT_ID, ORDER_ID, RIDER_ID, STATUS, EXPIRES_AT, INVITED_BY, CREATED_AT,
                        UPDATED_AT, ORDER_NO, ORDER_FEE_MINOR, ORDER_CURRENCY, ORDER_WINDOW_START, ORDER_WINDOW_END,
                        ORDER_PICKUP, ORDER_DISTANCE)
                .from(TABLE)
                .join(ORDER_TABLE).on(ORDER_PK.eq(ORDER_ID).and(ORDER_TENANT.eq(TENANT_ID)))
                .where(TENANT_ID.eq(tenantId))
                .and(RIDER_ID.eq(bytes(riderId)))
                .and(STATUS.eq(ErrandRiderInvite.State.PENDING.name()))
                .and(EXPIRES_AT.gt(nowUtc))
                // 订单一旦有骑手，邀约收件箱不再对任何人"待处理"（含被他自己接走的那张）
                .and(ORDER_RIDER.isNull())
                .orderBy(EXPIRES_AT.asc(), CREATED_AT.asc())
                .limit(Math.max(1, limit))
                .fetch((Record row) -> new InboxRow(
                        mapInvite(row),
                        row.get(ORDER_NO),
                        Money.ofMinor(row.get(ORDER_FEE_MINOR), row.get(ORDER_CURRENCY)),
                        instant(row.get(ORDER_WINDOW_START)),
                        instant(row.get(ORDER_WINDOW_END)),
                        row.get(ORDER_PICKUP),
                        row.get(ORDER_DISTANCE) == null ? 0 : row.get(ORDER_DISTANCE)));
    }

    @Override
    public boolean hasActiveInvite(long tenantId, PublicId orderId, PublicId riderId, Instant now) {
        return dsl.fetchExists(selectOne().from(TABLE)
                .join(ORDER_TABLE).on(ORDER_PK.eq(ORDER_ID).and(ORDER_TENANT.eq(TENANT_ID)))
                .where(TENANT_ID.eq(tenantId))
                .and(ORDER_ID.eq(bytes(orderId)))
                .and(RIDER_ID.eq(bytes(riderId)))
                .and(STATUS.eq(ErrandRiderInvite.State.PENDING.name()))
                .and(EXPIRES_AT.gt(utc(now)))
                .and(ORDER_RIDER.isNull()));
    }

    @Override
    public void upsert(ErrandRiderInvite invite) {
        LocalDateTime nowUtc = utc(invite.updatedAt());
        dsl.insertInto(TABLE)
                .set(INVITE_ID, bytes(invite.inviteId()))
                .set(TENANT_ID, invite.tenantId())
                .set(ORDER_ID, bytes(invite.orderId()))
                .set(RIDER_ID, bytes(invite.riderId()))
                .set(STATUS, invite.state().name())
                .set(EXPIRES_AT, utc(invite.expiresAt()))
                .set(INVITED_BY, bytes(invite.invitedBy()))
                .set(CREATED_AT, utc(invite.createdAt()))
                .set(UPDATED_AT, nowUtc)
                .onDuplicateKeyUpdate()
                // 只更新"可变事实"：谁发起的、首次创建时间保持原值（重复邀约是同一行的延续）
                .set(STATUS, invite.state().name())
                .set(EXPIRES_AT, utc(invite.expiresAt()))
                .set(INVITED_BY, bytes(invite.invitedBy()))
                .set(UPDATED_AT, nowUtc)
                .execute();
    }

    private static ErrandRiderInvite mapInvite(Record row) {
        return new ErrandRiderInvite(
                id(row.get(INVITE_ID)),
                row.get(TENANT_ID),
                id(row.get(ORDER_ID)),
                id(row.get(RIDER_ID)),
                ErrandRiderInvite.State.valueOf(row.get(STATUS)),
                instant(row.get(EXPIRES_AT)),
                id(row.get(INVITED_BY)),
                instant(row.get(CREATED_AT)),
                instant(row.get(UPDATED_AT)));
    }
}

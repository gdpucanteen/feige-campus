package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import com.feige.v2.commerce.domain.errand.ErrandRiderInviteEvent;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JooqErrandRiderInviteEventRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");
    private static final Field<byte[]> EVENT_ID = DSL.field(DSL.name("event_id"), byte[].class);
    private static final Field<byte[]> ATTEMPT_ID = DSL.field(DSL.name("attempt_id"), byte[].class);
    private static final Field<Long> TENANT_ID = DSL.field(DSL.name("tenant_id"), Long.class);
    private static final Field<byte[]> INVITE_ID = DSL.field(DSL.name("invite_id"), byte[].class);
    private static final Field<byte[]> ORDER_ID = DSL.field(DSL.name("order_id"), byte[].class);
    private static final Field<byte[]> RIDER_ID = DSL.field(DSL.name("rider_id"), byte[].class);
    private static final Field<byte[]> ACTOR_ID = DSL.field(DSL.name("actor_id"), byte[].class);
    private static final Field<String> EVENT_TYPE = DSL.field(DSL.name("event_type"), String.class);
    private static final Field<LocalDateTime> OCCURRED_AT = DSL.field(DSL.name("occurred_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = DSL.field(DSL.name("expires_at"), LocalDateTime.class);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqErrandRiderInviteEventRepository repository =
            new JooqErrandRiderInviteEventRepository(db.dsl());

    @Test
    @DisplayName("邀约事件只追加、租户与轮次幂等键进入唯一插入，不生成更新语句")
    void appendWritesImmutableTenantScopedEvent() {
        ErrandRiderInviteEvent event = event(ErrandRiderInviteEvent.Type.REINVITED);

        repository.append(event);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `errand_rider_invite_event`")
                .contains("`event_id`").contains("`attempt_id`").contains("`tenant_id`")
                .doesNotContain("update", "delete");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(event.eventId().uuid()),
                UuidBytes.toBytes(event.attemptId().uuid()), event.tenantId(),
                UuidBytes.toBytes(event.inviteId().uuid()), UuidBytes.toBytes(event.orderId().uuid()),
                UuidBytes.toBytes(event.riderId().uuid()), UuidBytes.toBytes(event.actorId().uuid()),
                event.type().name(), LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));

        db.enqueueDuplicateKey("uk_errand_invite_event_attempt_type");
        repository.append(event);
        assertThat(db.executed()).hasSize(2);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).startsWith("insert into `errand_rider_invite_event`");

        db.enqueueFailure(new org.jooq.exception.DataAccessException("connection dead"));
        assertThatExceptionOfType(org.jooq.exception.DataAccessException.class)
                .isThrownBy(() -> repository.append(event));
    }

    @Test
    @DisplayName("只折叠邀约轮次与事件类型的幂等冲突，事件 ID 主键冲突必须上抛")
    void appendFoldsOnlyTheAttemptAndTypeIdempotencyConflict() {
        ErrandRiderInviteEvent first = event(ErrandRiderInviteEvent.Type.INVITED);
        db.enqueueDuplicateKey("uk_errand_invite_event_attempt_type");

        repository.append(first);

        assertThat(db.executed()).hasSize(1);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).startsWith("insert into `errand_rider_invite_event`");

        ErrandRiderInviteEvent conflictingEventId = new ErrandRiderInviteEvent(first.eventId(), PublicId.random(),
                first.tenantId(), first.inviteId(), first.orderId(), first.riderId(), first.actorId(),
                ErrandRiderInviteEvent.Type.REINVITED, NOW.plusSeconds(1), NOW.plusSeconds(120));
        db.enqueueDuplicateKey("PRIMARY");

        assertThatExceptionOfType(org.jooq.exception.DataAccessException.class)
                .isThrownBy(() -> repository.append(conflictingEventId));
    }

    @Test
    @DisplayName("邀约历史读按可信租户和邀约 ID 收窄，并按数据库追加序号稳定排序")
    void listIsTenantAndInviteScopedInAppendOrder() {
        ErrandRiderInviteEvent event = event(ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED);
        db.enqueueRows(new Field<?>[] {EVENT_ID, ATTEMPT_ID, TENANT_ID, INVITE_ID, ORDER_ID, RIDER_ID,
                        ACTOR_ID, EVENT_TYPE, OCCURRED_AT, EXPIRES_AT},
                new Object[] {UuidBytes.toBytes(event.eventId().uuid()), UuidBytes.toBytes(event.attemptId().uuid()),
                        event.tenantId(), UuidBytes.toBytes(event.inviteId().uuid()),
                        UuidBytes.toBytes(event.orderId().uuid()), UuidBytes.toBytes(event.riderId().uuid()),
                        UuidBytes.toBytes(event.actorId().uuid()), event.type().name(),
                        LocalDateTime.ofInstant(NOW, ZoneOffset.UTC), LocalDateTime.ofInstant(NOW.plusSeconds(60),
                                ZoneOffset.UTC)});

        var rows = repository.listByInvite(event.tenantId(), event.inviteId());

        assertThat(rows).containsExactly(event);
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `errand_rider_invite_event`")
                .contains("`tenant_id` = ?").contains("`invite_id` = ?")
                .contains("order by `errand_rider_invite_event`.`occurred_at` asc, `errand_rider_invite_event`.`event_id` asc");
        assertThat(db.lastBindings()).containsExactly(event.tenantId(), UuidBytes.toBytes(event.inviteId().uuid()));
    }

    private static ErrandRiderInviteEvent event(ErrandRiderInviteEvent.Type type) {
        return new ErrandRiderInviteEvent(PublicId.random(), PublicId.random(), 101L, PublicId.random(),
                PublicId.random(), PublicId.random(), PublicId.random(), type, NOW, NOW.plusSeconds(60));
    }
}

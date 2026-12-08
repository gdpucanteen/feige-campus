package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Notification;

/**
 * {@link JooqNotificationRepository}（端口 {@code IdempotentNotificationRepository}）：
 * 业务级/事件级双唯一键、未读位点的单条 UPDATE。
 */
class JooqNotificationRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> RECIPIENT_ID = field(name("recipient_id"), byte[].class);
    private static final Field<String> DEDUPE_KEY = field(name("dedupe_key"), String.class);
    private static final Field<String> EVENT_ID = field(name("event_id"), String.class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<byte[]> ACTOR_ID = field(name("actor_id"), byte[].class);
    private static final Field<byte[]> CONTENT_ID = field(name("content_id"), byte[].class);
    private static final Field<byte[]> EXPOSED_ACTOR_ID = field(name("exposed_actor_id"), byte[].class);
    private static final Field<String> ACTOR_ALIAS = field(name("actor_alias"), String.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<String> ROUTE = field(name("route"), String.class);
    private static final Field<LocalDateTime> READ_AT = field(name("read_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private static final Field<?>[] ROW = {ID, TENANT_ID, RECIPIENT_ID, DEDUPE_KEY, EVENT_ID, KIND, ACTOR_ID,
            CONTENT_ID, EXPOSED_ACTOR_ID, ACTOR_ALIAS, TARGET_TYPE, TARGET_ID, READ_AT, CREATED_AT, ROUTE};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long TENANT = 7301L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqNotificationRepository repository = new JooqNotificationRepository(db.dsl());

    private Notification notification() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        return Notification.of(PublicId.random(), "evt-0001", recipient, actor,
                Notification.NotificationAction.LIKE, Notification.NotificationTargetType.CONTENT, target,
                null, TENANT, actor, T0);
    }

    @Test
    @DisplayName("insertIfNew：全列绑定，dedupe_key 存聚合作用域键，正文列恒 NULL")
    void insertBindsScopeKeyAndNoBody() {
        Notification notification = notification();
        assertThat(repository.insertIfNew(notification)).contains(notification);
        Object[] bindings = db.lastBindings();
        assertThat(bindings[3]).isEqualTo(notification.scopedIdempotencyKey());
        assertThat(bindings[4]).isEqualTo("evt-0001");
        assertThat(bindings[5]).isEqualTo("LIKE");
        assertThat(bindings[7]).as("非评论类通知无 contentId").isNull();
        assertThat(bindings[8]).isEqualTo(UuidBytes.toBytes(notification.exposedActorId().uuid()));
    }

    @Test
    @DisplayName("撞 uk_notification_dedupe：1062 确认后返回 empty（同一事件重放只落一条）")
    void duplicateScopeMeansReplay() {
        Notification notification = notification();
        db.enqueueDuplicateKey("uk_notification_dedupe");
        db.enqueueExists(true);
        assertThat(repository.insertIfNew(notification)).isEmpty();
    }

    @Test
    @DisplayName("findByScope 按 dedupe_key 等值查找并还原聚合（含 eventId/actor/contentId/route）")
    void findByScopeRebuildsAggregate() {
        Notification notification = notification();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(notification.notificationId().uuid()), TENANT,
                UuidBytes.toBytes(notification.recipientId().uuid()), notification.scopedIdempotencyKey(),
                "evt-0001", "LIKE", UuidBytes.toBytes(notification.actorId().uuid()), null,
                UuidBytes.toBytes(notification.exposedActorId().uuid()), "秋天的木", "CONTENT",
                UuidBytes.toBytes(notification.targetId().uuid()), null, UTC_T0, "/v2/pages/reports/index"});

        Notification restored = repository.findByScope(notification.scopedIdempotencyKey()).orElseThrow();
        assertThat(restored.eventId()).isEqualTo("evt-0001");
        assertThat(restored.read()).isFalse();
        assertThat(restored.bodyBearing()).isFalse();
        assertThat(restored.notificationId()).isEqualTo(notification.notificationId());
        assertThat(restored.route()).as("V111 route 列随聚合回读（PMX-P1-12）")
                .isEqualTo("/v2/pages/reports/index");
    }

    @Test
    @DisplayName("insertIfNew 落 route 列（V111）：举报结果通知的落地页随事实一起写，不靠前端猜")
    void insertBindsRouteColumn() {
        PublicId recipient = PublicId.random();
        PublicId target = PublicId.random();
        Notification decided = Notification.of(PublicId.random(), "report:outcome:0198ab12", recipient, null,
                Notification.NotificationAction.SYSTEM, Notification.NotificationTargetType.CONTENT, target,
                null, TENANT, null, T0, null, null, "/v2/pages/reports/index");

        assertThat(repository.insertIfNew(decided)).contains(decided);
        // 绑定顺序 = .set() 链顺序：… TARGET_ID(11) → ROUTE(12) → READ_AT(13) → CREATED_AT(14)
        assertThat(db.lastBindings()[12]).isEqualTo("/v2/pages/reports/index");
        assertThat(db.last().normalised()).contains("`route`");
    }

    @Test
    @DisplayName("route 超列宽（V111 VARCHAR(255)）按截断写而不是把整条通知写挂")
    void overlongRouteIsTruncated() {
        PublicId recipient = PublicId.random();
        PublicId target = PublicId.random();
        Notification longRoute = Notification.of(PublicId.random(), "report:outcome:0198ab13", recipient, null,
                Notification.NotificationAction.SYSTEM, Notification.NotificationTargetType.CONTENT, target,
                null, TENANT, null, T0, null, null, "/v2/" + "x".repeat(300));

        repository.insertIfNew(longRoute);
        assertThat((String) db.lastBindings()[12]).hasSize(JooqNotificationRepository.ROUTE_WIDTH);
    }

    @Test
    @DisplayName("历史行 route 为 NULL：还原出的聚合没有路由，前端按类目派生（不是报错）")
    void absentRouteRestoresAsNull() {
        Notification notification = notification();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(notification.notificationId().uuid()), TENANT,
                UuidBytes.toBytes(notification.recipientId().uuid()), notification.scopedIdempotencyKey(),
                "evt-0009", "LIKE", UuidBytes.toBytes(notification.actorId().uuid()), null,
                UuidBytes.toBytes(notification.exposedActorId().uuid()), null, "CONTENT",
                UuidBytes.toBytes(notification.targetId().uuid()), null, UTC_T0, null});

        assertThat(repository.findByScope(notification.scopedIdempotencyKey()).orElseThrow().route()).isNull();
    }

    @Test
    @DisplayName("findByEventId：扇出多行取最早一行（ORDER BY created_at, id LIMIT 1）")
    void findByEventIdPicksEarliest() {
        db.enqueueEmptySelect();
        assertThat(repository.findByEventId("evt-0002")).isEmpty();
        assertThat(db.last().normalised()).contains("order by").contains("limit ?");
    }

    @Test
    @DisplayName("pageOf：未读过滤 + keyset 游标 + limit+1")
    void pageAppliesUnreadOnlyAndKeyset() {
        db.enqueueEmptySelect();
        String cursor = PublicId.random().value();
        assertThat(repository.pageOf(PublicId.random(), TENANT, true, cursor, 10).items()).isEmpty();
        String sql = db.last().normalised();
        assertThat(sql).contains("`read_at` is null").contains("`notification`.`id` < ?");
        assertThat(db.lastBindings()[db.lastBindings().length - 1]).isEqualTo(11L);
    }

    @Test
    @DisplayName("unreadDirectMessageTargets：只聚合本校收件人的未读会话通知并联查参与者范围")
    void unreadDirectMessageTargetsAreGroupedByConversationAndPeer() {
        db.enqueueEmptySelect();
        assertThat(repository.unreadDirectMessageTargets(PublicId.random(), TENANT)).isEmpty();
        String sql = db.last().normalised();
        assertThat(sql).contains("left outer join `conversation`").contains("`conversation`.`participant_a`")
                .contains("`conversation`.`participant_b`").contains("`conversation`.`listing_id`")
                .contains("group by").contains("`target_type` = ?").contains("`read_at` is null");
    }

    @Test
    @DisplayName("markRead：CAS（read_at IS NULL），已读重复标记是幂等空操作，行不存在才报错")
    void markReadIsIdempotentCas() {
        Notification notification = notification();
        db.enqueueUpdateCount(1);
        repository.markRead(notification.notificationId(), notification.markRead(T0));
        assertThat(db.wherePart()).contains("`read_at` is null");
        assertThat(db.lastBindings()[0]).isEqualTo(UTC_T0);

        db.enqueueUpdateCount(0);
        db.enqueueExists(true);
        repository.markRead(notification.notificationId(), notification.markRead(T0));
        assertThat(db.statementCount()).as("已读：确认存在后静默返回").isEqualTo(3);

        db.enqueueUpdateCount(0);
        db.enqueueExists(false);
        org.assertj.core.api.Assertions.assertThatExceptionOfType(
                        com.feige.v2.kernel.error.V2Exception.class)
                .isThrownBy(() -> repository.markRead(notification.notificationId(), notification.markRead(T0)))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("markAllRead：单条 UPDATE 完成筛选与置读，返回生效行数")
    void markAllReadIsSingleUpdate() {
        db.enqueueUpdateCount(7);
        assertThat(repository.markAllRead(PublicId.random(), TENANT, T0)).isEqualTo(7);
        assertThat(db.setPart()).contains("`read_at` = ?");
        assertThat(db.wherePart()).contains("`read_at` is null");
    }
}

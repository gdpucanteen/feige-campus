package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.truncate;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.port.IdempotentNotificationRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code notification}（V1 + V13）的 jOOQ 仓储（端口 {@link IdempotentNotificationRepository}）。
 *
 * <p>双唯一键语义（端口契约）：
 * <ul>
 *   <li>业务级 {@code uk_notification_dedupe (recipient_id, dedupe_key)}：
 *       dedupe_key 存聚合的 scopedIdempotencyKey（收件人+操作者+动作+目标），
 *       "两个人点同一条内容"不会被合并；insertIfNew 撞键显式按 1062 分类返回 empty。</li>
 *   <li>事件级 {@code event_id}（V13）：同一事件的扇出是多行，所以是普通索引而非唯一键；
 *       {@link #findByEventId} 取最早一行用于重放判定。</li>
 * </ul>
 *
 * <p>正文不存（聚合不变量）：title_ciphertext/body_ciphertext 恒 NULL，masked 恒 0；
 * 渲染由应用层按收件人权限现算。V13 补的 actor_id/content_id/exposed_actor_id 用于聚合重建
 * （dedupe_key 里的文本不是可反解的真源）。V111 补的 route 列自 PMX-P1-12 起社交侧也写
 * （举报结果通知带"去看结论"的落地页）；它只是导航路径，不是正文，所以不违背上面那条不变量。
 */
public final class JooqNotificationRepository implements IdempotentNotificationRepository {

    private static final Table<?> NOTIFICATION = table(name("notification"));

    private static final Field<byte[]> ID = field(name("notification", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("notification", "tenant_id"), Long.class);
    private static final Field<byte[]> RECIPIENT_ID = field(name("notification", "recipient_id"), byte[].class);
    private static final Field<String> DEDUPE_KEY = field(name("notification", "dedupe_key"), String.class);
    private static final Field<String> EVENT_ID = field(name("notification", "event_id"), String.class);
    private static final Field<String> KIND = field(name("notification", "kind"), String.class);
    private static final Field<byte[]> ACTOR_ID = field(name("notification", "actor_id"), byte[].class);
    private static final Field<byte[]> CONTENT_ID = field(name("notification", "content_id"), byte[].class);
    private static final Field<byte[]> EXPOSED_ACTOR_ID =
            field(name("notification", "exposed_actor_id"), byte[].class);
    /** 匿名操作者展示昵称（D9，V139）：仅评论匿名链落值，渲染时替代「同学 xxxxxxxx」。 */
    private static final Field<String> ACTOR_ALIAS = field(name("notification", "actor_alias"), String.class);
    private static final Field<String> TARGET_TYPE = field(name("notification", "target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("notification", "target_id"), byte[].class);
    /** V111 列 {@code notification.route}（VARCHAR(255)）：站内信与微信渠道共用的落地页路径（PMX-P1-12 开始写）。 */
    private static final Field<String> ROUTE = field(name("notification", "route"), String.class);
    private static final Field<LocalDateTime> READ_AT = field(name("notification", "read_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("notification", "created_at"), LocalDateTime.class);

    /** dedupe_key 列宽随 V46 放宽到 191（DM 逐消息键 ~163 字符），读写同宽防不对称截断（论坛 P3-6 同源教训）。 */
    static final int KEY_WIDTH = 191;
    static final int EVENT_WIDTH = 160;
    /** route 列宽（V111）：写侧超长截断而不是报错——路由越界时前端退回按类目派生，读的人不该被一条长路径卡住。 */
    static final int ROUTE_WIDTH = 255;

    /**
     * 平台投递网关（{@code JooqNotificationFactGateway}）与交易域通知共用 {@code notification} 表：
     * 同表 kind 是异构词表——平台行 kind='SOCIAL'（投递退订口径），交易行 kind='errand.order.expired'
     * 等（跑腿超时等业务通知），社产行 kind=动作名。社交流读路径按**白名单**只认自己的动作词表：
     * 黑名单（KIND.ne('SOCIAL')）每接入一个新域就会再打挂一次（2026-10-05 staging 实测：
     * errand.order.expired 行把通知列表打成 500——{@link #map} 按动作枚举解析 kind，异构值直接抛
     * {@link IllegalArgumentException}）。
     */
    private static final Condition IS_SOCIAL_ACTION_ROW = KIND.in(java.util.Arrays.stream(
            com.feige.v2.social.domain.Notification.NotificationAction.values())
            .map(Enum::name)
            .toList());

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, RECIPIENT_ID, DEDUPE_KEY, EVENT_ID, KIND, ACTOR_ID,
            CONTENT_ID, EXPOSED_ACTOR_ID, ACTOR_ALIAS, TARGET_TYPE, TARGET_ID, READ_AT, CREATED_AT, ROUTE};

    private final DSLContext dsl;

    public JooqNotificationRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Notification> insertIfNew(Notification notification) {
        Objects.requireNonNull(notification, "notification");
        try {
            dsl.insertInto(NOTIFICATION)
                    .set(ID, bytes(notification.notificationId()))
                    .set(TENANT_ID, notification.tenantId())
                    .set(RECIPIENT_ID, bytes(notification.recipientId()))
                    .set(DEDUPE_KEY, requireWidth(notification.scopedIdempotencyKey(), KEY_WIDTH, "dedupe_key"))
                    .set(EVENT_ID, truncate(requireEventId(notification.eventId()), EVENT_WIDTH))
                    .set(KIND, notification.action().name())
                    .set(ACTOR_ID, bytes(notification.actorId()))
                    .set(CONTENT_ID, bytes(notification.contentId()))
                    .set(EXPOSED_ACTOR_ID, bytes(notification.exposedActorId()))
                    .set(ACTOR_ALIAS, notification.actorAlias())
                    .set(TARGET_TYPE, notification.targetType().name())
                    .set(TARGET_ID, bytes(notification.targetId()))
                    .set(ROUTE, truncate(notification.route(), ROUTE_WIDTH))
                    .set(READ_AT, utc(notification.readAt()))
                    .set(CREATED_AT, utc(notification.createdAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            boolean exists = dsl.fetchExists(dsl.selectOne().from(NOTIFICATION)
                    .where(RECIPIENT_ID.eq(bytes(notification.recipientId())))
                    .and(DEDUPE_KEY.eq(notification.scopedIdempotencyKey())));
            if (exists) {
                return Optional.empty();
            }
            throw ErrorCode.CONFLICT.of("通知 " + notification.notificationId() + " 写入冲突："
                    + duplicateKeyDetail(ex));
        }
        return Optional.of(notification);
    }

    @Override
    public Optional<Notification> findByScope(String scopedIdempotencyKey) {
        return fetchOne(DEDUPE_KEY.eq(requireWidth(scopedIdempotencyKey, KEY_WIDTH, "dedupe_key")));
    }

    @Override
    public Optional<Notification> findByEventId(String eventId) {
        // 同一事件扇出多行（每个收件人一行）：重放判定取最早一行即可。
        return dsl.select(COLUMNS).from(NOTIFICATION)
                .where(EVENT_ID.eq(requireEventId(eventId)))
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Notification> findById(PublicId notificationId) {
        Objects.requireNonNull(notificationId, "notificationId");
        return fetchOne(ID.eq(bytes(notificationId)));
    }

    @Override
    public CursorPage<Notification> pageOf(PublicId recipientId, long tenantId, boolean unreadOnly, String cursor,
                                           int limit) {
        Objects.requireNonNull(recipientId, "recipientId");
        Condition condition = RECIPIENT_ID.eq(bytes(recipientId)).and(TENANT_ID.eq(tenantId))
                .and(IS_SOCIAL_ACTION_ROW);
        if (unreadOnly) {
            condition = condition.and(READ_AT.isNull());
        }
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        int bounded = Math.max(1, limit);
        List<Notification> fetched = dsl.select(COLUMNS).from(NOTIFICATION)
                .where(condition)
                .orderBy(ID.desc())
                .limit(bounded + 1)
                .fetch(this::map);
        return SocialValues.pageOf(fetched, bounded, notification -> notification.notificationId().value());
    }

    @Override
    public long unreadCount(PublicId recipientId, long tenantId) {
        Objects.requireNonNull(recipientId, "recipientId");
        Integer count = dsl.selectCount().from(NOTIFICATION)
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(IS_SOCIAL_ACTION_ROW)
                .and(READ_AT.isNull())
                .fetchOne(0, Integer.class);
        return count == null ? 0L : count;
    }

    @Override
    public java.util.Map<Notification.NotificationAction, Long> unreadCountsByAction(PublicId recipientId,
                                                                                      long tenantId) {
        Objects.requireNonNull(recipientId, "recipientId");
        java.util.Map<Notification.NotificationAction, Long> counts =
                new java.util.EnumMap<>(Notification.NotificationAction.class);
        dsl.select(KIND, org.jooq.impl.DSL.count())
                .from(NOTIFICATION)
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(IS_SOCIAL_ACTION_ROW)
                .and(READ_AT.isNull())
                .groupBy(KIND)
                .fetch(row -> {
                    try {
                        counts.put(Notification.NotificationAction.valueOf(row.value1()),
                                row.value2().longValue());
                    } catch (IllegalArgumentException unknownAction) {
                        // 词表外的历史 kind 不参与分类计数（列表仍可见但不在已知类目里）。
                    }
                    return null;
                });
        return counts;
    }

    @Override
    public java.util.List<IdempotentNotificationRepository.UnreadDirectMessageTarget> unreadDirectMessageTargets(
            PublicId recipientId, long tenantId) {
        Objects.requireNonNull(recipientId, "recipientId");
        var conversation = table(name("conversation"));
        var conversationId = field(name("conversation", "id"), byte[].class);
        var conversationTenant = field(name("conversation", "tenant_id"), Long.class);
        var participantA = field(name("conversation", "participant_a"), byte[].class);
        var participantB = field(name("conversation", "participant_b"), byte[].class);
        var listingId = field(name("conversation", "listing_id"), byte[].class);
        var peerId = org.jooq.impl.DSL.when(participantA.eq(bytes(recipientId)), participantB).otherwise(participantA);
        var participantScope = participantA.eq(bytes(recipientId)).or(participantB.eq(bytes(recipientId)));
        return dsl.select(TARGET_ID, peerId, listingId.isNotNull(), conversationId.isNotNull().and(participantScope),
                        org.jooq.impl.DSL.count())
                .from(NOTIFICATION.leftJoin(conversation).on(TARGET_ID.eq(conversationId)
                        .and(TENANT_ID.eq(conversationTenant))))
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(KIND.eq(Notification.NotificationAction.DIRECT_MESSAGE.name()))
                .and(TARGET_TYPE.eq(Notification.NotificationTargetType.CONVERSATION.name()))
                .and(TARGET_ID.isNotNull())
                .and(READ_AT.isNull())
                .groupBy(TARGET_ID, peerId, listingId.isNotNull(), conversationId.isNotNull().and(participantScope))
                .fetch(row -> new IdempotentNotificationRepository.UnreadDirectMessageTarget(
                        id(row.value1()), id(row.value2()), row.value3(), row.value4(), row.value5().longValue()));
    }

    @Override
    public void markRead(PublicId notificationId, Notification read) {
        Objects.requireNonNull(read, "read");
        int affected = dsl.update(NOTIFICATION)
                .set(READ_AT, utc(read.readAt()))
                .where(ID.eq(bytes(notificationId)))
                .and(READ_AT.isNull())
                .execute();
        if (affected == 0) {
            // 已读重复标记是幂等空操作；行不存在才是错误。
            if (!dsl.fetchExists(dsl.selectOne().from(NOTIFICATION).where(ID.eq(bytes(notificationId))))) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("通知 " + notificationId + " 不存在");
            }
        }
    }

    @Override
    public int markBatchRead(PublicId recipient, long tenant, java.util.List<PublicId> ids, Instant at) {
        var scope = RECIPIENT_ID.eq(bytes(recipient)).and(TENANT_ID.eq(tenant)).and(IS_SOCIAL_ACTION_ROW)
                .and(ID.in(ids.stream().map(id -> bytes(id)).toList()));
        return dsl.transactionResult(configuration -> {
            var tx = configuration.dsl();
            if (tx.select(ID).from(NOTIFICATION).where(scope).orderBy(ID).forUpdate().fetch().size() != ids.size()) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("通知不存在");
            }
            return tx.update(NOTIFICATION).set(READ_AT, utc(at)).where(scope.and(READ_AT.isNull())).execute();
        });
    }

    @Override
    public int markDirectMessageReadThrough(PublicId recipient, long tenant, PublicId conversation,
                                            PublicId anchor, Instant at) {
        var messages = table(name("direct_message"));
        var messageId = field(name("direct_message", "id"), byte[].class);
        return dsl.update(NOTIFICATION).set(READ_AT, utc(at))
                .where(TENANT_ID.eq(tenant)).and(RECIPIENT_ID.eq(bytes(recipient)))
                .and(KIND.eq("DIRECT_MESSAGE")).and(TARGET_ID.eq(bytes(conversation))).and(READ_AT.isNull())
                .andExists(dsl.selectOne().from(messages)
                        .where(field(name("direct_message", "conversation_id"), byte[].class).eq(bytes(conversation)))
                        .and(messageId.le(bytes(anchor)))
                        .and(field(name("direct_message", "sender_id"), byte[].class).ne(bytes(recipient)))
                        .and(field(name("direct_message", "read_at"), LocalDateTime.class).isNotNull())
                        .and(field(name("direct_message", "recalled_at"), LocalDateTime.class).isNull())
                        .and(field(name("direct_message", "destroyed_at"), LocalDateTime.class).isNull())
                        .and(EVENT_ID.eq(field("concat('dm:', lower(bin_to_uuid({0})))", String.class, messageId))))
                .execute();
    }

    @Override
    public int markAllRead(PublicId recipientId, long tenantId, Instant readAt) {
        return markAllRead(recipientId, tenantId, readAt, null);
    }

    @Override
    public int markAllRead(PublicId recipientId, long tenantId, Instant readAt,
                           java.util.Set<Notification.NotificationAction> actions) {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(readAt, "readAt");
        // 单条 UPDATE 完成"筛选 + 置读"，读回的行数即生效数，不存在中间态。
        // 只置读社交流自己的行：平台投递行（kind='SOCIAL'）的已读态归投递网关管。
        return dsl.update(NOTIFICATION)
                .set(READ_AT, utc(readAt))
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(IS_SOCIAL_ACTION_ROW)
                .and(actions == null ? org.jooq.impl.DSL.noCondition() : KIND.in(actions.stream().map(Enum::name).toList()))
                .and(READ_AT.isNull())
                .execute();
    }

    private Optional<Notification> fetchOne(Condition condition) {
        return dsl.select(COLUMNS).from(NOTIFICATION).where(condition).limit(1)
                .fetch(this::map).stream().findFirst();
    }

    Notification map(Record row) {
        PublicId notificationId = requireColumn(id(row.get(ID)), "id", "通知", null);
        String action = requireColumn(row.get(KIND), "kind", "通知", notificationId);
        PublicId actorId = id(row.get(ACTOR_ID));
        String eventId = row.get(EVENT_ID);
        PublicId recipientId = requireColumn(id(row.get(RECIPIENT_ID)), "recipient_id", "通知", notificationId);
        Notification.NotificationAction actionEnum = Notification.NotificationAction.valueOf(action);
        PublicId targetId = requireColumn(id(row.get(TARGET_ID)), "target_id", "通知", notificationId);
        String dedupeKey = requireColumn(row.get(DEDUPE_KEY), "dedupe_key", "通知", notificationId);
        // 消息维度令牌不落独立列：键是唯一真源，恢复时按前缀反解（base = 四段式键；
        // targetId 是 UUID 不含冒号，前缀匹配无歧义）。V46 前的历史行 token 恒为 null。
        String base = Notification.scopeOf(recipientId, actorId, actionEnum, targetId);
        String dedupeToken = dedupeKey.equals(base) ? null
                : (dedupeKey.startsWith(base + ":") ? dedupeKey.substring(base.length() + 1) : null);
        return new Notification(notificationId,
                requireColumn(eventId, "event_id", "通知", notificationId),
                dedupeKey,
                recipientId,
                actorId,
                actionEnum,
                Notification.NotificationTargetType.valueOf(
                        requireColumn(row.get(TARGET_TYPE), "target_type", "通知", notificationId)),
                targetId,
                id(row.get(CONTENT_ID)),
                requireColumn(row.get(TENANT_ID), "tenant_id", "通知", notificationId),
                requireInstant(row.get(CREATED_AT), "created_at", "通知", notificationId),
                SocialValues.instant(row.get(READ_AT)),
                id(row.get(EXPOSED_ACTOR_ID)),
                row.get(READ_AT) != null,
                dedupeToken,
                row.get(ACTOR_ALIAS),
                row.get(ROUTE));
    }

    private static String requireWidth(String value, int max, String column) {
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("通知的 " + column + " 不得为空");
        }
        if (value.length() > max) {
            throw ErrorCode.VALIDATION_FAILED.of("通知的 " + column + " 超过 " + max + " 字符列宽");
        }
        return value;
    }

    private static String requireEventId(String eventId) {
        if (eventId == null || eventId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("通知必须携带稳定 eventId（Inbox 唯一键）");
        }
        return eventId;
    }
}

package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictsOn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.platform.port.NotificationFactGateway;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code notification} 事实表的 jOOQ 网关（V1 + V13 列，平台端口侧实现）。
 *
 * <p>幂等语义全部压在唯一键上：
 * <ul>
 *   <li><b>登记走显式 1062</b>：{@code uk_notification_dedupe (recipient_id, dedupe_key)}
 *       冲突 → {@code appendIfAbsent} 返回 false（重复投递幂等命中）。不用
 *       {@code onConflictDoNothing}——INSERT IGNORE 会把列宽/非空违规一并降级成 warning，
 *       "没写进去"会被误判成"已存在"，通知被静默吞掉；PRIMARY 冲突（事实 id 复用）是调用方
 *       bug，照抛 CONFLICT。</li>
 *   <li><b>同事件回查</b>：{@code event_id}（V13，同一事件扇出多行共享）是非唯一索引，
 *       {@link #findBySourceEvent} 就是端口里 sourceEventId 的落点。</li>
 *   <li><b>渠道回执</b>：{@code delivered_channels}（V17 CSV）由 {@link #markDelivered}
 *       以 {@code NOT FIND_IN_SET} 为谓词的 CAS 追加——重复回执天然幂等（0 行受影响即已登记）。</li>
 * </ul>
 * 标题/正文是密文列（AAD 绑 {@code notification:&lt;id&gt;:title|body}）；
 * masked 行按端口契约写占位文案，密文与占位互不混淆。
 */
public final class JooqNotificationFactGateway implements NotificationFactGateway {

    private static final Table<?> NOTIFICATION = table(name("notification"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> RECIPIENT_ID = field(name("recipient_id"), byte[].class);
    private static final Field<String> DEDUPE_KEY = field(name("dedupe_key"), String.class);
    private static final Field<String> EVENT_ID = field(name("event_id"), String.class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<byte[]> TITLE = field(name("title_ciphertext"), byte[].class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    private static final Field<Boolean> MASKED = field(name("masked"), Boolean.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<String> ROUTE = field(name("route"), String.class);
    private static final Field<LocalDateTime> READ_AT = field(name("read_at"), LocalDateTime.class);
    private static final Field<String> DELIVERED_CHANNELS =
            field(name("delivered_channels"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    /**
     * 平台收件箱行：排除社交流动作（它们走 {@code JooqNotificationRepository} 的渲染/脱敏链）
     * 以及平台投递的 {@code SOCIAL*} 摘要行（避免与社交流重复）。
     */
    private static final List<String> SOCIAL_ACTION_KINDS = java.util.Arrays.stream(
                    com.feige.v2.social.domain.Notification.NotificationAction.values())
            .map(Enum::name)
            .toList();
    private static final Condition INBOX_ROW = KIND.notIn(SOCIAL_ACTION_KINDS).and(KIND.notLike("SOCIAL%"));

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, RECIPIENT_ID, DEDUPE_KEY, EVENT_ID, KIND,
            TITLE, BODY, MASKED, TARGET_TYPE, TARGET_ID, ROUTE, READ_AT, DELIVERED_CHANNELS, CREATED_AT};

    private static final String UK_NOTIFICATION_DEDUPE = "uk_notification_dedupe";
    /** 单个渠道标记的列内宽度上限（列宽 64，最多容纳 3 个渠道的 CSV）。 */
    private static final int CHANNEL_ITEM_MAX = 32;

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqNotificationFactGateway(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public boolean appendIfAbsent(NotificationFact fact) {
        Objects.requireNonNull(fact, "fact");
        try {
            dsl.insertInto(NOTIFICATION)
                    .set(ID, bytes(fact.id()))
                    .set(TENANT_ID, fact.tenantId())
                    .set(RECIPIENT_ID, bytes(fact.recipientId()))
                    .set(DEDUPE_KEY, fact.dedupeKey())
                    .set(EVENT_ID, fact.sourceEventId())
                    .set(KIND, fact.kind())
                    .set(TITLE, fact.title() == null ? null
                            : cipher.encrypt(fact.title(), aad(fact.id(), "title")))
                    .set(BODY, fact.body() == null ? null
                            : cipher.encrypt(fact.body(), aad(fact.id(), "body")))
                    .set(MASKED, fact.masked())
                    .set(TARGET_TYPE, fact.targetType())
                    .set(TARGET_ID, bytes(fact.targetId()))
                    .set(ROUTE, fact.route())
                    .set(READ_AT, utc(fact.readAt()))
                    .set(DELIVERED_CHANNELS, (String) null)
                    .set(CREATED_AT, utc(requireColumn(fact.createdAt(), "created_at",
                            "NotificationFact", fact.id())))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 判定只看数据库点名的那把键。detail() 有 300 字符窗口，而 jOOQ 的消息以整段 SQL 开头，
            // 尾部 for key 'notification.uk_notification_dedupe' 会被切掉——只靠 contains() 会把
            // 去重键冲突误判成主键冲突并抛 CONFLICT（真库上现读过一次，见 HANDOFF §96.4）。
            if (conflictsOn(ex, UK_NOTIFICATION_DEDUPE)) {
                // 同一收件人同一去重键已落一条事实：重复投递的幂等命中
                return false;
            }
            throw ErrorCode.CONFLICT.of("通知事实 id 冲突: " + conflictKey(ex));
        }
        return true;
    }

    @Override
    public Optional<NotificationFact> findByDedupeKey(PublicId recipientId, String dedupeKey) {
        return dsl.select(COLUMNS)
                .from(NOTIFICATION)
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(DEDUPE_KEY.eq(dedupeKey))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<NotificationFact> findById(PublicId notificationId) {
        Objects.requireNonNull(notificationId, "notificationId");
        return dsl.select(COLUMNS)
                .from(NOTIFICATION)
                .where(ID.eq(bytes(notificationId)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public List<NotificationFact> findBySourceEvent(String sourceEventId) {
        Objects.requireNonNull(sourceEventId, "sourceEventId");
        return dsl.select(COLUMNS)
                .from(NOTIFICATION)
                .where(EVENT_ID.eq(sourceEventId))
                .orderBy(ID)
                .limit(1000)
                .fetch(this::map);
    }

    @Override
    public void markDelivered(PublicId notificationId, String channel) {
        Objects.requireNonNull(notificationId, "notificationId");
        Objects.requireNonNull(channel, "channel");
        if (channel.isBlank() || channel.contains(",") || channel.length() > CHANNEL_ITEM_MAX) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道回执标记非法: " + channel);
        }
        // 回执是追加语义：concat_ws 跳过 NULL 首参实现"空则直接登记"；
        // 谓词排除已登记渠道，重复回执 0 行受影响即幂等命中
        dsl.update(NOTIFICATION)
                .set(DELIVERED_CHANNELS, org.jooq.impl.DSL.function("concat_ws", String.class,
                        org.jooq.impl.DSL.val(","), DELIVERED_CHANNELS, org.jooq.impl.DSL.val(channel)))
                .where(ID.eq(bytes(notificationId)))
                .and(DELIVERED_CHANNELS.isNull()
                        .or(org.jooq.impl.DSL.not(
                                org.jooq.impl.DSL.condition("FIND_IN_SET({0}, {1}) > 0",
                                        org.jooq.impl.DSL.val(channel), DELIVERED_CHANNELS))))
                .execute();
        // void 端口：0 行 = 已登记过或行不存在，都是"回执已收敛"，无需上报
    }

    @Override
    public int countAdminPushesSince(PublicId recipientId, java.time.Instant since) {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(since, "since");
        // idx_notification_recipient (recipient_id, created_at) 支撑这个范围计数；
        // event_id 前缀匹配只收运营推送，业务事件（交易/社交）eventId 不撞此前缀。
        Integer count = dsl.selectCount()
                .from(NOTIFICATION)
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(EVENT_ID.startsWith(NotificationFact.ADMIN_PUSH_EVENT_PREFIX))
                .and(CREATED_AT.ge(utc(since)))
                .fetchOne(0, int.class);
        return count == null ? 0 : count;
    }

    @Override
    public CursorPage<NotificationFact> pageInbox(PublicId recipientId, long tenantId, boolean unreadOnly,
                                                  String cursor, int limit) {
        Objects.requireNonNull(recipientId, "recipientId");
        if (limit < 1 || limit > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("通知分页大小必须在 1~100，实际 " + limit);
        }
        List<Condition> conditions = new ArrayList<>();
        conditions.add(RECIPIENT_ID.eq(bytes(recipientId)));
        conditions.add(TENANT_ID.eq(tenantId));
        conditions.add(INBOX_ROW);
        if (unreadOnly) {
            conditions.add(READ_AT.isNull());
        }
        if (cursor != null && !cursor.isBlank()) {
            if (!PublicId.isValid(cursor)) {
                throw ErrorCode.VALIDATION_FAILED.of("通知游标不是合法的 UUIDv7 标识");
            }
            conditions.add(ID.lt(bytes(PublicId.parse(cursor))));
        }
        List<Record> rows = dsl.select(COLUMNS)
                .from(NOTIFICATION)
                .where(conditions)
                .orderBy(ID.desc())
                .limit(limit + 1L)
                .fetch();
        List<NotificationFact> fetched = rows.stream().map(this::map).toList();
        boolean hasMore = fetched.size() > limit;
        List<NotificationFact> page = hasMore ? fetched.subList(0, limit) : fetched;
        String next = hasMore && !page.isEmpty() ? page.get(page.size() - 1).id().value() : null;
        return new CursorPage<>(page, next, hasMore);
    }

    @Override
    public long unreadInboxCount(PublicId recipientId, long tenantId) {
        Objects.requireNonNull(recipientId, "recipientId");
        Integer count = dsl.selectCount()
                .from(NOTIFICATION)
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(INBOX_ROW)
                .and(READ_AT.isNull())
                .fetchOne(0, int.class);
        return count == null ? 0L : count;
    }

    @Override
    public java.util.Map<String, Long> unreadInboxCountsByKind(PublicId recipientId, long tenantId) {
        Objects.requireNonNull(recipientId, "recipientId");
        java.util.Map<String, Long> counts = new java.util.LinkedHashMap<>();
        dsl.select(KIND, org.jooq.impl.DSL.count())
                .from(NOTIFICATION)
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(INBOX_ROW)
                .and(READ_AT.isNull())
                .groupBy(KIND)
                .fetch(row -> {
                    counts.put(row.value1(), row.value2().longValue());
                    return null;
                });
        return counts;
    }

    @Override
    public Optional<NotificationFact> markInboxRead(PublicId notificationId, PublicId recipientId,
                                                    long tenantId, Instant readAt) {
        Objects.requireNonNull(notificationId, "notificationId");
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(readAt, "readAt");
        dsl.update(NOTIFICATION)
                .set(READ_AT, utc(readAt))
                .where(ID.eq(bytes(notificationId)))
                .and(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(INBOX_ROW)
                .and(READ_AT.isNull())
                .execute();
        return findInboxById(notificationId, recipientId, tenantId);
    }

    @Override
    public int markAllInboxRead(PublicId recipientId, long tenantId, Instant readAt) {
        return markAllInboxRead(recipientId, tenantId, readAt, null);
    }

    @Override
    public int markAllInboxRead(PublicId recipientId, long tenantId, Instant readAt, String category) {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(readAt, "readAt");
        var trade = KIND.eq("TRADE_ORDER").or(KIND.startsWith("ERRAND_")).or(KIND.startsWith("errand."));
        var verification = trade.not().and(KIND.eq("RIDER_CERT").or(KIND.contains("VERIFICATION")));
        var reminder = trade.not().and(verification.not())
                .and(KIND.startsWith("REMINDER").or(KIND.startsWith("secondhand.sale.")));
        org.jooq.Condition filter = category == null ? org.jooq.impl.DSL.noCondition() : switch (category) {
            case "TRADE" -> trade;
            case "VERIFICATION" -> verification;
            case "REMINDER" -> reminder;
            case "SYSTEM" -> trade.or(verification).or(reminder).not();
            default -> org.jooq.impl.DSL.falseCondition();
        };
        return dsl.update(NOTIFICATION)
                .set(READ_AT, utc(readAt))
                .where(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(INBOX_ROW).and(filter)
                .and(READ_AT.isNull())
                .execute();
    }

    private Optional<NotificationFact> findInboxById(PublicId notificationId, PublicId recipientId, long tenantId) {
        return dsl.select(COLUMNS)
                .from(NOTIFICATION)
                .where(ID.eq(bytes(notificationId)))
                .and(RECIPIENT_ID.eq(bytes(recipientId)))
                .and(TENANT_ID.eq(tenantId))
                .and(INBOX_ROW)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private NotificationFact map(Record row) {
        PublicId notificationId = requireColumn(id(row.get(ID)), "id", "NotificationFact", null);
        byte[] title = row.get(TITLE);
        byte[] body = row.get(BODY);
        return new NotificationFact(notificationId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "NotificationFact", notificationId),
                requireColumn(id(row.get(RECIPIENT_ID)), "recipient_id", "NotificationFact", notificationId),
                requireColumn(row.get(DEDUPE_KEY), "dedupe_key", "NotificationFact", notificationId),
                requireColumn(row.get(KIND), "kind", "NotificationFact", notificationId),
                title == null ? null
                        : new String(cipher.decrypt(title, aad(notificationId, "title")),
                                StandardCharsets.UTF_8),
                bodyOf(body, notificationId),
                row.get(ROUTE),
                requireColumn(row.get(MASKED), "masked", "NotificationFact", notificationId),
                row.get(TARGET_TYPE),
                id(row.get(TARGET_ID)),
                row.get(EVENT_ID),
                instant(row.get(READ_AT)),
                requireInstant(row.get(CREATED_AT), "created_at", "NotificationFact", notificationId));
    }

    /**
     * 正文解密：新行用 {@code :body}；历史 commerce 通知（JooqCommerceNotifier 在补标题/正文之前）
     * 用 {@code :params} 写入参数 JSON。升级后旧通知仍必须能读——否则整个收件箱列表 500。
     * 参数 JSON 不是用户文案，回 null（页面不展示 {@code {"orderNo":...}} 当摘要）；
     * 两种 AAD 都解不开 = 真损坏，抛首次错误而不是静默吞。
     */
    private String bodyOf(byte[] body, PublicId notificationId) {
        if (body == null) {
            return null;
        }
        try {
            return new String(cipher.decrypt(body, aad(notificationId, "body")), StandardCharsets.UTF_8);
        } catch (RuntimeException bodyAadFailed) {
            try {
                String legacy = new String(cipher.decrypt(body, aad(notificationId, "params")),
                        StandardCharsets.UTF_8);
                return legacy.startsWith("{") ? null : legacy;
            } catch (RuntimeException legacyAadFailed) {
                throw bodyAadFailed;
            }
        }
    }

    private static String aad(PublicId id, String column) {
        return "notification:" + id.value() + ":" + column;
    }
}

package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.instant;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;
import static org.jooq.impl.DSL.when;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.DirectMessage;
import com.feige.v2.social.domain.DirectMessageStatus;
import com.feige.v2.social.port.DirectMessageRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code direct_message}（V1 + V13）的 jOOQ 仓储。
 *
 * <p>幂等：{@code insertIfNew} 依赖 {@code uk_message_client (conversation_id, sender_id, client_message_id)}
 * （client_message_id 在 V13 放宽到 191 以容纳服务端作用域键），并发重试只有一条生效；
 * 冲突时显式按 1062 分类，返回 empty 表示重放，绝不用 INSERT IGNORE 掩盖其它写入失败。
 *
 * <p>乐观锁：V1 的 direct_message 没有 version 列，V13 也刻意不加——消息只有三个"恰好发生一次"
 * 的状态迁移（delivered / read / revoked），它们本身就是可比较的状态。CAS 用派生版本实现：
 * <pre>derived = 1 + (delivered_at IS NOT NULL) + (read_at IS NOT NULL) + (recalled_at IS NOT NULL)</pre>
 * 与聚合的 lockVersion 推进规则一一对应（send=1，每个一次性迁移 +1）。UPDATE 以
 * {@code derived = expectedLockVersion} 为谓词、按影响行数判定冲突，不需要第二个真源。
 *
 * <p>recipient 无列：收件人 = 会话里非发送方一方，由 {@code JOIN conversation} 推导
 * （ {@code uk_conversation_pair} 保证恰好两人，不会把行翻倍）。
 */
public final class JooqDirectMessageRepository implements DirectMessageRepository {

    private static final Table<?> MESSAGE = table(name("direct_message"));
    private static final Table<?> CONVERSATION = table(name("conversation"));

    private static final Field<byte[]> ID = field(name("direct_message", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("direct_message", "tenant_id"), Long.class);
    private static final Field<byte[]> CONVERSATION_ID =
            field(name("direct_message", "conversation_id"), byte[].class);
    private static final Field<byte[]> SENDER_ID = field(name("direct_message", "sender_id"), byte[].class);
    private static final Field<byte[]> BODY_CIPHERTEXT =
            field(name("direct_message", "body_ciphertext"), byte[].class);
    private static final Field<byte[]> QUOTED_CONTENT_ID =
            field(name("direct_message", "quoted_content_id"), byte[].class);
    /** V113：转发来源消息 ID（转发 = 新文本消息，仅作展示/审计回链）。 */
    private static final Field<byte[]> FORWARDED_FROM_MESSAGE_ID =
            field(name("direct_message", "forwarded_from_message_id"), byte[].class);
    private static final Field<byte[]> REPLY_TO_MESSAGE_ID =
            field(name("direct_message", "reply_to_message_id"), byte[].class);
    /** V113：正文小写归一化副本（会话内 LIKE 搜索用；与 body_ciphertext 同事务落库）。 */
    private static final Field<String> CLIENT_MESSAGE_ID =
            field(name("direct_message", "client_message_id"), String.class);
    private static final Field<LocalDateTime> DELIVERED_AT =
            field(name("direct_message", "delivered_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> READ_AT = field(name("direct_message", "read_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RECALLED_AT =
            field(name("direct_message", "recalled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DESTROYED_AT =
            field(name("direct_message", "destroyed_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("direct_message", "created_at"), LocalDateTime.class);

    /** 会话两个参与者列（join 侧），用于推导收件人。 */
    private static final Field<byte[]> PARTICIPANT_A = field(name("conversation", "participant_a"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_B = field(name("conversation", "participant_b"), byte[].class);

    /** 会话侧其余列（join 侧，未读总览 R-3 的会话级谓词用；字段名带 _C 后缀与消息侧区分）。 */
    private static final Field<Long> TENANT_ID_C = field(name("conversation", "tenant_id"), Long.class);
    private static final Field<Boolean> PENDING_REQUEST_C =
            field(name("conversation", "pending_request"), Boolean.class);
    private static final Field<Boolean> REQUEST_HIDDEN_C =
            field(name("conversation", "request_hidden"), Boolean.class);
    private static final Field<byte[]> OPENER_ID_C = field(name("conversation", "opener_id"), byte[].class);
    private static final Field<byte[]> LISTING_ID_C = field(name("conversation", "listing_id"), byte[].class);

    /** 派生版本：与聚合 lockVersion 推进规则一一对应，见类注释。 */
    private static final Field<Long> DERIVED_VERSION = inline(1L)
            .plus(when(DELIVERED_AT.isNotNull(), inline(1L)).otherwise(inline(0L)))
            .plus(when(READ_AT.isNotNull(), inline(1L)).otherwise(inline(0L)))
            .plus(when(RECALLED_AT.isNotNull(), inline(1L)).otherwise(inline(0L)));

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, CONVERSATION_ID, SENDER_ID, BODY_CIPHERTEXT,
            QUOTED_CONTENT_ID, FORWARDED_FROM_MESSAGE_ID, REPLY_TO_MESSAGE_ID, CLIENT_MESSAGE_ID,
            DELIVERED_AT, READ_AT,
            RECALLED_AT, DESTROYED_AT, CREATED_AT, PARTICIPANT_A, PARTICIPANT_B};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqDirectMessageRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public Optional<DirectMessage> insertIfNew(DirectMessage message) {
        Objects.requireNonNull(message, "message");
        try {
            dsl.insertInto(MESSAGE)
                    .set(ID, bytes(message.id()))
                    .set(TENANT_ID, message.tenantId())
                    .set(CONVERSATION_ID, bytes(message.conversationId()))
                    .set(SENDER_ID, bytes(message.senderId()))
                    .set(BODY_CIPHERTEXT, cipher.encrypt(message.persistedBodyForStorage(), bodyAad(message.id())))
                    .set(QUOTED_CONTENT_ID, bytes(message.quotedContentId()))
                    .set(FORWARDED_FROM_MESSAGE_ID, bytes(message.forwardedFromMessageId()))
                    .set(REPLY_TO_MESSAGE_ID, bytes(message.replyToMessageId()))
                    .set(CLIENT_MESSAGE_ID, requireScope(message.scopedIdempotencyKey()))
                    .set(DELIVERED_AT, utc(message.deliveredAt()))
                    .set(READ_AT, utc(message.readAt()))
                    .set(RECALLED_AT, utc(message.revokedAt()))
                    .set(CREATED_AT, utc(message.createdAt()))
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出（V13 之前的 64 宽度就是这样炸的）一起降级成"已存在"。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return Optional.empty();
        }
        return Optional.of(message);
    }

    @Override
    public void update(DirectMessage message, long expectedLockVersion) {
        Objects.requireNonNull(message, "message");
        if (message.lockVersion() != expectedLockVersion + 1) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("消息 " + message.id() + " 乐观锁版本不连续：期望 "
                    + (expectedLockVersion + 1) + "，实际 " + message.lockVersion());
        }
        int affected = dsl.update(MESSAGE)
                .set(BODY_CIPHERTEXT, cipher.encrypt(message.persistedBodyForStorage(), bodyAad(message.id())))
                .set(QUOTED_CONTENT_ID, bytes(message.quotedContentId()))
                .set(DELIVERED_AT, utc(message.deliveredAt()))
                .set(READ_AT, utc(message.readAt()))
                .set(RECALLED_AT, utc(message.revokedAt()))
                .where(ID.eq(bytes(message.id())))
                .and(DERIVED_VERSION.eq(expectedLockVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("消息 " + message.id()
                    + " 派生状态版本冲突：期望 delivered/read/recalled 迁移计数 = " + expectedLockVersion);
        }
    }

    @Override
    public Optional<DirectMessage> findById(PublicId messageId) {
        Objects.requireNonNull(messageId, "messageId");
        return fetchOne(ID.eq(bytes(messageId)));
    }

    @Override
    public Optional<DirectMessage> findByScope(String scopedKey) {
        return fetchOne(CLIENT_MESSAGE_ID.eq(requireScope(scopedKey)));
    }

    @Override
    public CursorPage<DirectMessage> pageOf(PublicId conversationId, Instant after, String cursor, int limit) {
        Objects.requireNonNull(conversationId, "conversationId");
        Condition condition = CONVERSATION_ID.eq(bytes(conversationId));
        if (after != null) {
            condition = condition.and(CREATED_AT.gt(utc(after)));
        }
        if (cursor != null && !cursor.isBlank()) {
            // 回走游标：id < cursor 取"更早一页"。与 orderBy(ID.desc()) 配套，游标 = 上一页最旧一条。
            condition = condition.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        int bounded = Math.max(1, limit);
        // 最新优先（desc）+ 回走游标：首页即最新一页，"加载更早"逐页回走——
        // 与楼中楼 / 会话列表 / 通知同一约定。此前误用 asc + id > cursor：首页返回的是会话最早
        // 的一页，且新消息（id 更大）永远落不进首页，"查看更早"实际拉的是更新的消息（方向相反）。
        List<DirectMessage> fetched = dsl.select(COLUMNS).from(MESSAGE).join(CONVERSATION)
                .on(CONVERSATION_ID.eq(field(name("conversation", "id"), byte[].class)))
                .where(condition)
                .orderBy(ID.desc())
                .limit(bounded + 1)
                .fetch(this::map);
        return SocialValues.pageOf(fetched, bounded, message -> message.id().value());
    }

    @Override
    public List<DirectMessage> undeliveredFor(PublicId recipientId, long tenantId, PublicId afterId, int limit) {
        Objects.requireNonNull(recipientId, "recipientId");
        byte[] recipient = bytes(recipientId);
        // 收件人 = 会话中非发送方一方；不含已撤回与已销毁消息（占位文案没有补发价值，B1.2）。
        Condition recipientSide = PARTICIPANT_A.eq(recipient).or(PARTICIPANT_B.eq(recipient));
        return dsl.select(COLUMNS).from(MESSAGE).join(CONVERSATION)
                .on(CONVERSATION_ID.eq(field(name("conversation", "id"), byte[].class)))
                .where(recipientSide).and(TENANT_ID.eq(tenantId)).and(TENANT_ID_C.eq(tenantId))
                .and(afterId == null ? org.jooq.impl.DSL.noCondition() : ID.gt(bytes(afterId)))
                .and(SENDER_ID.ne(recipient))
                .and(DELIVERED_AT.isNull())
                .and(RECALLED_AT.isNull())
                .and(DESTROYED_AT.isNull())
                .orderBy(ID.asc())
                .limit(Math.max(1, limit))
                .fetch(this::map);
    }

    @Override
    public List<DirectMessage> undeliveredInConversation(PublicId conversationId, PublicId recipientId,
                                                         int limit) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(recipientId, "recipientId");
        // 单会话补发：直接按 conversation_id 收敛，不 JOIN 会话表（调用方已校验参与者身份）。
        // sender_id != recipientId 排除自己发的消息；不含已撤回/已销毁（占位文案无补发价值）。
        return dsl.select(COLUMNS).from(MESSAGE)
                .where(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(SENDER_ID.ne(bytes(recipientId)))
                .and(DELIVERED_AT.isNull())
                .and(RECALLED_AT.isNull())
                .and(DESTROYED_AT.isNull())
                .orderBy(ID.asc())
                .limit(Math.max(1, limit))
                .fetch(this::map);
    }

    @Override
    public long unreadCount(PublicId conversationId, PublicId participantId, Instant lastReadAt) {
        Objects.requireNonNull(conversationId, "conversationId");
        Condition condition = CONVERSATION_ID.eq(bytes(conversationId))
                .and(SENDER_ID.ne(bytes(participantId)))
                .and(READ_AT.isNull())
                .and(RECALLED_AT.isNull())
                .and(DESTROYED_AT.isNull());
        if (lastReadAt != null) {
            condition = condition.and(CREATED_AT.gt(utc(lastReadAt)));
        }
        Integer count = dsl.selectCount().from(MESSAGE).where(condition).fetchOne(0, Integer.class);
        return count == null ? 0L : count;
    }

    @Override
    public long countActiveBySender(PublicId conversationId, PublicId senderId) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(senderId, "senderId");
        // 陌生消息请求态的 3 条硬闸：撤回不释放名额（Threads 口径）——撤回的消息仍计入
        // "该发送方已发出的请求条数"，防止骚扰者撤回重发绕过限制。因此这里不过滤
        // RECALLED_AT，只排除 90 天销毁（历史事实已物理清除）。
        Integer count = dsl.selectCount().from(MESSAGE)
                .where(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(SENDER_ID.eq(bytes(senderId)))
                .and(DESTROYED_AT.isNull())
                .fetchOne(0, Integer.class);
        return count == null ? 0L : count;
    }

    @Override
    public List<DirectMessage> neighbours(PublicId conversationId, PublicId target, boolean older, int limit) {
        return dsl.select(COLUMNS).from(MESSAGE).join(CONVERSATION)
                .on(CONVERSATION_ID.eq(field(name("conversation", "id"), byte[].class)))
                .where(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(older ? ID.lt(bytes(target)) : ID.gt(bytes(target)))
                .orderBy(older ? ID.desc() : ID.asc()).limit(limit).fetch(this::map);
    }

    @Override
    public Optional<DirectMessage> latestFor(PublicId conversationId) {
        Objects.requireNonNull(conversationId, "conversationId");
        List<DirectMessage> fetched = dsl.select(COLUMNS).from(MESSAGE).join(CONVERSATION)
                .on(CONVERSATION_ID.eq(field(name("conversation", "id"), byte[].class)))
                .where(CONVERSATION_ID.eq(bytes(conversationId)))
                .orderBy(ID.desc())
                .limit(1)
                .fetch(this::map);
        return fetched.stream().findFirst();
    }

    @Override
    public Optional<Instant> latestUnansweredConsultationAt(long tenantId, PublicId conversationId, PublicId listingId,
                                                            PublicId buyer, PublicId seller, Instant after) {
        var listing = table(name("secondhand_listing"));
        var sellerOwnsListing = dsl.selectOne().from(listing)
                .where(field(name("secondhand_listing", "tenant_id"), Long.class).eq(tenantId))
                .and(field(name("secondhand_listing", "id"), byte[].class).eq(bytes(listingId)))
                .and(field(name("secondhand_listing", "seller_id"), byte[].class).eq(bytes(seller)));
        // The send transaction holds the conversation row and uses READ COMMITTED. A plain read sees the
        // preceding send without taking message locks that would conflict with read and delivery receipts.
        return dsl.select(SENDER_ID, CREATED_AT).from(MESSAGE)
                .where(TENANT_ID.eq(tenantId)).and(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(CREATED_AT.gt(utc(after))).andExists(sellerOwnsListing)
                .orderBy(CREATED_AT.desc(), ID.desc()).limit(1).fetchOptional()
                .filter(row -> buyer.equals(id(row.get(SENDER_ID))))
                .map(row -> instant(row.get(CREATED_AT)));
    }

    @Override
    public CursorPage<DirectMessage> searchCandidatesInConversation(PublicId conversationId, String cursor,
                                                                   int limit) {
        Objects.requireNonNull(conversationId, "conversationId");
        Condition condition = CONVERSATION_ID.eq(bytes(conversationId))
                .and(RECALLED_AT.isNull())
                .and(DESTROYED_AT.isNull());
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        int bounded = Math.max(1, limit);
        List<DirectMessage> fetched = dsl.select(COLUMNS).from(MESSAGE).join(CONVERSATION)
                .on(CONVERSATION_ID.eq(field(name("conversation", "id"), byte[].class)))
                .where(condition)
                .orderBy(ID.desc())
                .limit(bounded + 1)
                .fetch(this::map);
        return SocialValues.pageOf(fetched, bounded, message -> message.id().value());
    }

    @Override
    public List<UnreadConsultationContribution> unreadConsultationContributions(long tenantId,
            PublicId participantId, java.util.Set<PublicId> restrictedPeers) {
        return unreadConversationContributions(tenantId, participantId, restrictedPeers).stream()
                .filter(UnreadConversationContribution::consultation)
                .map(row -> new UnreadConsultationContribution(row.conversationId(), row.peerId(), row.unreadCount(), row.pendingRequest()))
                .toList();
    }

    @Override
    public List<UnreadConversationContribution> unreadConversationContributions(long tenantId,
            PublicId participantId, java.util.Set<PublicId> restrictedPeers) {
        byte[] participant = bytes(participantId);
        Field<byte[]> conversationId = field(name("conversation", "id"), byte[].class);
        Field<byte[]> peer = when(PARTICIPANT_A.eq(participant), PARTICIPANT_B).otherwise(PARTICIPANT_A);
        Field<Integer> unreadCount = org.jooq.impl.DSL.count(ID).as("unread_count");
        Condition hiddenRequest = PENDING_REQUEST_C.eq(true).and(REQUEST_HIDDEN_C.eq(true))
                .and(OPENER_ID_C.ne(participant));
        Condition pendingRequest = PENDING_REQUEST_C.eq(true).and(OPENER_ID_C.isNotNull())
                .and(OPENER_ID_C.ne(participant));
        Condition scope = TENANT_ID_C.eq(tenantId)
                .and(PARTICIPANT_A.eq(participant).or(PARTICIPANT_B.eq(participant)))
                .and(hiddenRequest.not());
        if (restrictedPeers != null && !restrictedPeers.isEmpty()) {
            scope = scope.and(peer.notIn(restrictedPeers.stream().map(SocialValues::bytes).toList()));
        }
        Condition unread = CONVERSATION_ID.eq(conversationId).and(TENANT_ID.eq(tenantId))
                .and(SENDER_ID.ne(participant)).and(READ_AT.isNull())
                .and(RECALLED_AT.isNull()).and(DESTROYED_AT.isNull());
        return dsl.select(conversationId, peer, PENDING_REQUEST_C, OPENER_ID_C, LISTING_ID_C, unreadCount)
                .from(CONVERSATION).leftJoin(MESSAGE).on(unread)
                .where(scope)
                .groupBy(conversationId, PARTICIPANT_A, PARTICIPANT_B, PENDING_REQUEST_C, OPENER_ID_C)
                .having(unreadCount.gt(0).or(pendingRequest))
                .fetch(row -> new UnreadConversationContribution(id(row.get(conversationId)), id(row.get(peer)),
                        row.get(unreadCount).longValue(), Boolean.TRUE.equals(row.get(PENDING_REQUEST_C))
                                && row.get(OPENER_ID_C) != null
                                && !java.util.Arrays.equals(row.get(OPENER_ID_C), participant),
                        row.get(LISTING_ID_C) != null));
    }

    @Override
    public UnreadSummary unreadSummaryOf(long tenantId, PublicId participantId,
                                         java.util.Set<PublicId> restrictedPeers) {
        Objects.requireNonNull(participantId, "participantId");
        byte[] participant = bytes(participantId);
        // 总未读：与 unreadCount 同口径（对方发/未读/未撤回），外加会话级排除——
        // 我隐藏的请求（隐藏即不打扰）与我限制的对端（V68 静默）。COUNT 无排序，双侧 OR
        // 不吃 filesort 罚款；V105 双索引对两半扫描各有所帮助。
        Condition mine = TENANT_ID_C.eq(tenantId)
                .and(PARTICIPANT_A.eq(participant).or(PARTICIPANT_B.eq(participant)));
        Condition hiddenRequestOfMine = PENDING_REQUEST_C.eq(true)
                .and(REQUEST_HIDDEN_C.eq(true))
                .and(OPENER_ID_C.ne(participant));
        Condition totalCondition = mine
                .and(SENDER_ID.ne(participant))
                .and(READ_AT.isNull())
                .and(RECALLED_AT.isNull())
                .and(DESTROYED_AT.isNull())
                .and(hiddenRequestOfMine.not());
        java.util.Set<byte[]> restricted = restrictedPeers == null ? java.util.Set.of()
                : restrictedPeers.stream().map(SocialValues::bytes).collect(java.util.stream.Collectors.toSet());
        if (!restricted.isEmpty()) {
            totalCondition = totalCondition.and(SENDER_ID.notIn(restricted));
        }
        var total = dsl.select(org.jooq.impl.DSL.count(), org.jooq.impl.DSL.countDistinct(CONVERSATION_ID))
                .from(MESSAGE).join(CONVERSATION)
                .on(CONVERSATION_ID.eq(field(name("conversation", "id"), byte[].class)))
                .where(totalCondition).fetchSingle();
        // 待处理请求：请求态、对方发起、我未隐藏（hidden 请求不提醒，去已隐藏 Tab 才看得见）
        Condition pendingCondition = mine
                .and(PENDING_REQUEST_C.eq(true))
                .and(OPENER_ID_C.isNotNull())
                .and(OPENER_ID_C.ne(participant))
                .and(REQUEST_HIDDEN_C.ne(true));
        if (!restricted.isEmpty()) {
            pendingCondition = pendingCondition.and(OPENER_ID_C.notIn(restricted));
        }
        Integer pending = dsl.selectCount().from(CONVERSATION).where(pendingCondition)
                .fetchOne(0, Integer.class);
        return new UnreadSummary(total.value1(), pending == null ? 0L : pending, total.value2());
    }

    @Override
    public ReadStateAggregate readStateOfMine(PublicId conversationId, PublicId senderId) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(senderId, "senderId");
        // 我发的消息 = sender_id = me；对方已读 = read_at 非空（未撤回）。
        Condition mine = CONVERSATION_ID.eq(bytes(conversationId))
                .and(SENDER_ID.eq(bytes(senderId)))
                .and(RECALLED_AT.isNull()).and(DESTROYED_AT.isNull());
        // 最新一条已读消息的 read_at（对方置读时刻）。
        LocalDateTime latestRead = dsl.select(org.jooq.impl.DSL.max(READ_AT)).from(MESSAGE)
                .where(mine.and(READ_AT.isNotNull()))
                .fetchOne(0, LocalDateTime.class);
        Integer readCount = dsl.selectCount().from(MESSAGE).where(mine.and(READ_AT.isNotNull()))
                .fetchOne(0, Integer.class);
        Integer unreadCount = dsl.selectCount().from(MESSAGE).where(mine.and(READ_AT.isNull()))
                .fetchOne(0, Integer.class);
        byte[] through = dsl.select(ID).from(MESSAGE).where(mine.and(READ_AT.isNotNull()))
                .orderBy(ID.desc()).limit(1).fetchOne(ID);
        return new ReadStateAggregate(instant(latestRead), readCount == null ? 0L : readCount,
                unreadCount == null ? 0L : unreadCount, through == null ? null : id(through));
    }

    @Override
    public int markReadThrough(PublicId conversationId, PublicId readerId, PublicId anchor, Instant readAt) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(readerId, "readerId");
        Objects.requireNonNull(readAt, "readAt");
        // 位点不在此处推进（由会话聚合持久化），这里只把"对方的、尚未读、未撤回"的消息一次置读。
        return dsl.update(MESSAGE)
                .set(READ_AT, utc(readAt))
                .where(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(SENDER_ID.ne(bytes(readerId)))
                .and(anchor == null ? org.jooq.impl.DSL.noCondition() : ID.le(bytes(anchor)))
                .and(DESTROYED_AT.isNull())
                .and(READ_AT.isNull())
                .and(RECALLED_AT.isNull())
                .execute();
    }

    @Override
    public int markDelivered(PublicId messageId, PublicId conversationId, long tenantId,
                             PublicId recipient, Instant at) {
        byte[] actor = bytes(recipient);
        return dsl.update(MESSAGE).set(DELIVERED_AT, utc(at))
                .where(ID.eq(bytes(messageId))).and(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(TENANT_ID.eq(tenantId)).and(SENDER_ID.ne(actor))
                .andExists(dsl.selectOne().from(CONVERSATION)
                        .where(field(name("conversation", "id"), byte[].class).eq(bytes(conversationId)))
                        .and(TENANT_ID_C.eq(tenantId)).and(PARTICIPANT_A.eq(actor).or(PARTICIPANT_B.eq(actor))))
                .and(DELIVERED_AT.isNull()).and(RECALLED_AT.isNull()).and(DESTROYED_AT.isNull()).execute();
    }

    private Optional<DirectMessage> fetchOne(Condition condition) {
        return dsl.select(COLUMNS).from(MESSAGE).join(CONVERSATION)
                .on(CONVERSATION_ID.eq(field(name("conversation", "id"), byte[].class)))
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    DirectMessage map(Record row) {
        PublicId messageId = requireColumn(id(row.get(ID)), "id", "私信", null);
        byte[] sender = requireColumn(row.get(SENDER_ID), "sender_id", "私信", messageId);
        byte[] participantA = row.get(PARTICIPANT_A);
        byte[] participantB = row.get(PARTICIPANT_B);
        byte[] recipient = java.util.Arrays.equals(sender, participantA) ? participantB : participantA;
        Instant createdAt = requireInstant(row.get(CREATED_AT), "created_at", "私信", messageId);
        LocalDateTime deliveredAt = row.get(DELIVERED_AT);
        LocalDateTime readAt = row.get(READ_AT);
        LocalDateTime recalledAt = row.get(RECALLED_AT);
        LocalDateTime destroyedAt = row.get(DESTROYED_AT);
        boolean destroyed = destroyedAt != null;
        // 派生状态与派生版本必须与 UPDATE 的 CAS 口径同源，见类注释。
        DirectMessageStatus status = recalledAt != null ? DirectMessageStatus.REVOKED
                : readAt != null ? DirectMessageStatus.READ
                : deliveredAt != null ? DirectMessageStatus.DELIVERED
                : DirectMessageStatus.SENT;
        int derivedVersion = 1 + (deliveredAt != null ? 1 : 0) + (readAt != null ? 1 : 0)
                + (recalledAt != null ? 1 : 0);
        // V113：转发来源消息 ID（普通消息为 null；销毁时一并清空，与 quoted_content_id 同口径）
        byte[] forwardedRaw = row.get(FORWARDED_FROM_MESSAGE_ID);
        PublicId forwardedFrom = destroyed || forwardedRaw == null ? null : id(forwardedRaw);
        byte[] replyToRaw = row.get(REPLY_TO_MESSAGE_ID);
        PublicId replyTo = destroyed || replyToRaw == null ? null : id(replyToRaw);
        return DirectMessage.restore(messageId,
                requireColumn(id(row.get(CONVERSATION_ID)), "conversation_id", "私信", messageId),
                id(sender),
                requireColumn(id(recipient), "recipient(会话参与者)", "私信", messageId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "私信", messageId),
                destroyed ? null : id(row.get(QUOTED_CONTENT_ID)),
                forwardedFrom,
                replyTo,
                destroyed ? DirectMessage.DESTROYED_PLACEHOLDER
                        : cipher.decryptToText(requireColumn(row.get(BODY_CIPHERTEXT), "body_ciphertext", "private message", messageId),
                                bodyAad(messageId)),
                status,
                requireColumn(row.get(CLIENT_MESSAGE_ID), "client_message_id", "私信", messageId),
                createdAt,
                SocialValues.instant(recalledAt),
                SocialValues.instant(deliveredAt),
                SocialValues.instant(readAt),
                derivedVersion, destroyed);
    }

    static String bodyAad(PublicId messageId) {
        return "social:dm:" + messageId.value() + ":body";
    }

    private static String requireScope(String scopedKey) {
        if (scopedKey == null || scopedKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("私信作用域幂等键不得为空");
        }
        if (scopedKey.length() > 191) {
            throw ErrorCode.VALIDATION_FAILED.of("私信作用域幂等键超过 191 字符列宽（V13）");
        }
        return scopedKey;
    }
}

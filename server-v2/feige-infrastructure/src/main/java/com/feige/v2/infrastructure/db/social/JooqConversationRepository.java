package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.port.ConversationRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code conversation}（V1）的 jOOQ 仓储。
 *
 * <p>参与者对按 (小 UUID, 大 UUID) 规范化后写入 {@code (participant_a, participant_b)}，
 * 因此 {@code uk_conversation_pair} 恰好挡住同一对用户的重复会话；findBetween 只需查一个方向。
 *
 * <p>聚合的三个内存态在 V1 表中没有列，刻意不持久化（已登记进端口/表不匹配清单）：
 * <ul>
 *   <li>{@code lastReadAt} 已读位点：真源是 {@code direct_message.read_at}，存第二份必然漂移；</li>
 *   <li>{@code routes} 路由令牌：属于 {@code RealtimeDeliveryPort} 的会话注册表，不是会话聚合的存储事实；</li>
 *   <li>{@code undelivered} 离线计数：由 {@code direct_message.delivered_at IS NULL} 派生。</li>
 * </ul>
 * {@code last_message_id} 同理无聚合字段，UPDATE 不碰它（避免覆盖出"没有消息的位点"）。
 */
public final class JooqConversationRepository implements ConversationRepository {

    private static final Table<?> CONVERSATION = table(name("conversation"));

    private static final Field<byte[]> ID = field(name("conversation", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("conversation", "tenant_id"), Long.class);
    private static final Field<byte[]> PARTICIPANT_A = field(name("conversation", "participant_a"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_B = field(name("conversation", "participant_b"), byte[].class);
    private static final Field<LocalDateTime> LAST_MESSAGE_AT =
            field(name("conversation", "last_message_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("conversation", "created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("conversation", "version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, PARTICIPANT_A, PARTICIPANT_B, LAST_MESSAGE_AT,
            CREATED_AT, VERSION};

    private final DSLContext dsl;

    public JooqConversationRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void insert(Conversation conversation) {
        Objects.requireNonNull(conversation, "conversation");
        requireFreshVersion(conversation.lockVersion(), "会话", conversation.id());
        byte[] first = canonicalFirst(conversation);
        byte[] second = canonicalSecond(conversation);
        try {
            dsl.insertInto(CONVERSATION)
                    .set(ID, bytes(conversation.id()))
                    .set(TENANT_ID, conversation.tenantId())
                    .set(PARTICIPANT_A, first)
                    .set(PARTICIPANT_B, second)
                    .set(LAST_MESSAGE_AT, utc(conversation.lastMessageAt()))
                    .set(CREATED_AT, utc(conversation.createdAt()))
                    .set(VERSION, conversation.lockVersion())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 命中 uk_conversation_pair：同一对用户已有会话，按端口契约由 findBetween 找回，冲突必须可见。
            throw ErrorCode.CONFLICT.of("会话 " + conversation.id() + " 已存在（participant 对唯一键冲突）："
                    + duplicateKeyDetail(ex));
        }
    }

    @Override
    public void update(Conversation conversation, long expectedLockVersion) {
        Objects.requireNonNull(conversation, "conversation");
        requireNextVersion(conversation.lockVersion(), expectedLockVersion + 1, "会话", conversation.id());
        int affected = dsl.update(CONVERSATION)
                .set(LAST_MESSAGE_AT, utc(conversation.lastMessageAt()))
                .set(VERSION, expectedLockVersion + 1)
                .where(ID.eq(bytes(conversation.id())))
                .and(VERSION.eq(expectedLockVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("会话 " + conversation.id()
                    + " 乐观锁冲突：期望 version=" + expectedLockVersion);
        }
    }

    /**
     * 单调推进位点（B2）：{@code CASE WHEN 无位点或更旧 THEN ? ELSE 原值 END}——
     * 并发发送后提交者不会把位点拉回，也不产生 CAS 冲突；NULL 位点（新会话）一次写齐。
     */
    @Override
    public void touchLastMessageAt(PublicId conversationId, java.time.Instant lastMessageAt) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(lastMessageAt, "lastMessageAt");
        LocalDateTime candidate = utc(lastMessageAt);
        dsl.update(CONVERSATION)
                .set(LAST_MESSAGE_AT, org.jooq.impl.DSL.when(LAST_MESSAGE_AT.isNull().or(LAST_MESSAGE_AT.lt(candidate)),
                                candidate)
                        .otherwise(LAST_MESSAGE_AT))
                .where(ID.eq(bytes(conversationId)))
                .execute();
    }

    @Override
    public Optional<Conversation> findById(PublicId conversationId) {
        Objects.requireNonNull(conversationId, "conversationId");
        return fetchOne(ID.eq(bytes(conversationId)));
    }

    @Override
    public Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        byte[] left = UuidBytes.toBytes(first.uuid());
        byte[] right = UuidBytes.toBytes(second.uuid());
        // 写入已按 (小, 大) 规范化；OR 另一个方向是防御历史/外部写入的行。
        Condition pair = PARTICIPANT_A.eq(left).and(PARTICIPANT_B.eq(right))
                .or(PARTICIPANT_A.eq(right).and(PARTICIPANT_B.eq(left)));
        return fetchOne(TENANT_ID.eq(tenantId).and(pair));
    }

    @Override
    public CursorPage<Conversation> pageOf(PublicId participantId, long tenantId, String cursor, int limit) {
        Objects.requireNonNull(participantId, "participantId");
        byte[] participant = bytes(participantId);
        Condition condition = TENANT_ID.eq(tenantId)
                .and(PARTICIPANT_A.eq(participant).or(PARTICIPANT_B.eq(participant)));
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        int bounded = Math.max(1, limit);
        java.util.List<Conversation> fetched = dsl.select(COLUMNS).from(CONVERSATION)
                .where(condition)
                .orderBy(ID.desc())
                .limit(bounded + 1)
                .fetch(JooqConversationRepository::map);
        return SocialValues.pageOf(fetched, bounded, conversation -> conversation.id().value());
    }

    private Optional<Conversation> fetchOne(Condition condition) {
        return dsl.select(COLUMNS).from(CONVERSATION).where(condition).limit(1)
                .fetch(JooqConversationRepository::map).stream().findFirst();
    }

    static Conversation map(Record row) {
        PublicId conversationId = requireColumn(id(row.get(ID)), "id", "会话", null);
        return Conversation.restore(conversationId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "会话", conversationId),
                requireColumn(id(row.get(PARTICIPANT_A)), "participant_a", "会话", conversationId),
                requireColumn(id(row.get(PARTICIPANT_B)), "participant_b", "会话", conversationId),
                requireInstant(row.get(CREATED_AT), "created_at", "会话", conversationId),
                SocialValues.instant(row.get(LAST_MESSAGE_AT)),
                // 表无 updated_at 列：以 created_at 还原。
                requireInstant(row.get(CREATED_AT), "created_at", "会话", conversationId),
                requireColumn(row.get(VERSION), "version", "会话", conversationId));
    }

    private static byte[] canonicalFirst(Conversation conversation) {
        return PublicId.compare(conversation.firstParticipant(), conversation.secondParticipant()) < 0
                ? bytes(conversation.firstParticipant())
                : bytes(conversation.secondParticipant());
    }

    private static byte[] canonicalSecond(Conversation conversation) {
        return PublicId.compare(conversation.firstParticipant(), conversation.secondParticipant()) < 0
                ? bytes(conversation.secondParticipant())
                : bytes(conversation.firstParticipant());
    }
}

package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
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

    /** 派生版本：与聚合 lockVersion 推进规则一一对应，见类注释。 */
    private static final Field<Long> DERIVED_VERSION = inline(1L)
            .plus(when(DELIVERED_AT.isNotNull(), inline(1L)).otherwise(inline(0L)))
            .plus(when(READ_AT.isNotNull(), inline(1L)).otherwise(inline(0L)))
            .plus(when(RECALLED_AT.isNotNull(), inline(1L)).otherwise(inline(0L)));

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, CONVERSATION_ID, SENDER_ID, BODY_CIPHERTEXT,
            QUOTED_CONTENT_ID, CLIENT_MESSAGE_ID, DELIVERED_AT, READ_AT, RECALLED_AT, DESTROYED_AT, CREATED_AT,
            PARTICIPANT_A, PARTICIPANT_B};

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
    public List<DirectMessage> undeliveredFor(PublicId recipientId, int limit) {
        Objects.requireNonNull(recipientId, "recipientId");
        byte[] recipient = bytes(recipientId);
        // 收件人 = 会话中非发送方一方；不含已撤回与已销毁消息（占位文案没有补发价值，B1.2）。
        Condition recipientSide = PARTICIPANT_A.eq(recipient).or(PARTICIPANT_B.eq(recipient));
        return dsl.select(COLUMNS).from(MESSAGE).join(CONVERSATION)
                .on(CONVERSATION_ID.eq(field(name("conversation", "id"), byte[].class)))
                .where(recipientSide)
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
                .and(RECALLED_AT.isNull());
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
    public int markConversationRead(PublicId conversationId, PublicId readerId, Instant readAt) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(readerId, "readerId");
        Objects.requireNonNull(readAt, "readAt");
        // 位点不在此处推进（由会话聚合持久化），这里只把"对方的、尚未读、未撤回"的消息一次置读。
        return dsl.update(MESSAGE)
                .set(READ_AT, utc(readAt))
                .where(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(SENDER_ID.ne(bytes(readerId)))
                .and(READ_AT.isNull())
                .and(RECALLED_AT.isNull())
                .execute();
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
        return DirectMessage.restore(messageId,
                requireColumn(id(row.get(CONVERSATION_ID)), "conversation_id", "私信", messageId),
                id(sender),
                requireColumn(id(recipient), "recipient(会话参与者)", "私信", messageId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "私信", messageId),
                destroyed ? null : id(row.get(QUOTED_CONTENT_ID)),
                destroyed ? DirectMessage.DESTROYED_PLACEHOLDER
                        : cipher.decryptToText(requireColumn(row.get(BODY_CIPHERTEXT), "body_ciphertext", "private message", messageId),
                                bodyAad(messageId)),
                status,
                requireColumn(row.get(CLIENT_MESSAGE_ID), "client_message_id", "私信", messageId),
                createdAt,
                SocialValues.instant(recalledAt),
                SocialValues.instant(deliveredAt),
                SocialValues.instant(readAt),
                derivedVersion);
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

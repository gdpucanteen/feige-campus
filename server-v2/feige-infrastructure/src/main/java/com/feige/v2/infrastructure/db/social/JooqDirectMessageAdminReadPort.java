package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.instant;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.DirectMessage;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/** Safe tenant-scoped projection of IM rows for an audited admin profile. */
public final class JooqDirectMessageAdminReadPort implements DirectMessageAdminReadPort {
    private static final Table<?> MESSAGE = table(name("direct_message"));
    private static final Table<?> CONVERSATION = table(name("conversation"));
    private static final Field<byte[]> ID = field(name("direct_message", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("direct_message", "tenant_id"), Long.class);
    private static final Field<byte[]> CONVERSATION_ID = field(name("direct_message", "conversation_id"), byte[].class);
    private static final Field<byte[]> SENDER_ID = field(name("direct_message", "sender_id"), byte[].class);
    private static final Field<byte[]> BODY_CIPHERTEXT = field(name("direct_message", "body_ciphertext"), byte[].class);
    private static final Field<byte[]> MEDIA_ID = field(name("direct_message", "media_id"), byte[].class);
    private static final Field<LocalDateTime> READ_AT = field(name("direct_message", "read_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RECALLED_AT = field(name("direct_message", "recalled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DESTROYED_AT = field(name("direct_message", "destroyed_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("direct_message", "created_at"), LocalDateTime.class);
    private static final Field<byte[]> CONVERSATION_JOIN_ID = field(name("conversation", "id"), byte[].class);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqDirectMessageAdminReadPort(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public List<Message> pageOf(long tenantId, PublicId conversationId, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        // 论坛审查 P2：治理读信窗口取**最新** boundedLimit 条（DESC 取样后内存反转为时间正序）。
        // 旧实现 ASC limit 200 = "最旧 200 条"——超过 200 条的会话，较新消息（通常恰是客诉争议
        // 内容）管理端永远读不到。时间正序回放保持治理端聊天阅读语义不变。
        List<Message> rows = dsl.select(ID, SENDER_ID, BODY_CIPHERTEXT, MEDIA_ID, READ_AT, RECALLED_AT, DESTROYED_AT, CREATED_AT)
                .from(MESSAGE)
                .join(CONVERSATION).on(CONVERSATION_JOIN_ID.eq(CONVERSATION_ID))
                .where(TENANT_ID.eq(tenantId))
                .and(CONVERSATION_ID.eq(bytes(conversationId)))
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(boundedLimit)
                .fetch(this::map);
        java.util.Collections.reverse(rows);
        return rows;
    }

    private Message map(Record row) {
        PublicId messageId = id(row.get(ID));
        // sender_id 列 NOT NULL；历史行理论上不会为空，映射成 null 只会让"谁发的"在管理端缺席，
        // 不能反过来让整页消息因一格归属失败而全部丢弃。
        PublicId senderId = id(row.get(SENDER_ID));
        Instant sentAt = instant(row.get(CREATED_AT));
        Instant readAt = instant(row.get(READ_AT));
        Instant destroyedAt = instant(row.get(DESTROYED_AT));
        boolean destroyed = destroyedAt != null;
        LocalDateTime recalledAt = row.get(RECALLED_AT);
        boolean recalled = recalledAt != null;

        // Destroyed rows are intentionally never decrypted and never expose media_id.
        if (destroyed) {
            return new Message(messageId, senderId, null, sentAt, readAt, "DESTROYED", false, destroyedAt);
        }
        if (recalled) {
            return new Message(messageId, senderId, DirectMessage.REVOKED_PLACEHOLDER, sentAt, readAt,
                    "REVOKED", false, null);
        }

        byte[] ciphertext = row.get(BODY_CIPHERTEXT);
        String body = ciphertext == null ? null : cipher.decryptToText(ciphertext, "social:dm:" + messageId.value() + ":body");
        boolean attachmentPresent = row.get(MEDIA_ID) != null;
        return new Message(messageId, senderId, body, sentAt, readAt, "AVAILABLE", attachmentPresent, null);
    }
}
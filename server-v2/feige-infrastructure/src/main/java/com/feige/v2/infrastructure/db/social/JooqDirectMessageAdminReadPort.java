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
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.DirectMessage;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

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
    /** 只投影附件是否存在，不把 media_id 本身物化到档案读模型。 */
    private static final Field<Boolean> ATTACHMENT_PRESENT = DSL.field(
            "case when {0} is not null then true else false end", Boolean.class, MEDIA_ID);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqDirectMessageAdminReadPort(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public java.util.Optional<Message> findById(long tenantId, PublicId messageId) {
        return dsl.select(ID, SENDER_ID, BODY_CIPHERTEXT, MEDIA_ID, READ_AT, RECALLED_AT, DESTROYED_AT, CREATED_AT)
                .from(MESSAGE)
                .join(CONVERSATION).on(CONVERSATION_JOIN_ID.eq(CONVERSATION_ID))
                .where(TENANT_ID.eq(tenantId))
                .and(CONVERSATION_JOIN_ID.eq(CONVERSATION_ID))
                .and(ID.eq(bytes(messageId)))
                .and(field(name("conversation", "tenant_id"), Long.class).eq(tenantId))
                .limit(1)
                .fetch(this::map)
                .stream().findFirst();
    }

    @Override
    public CursorPage<Message> pageOf(long tenantId, PublicId conversationId, PublicId before, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        LocalDateTime beforeAt = null;
        if (before != null) {
            beforeAt = dsl.select(CREATED_AT).from(MESSAGE)
                    .where(TENANT_ID.eq(tenantId)).and(CONVERSATION_ID.eq(bytes(conversationId)))
                    .and(ID.eq(bytes(before))).fetchOne(CREATED_AT);
            if (beforeAt == null) {
                throw ErrorCode.VALIDATION_FAILED.of("会话消息游标无效");
            }
        }
        org.jooq.Condition scope = TENANT_ID.eq(tenantId).and(CONVERSATION_ID.eq(bytes(conversationId)));
        if (beforeAt != null) {
            scope = scope.and(CREATED_AT.lt(beforeAt)
                    .or(CREATED_AT.eq(beforeAt).and(ID.lt(bytes(before)))));
        }
        List<? extends Record> rows = dsl.select(ID, SENDER_ID, BODY_CIPHERTEXT, MEDIA_ID, READ_AT, RECALLED_AT, DESTROYED_AT, CREATED_AT)
                .from(MESSAGE)
                .join(CONVERSATION).on(CONVERSATION_JOIN_ID.eq(CONVERSATION_ID))
                .where(scope)
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(boundedLimit + 1)
                .fetch();
        boolean hasMore = rows.size() > boundedLimit;
        List<Message> page = rows.subList(0, Math.min(rows.size(), boundedLimit)).stream().map(this::map)
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        String nextCursor = hasMore ? page.get(page.size() - 1).id().value() : null;
        java.util.Collections.reverse(page);
        return new CursorPage<>(page, nextCursor, hasMore);
    }

    @Override
    public CursorPage<Message> pageOfOrder(long tenantId, PublicId orderId, PublicId conversationId,
                                           PublicId before, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        Table<?> attribution = table(name("secondhand_order_message_link"));
        Field<Long> attributionTenant = field(name("secondhand_order_message_link", "tenant_id"), Long.class);
        Field<byte[]> attributionOrder = field(name("secondhand_order_message_link", "order_id"), byte[].class);
        Field<byte[]> attributionMessage = field(name("secondhand_order_message_link", "message_id"), byte[].class);
        org.jooq.Condition scope = TENANT_ID.eq(tenantId)
                .and(CONVERSATION_ID.eq(bytes(conversationId)))
                .and(attributionTenant.eq(tenantId))
                .and(attributionOrder.eq(bytes(orderId)));
        LocalDateTime beforeAt = null;
        if (before != null) {
            beforeAt = dsl.select(CREATED_AT).from(MESSAGE).join(attribution)
                    .on(attributionTenant.eq(TENANT_ID).and(attributionMessage.eq(ID)))
                    .where(scope).and(ID.eq(bytes(before))).fetchOne(CREATED_AT);
            if (beforeAt == null) {
                throw ErrorCode.VALIDATION_FAILED.of("订单沟通消息游标无效");
            }
        }
        if (beforeAt != null) {
            scope = scope.and(CREATED_AT.lt(beforeAt)
                    .or(CREATED_AT.eq(beforeAt).and(ID.lt(bytes(before)))));
        }
        List<? extends Record> rows = dsl.select(ID, SENDER_ID, BODY_CIPHERTEXT, MEDIA_ID, READ_AT,
                        RECALLED_AT, DESTROYED_AT, CREATED_AT)
                .from(MESSAGE).join(CONVERSATION).on(CONVERSATION_JOIN_ID.eq(CONVERSATION_ID))
                .join(attribution).on(attributionTenant.eq(TENANT_ID).and(attributionMessage.eq(ID)))
                .where(scope)
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(boundedLimit + 1)
                .fetch();
        boolean hasMore = rows.size() > boundedLimit;
        List<Message> page = rows.subList(0, Math.min(rows.size(), boundedLimit)).stream().map(this::map)
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        String nextCursor = hasMore ? page.get(page.size() - 1).id().value() : null;
        java.util.Collections.reverse(page);
        return new CursorPage<>(page, nextCursor, hasMore);
    }

    @Override
    public List<Metadata> metadataPageOf(long tenantId, PublicId conversationId, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        List<Metadata> rows = dsl.select(ID, ATTACHMENT_PRESENT, READ_AT, RECALLED_AT, DESTROYED_AT, CREATED_AT)
                .from(MESSAGE)
                .join(CONVERSATION).on(CONVERSATION_JOIN_ID.eq(CONVERSATION_ID))
                .where(TENANT_ID.eq(tenantId))
                .and(CONVERSATION_ID.eq(bytes(conversationId)))
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(boundedLimit)
                .fetch(this::mapMetadata);
        java.util.Collections.reverse(rows);
        return rows;
    }

    private Metadata mapMetadata(Record row) {
        Instant destroyedAt = instant(row.get(DESTROYED_AT));
        String state = destroyedAt != null ? "DESTROYED"
                : row.get(RECALLED_AT) != null ? "REVOKED" : "AVAILABLE";
        boolean attachmentPresent = !"DESTROYED".equals(state) && !"REVOKED".equals(state)
                && Boolean.TRUE.equals(row.get(ATTACHMENT_PRESENT));
        return new Metadata(id(row.get(ID)), instant(row.get(CREATED_AT)), instant(row.get(READ_AT)),
                state, attachmentPresent, destroyedAt);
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

package com.feige.v2.infrastructure.db.social;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import static java.time.ZoneOffset.UTC;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ImRetentionPort;
import org.jooq.DSLContext;
import org.jooq.Field;

/**
 * IM 保留期销毁的 jOOQ 实现：扫描 {@code direct_message} 中 {@code created_at} 过期且
 * {@code destroyed_at IS NULL} 的消息，清空正文与附件并写 {@code secondhand_im_destroy_audit}。
 *
 * <p>清空与审计在<b>同一事务</b>：只清空不落审计，"销毁是否发生过、何时发生"就只剩日志可查；
 * 只落审计不清空，则是假销毁。两个半成品都比完整事实危险。
 *
 * <p>扫描键用 {@code idx_message_destroy_scan(created_at)}（V41），不走主键全表；
 * 唯一键 {@code uk_destroy_message(message_id)} 保证任务重试不会写双份审计。
 */
public final class JooqImRetentionPort implements ImRetentionPort {

    private static final Field<Long> MESSAGE_TENANT =
            field(name("direct_message", "tenant_id"), Long.class);
    private static final Field<byte[]> MESSAGE_ID = field(name("direct_message", "id"), byte[].class);
    private static final Field<byte[]> MESSAGE_CONVERSATION =
            field(name("direct_message", "conversation_id"), byte[].class);
    private static final Field<byte[]> MESSAGE_BODY =
            field(name("direct_message", "body_ciphertext"), byte[].class);
    /** 明文检索副本（会话内 LIKE 用，V-04）：销毁必须与密文正文同事务清空，承诺才是"不可逆"。 */
    private static final Field<String> MESSAGE_BODY_SEARCH =
            field(name("direct_message", "body_search"), String.class);
    private static final Field<byte[]> MESSAGE_MEDIA = field(name("direct_message", "media_id"), byte[].class);
    private static final Field<LocalDateTime> MESSAGE_DESTROYED_AT =
            field(name("direct_message", "destroyed_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> MESSAGE_CREATED_AT =
            field(name("direct_message", "created_at"), LocalDateTime.class);

    private static final Field<byte[]> AUDIT_ID =
            field(name("secondhand_im_destroy_audit", "id"), byte[].class);
    private static final Field<Long> AUDIT_TENANT =
            field(name("secondhand_im_destroy_audit", "tenant_id"), Long.class);
    private static final Field<byte[]> AUDIT_CONVERSATION =
            field(name("secondhand_im_destroy_audit", "conversation_id"), byte[].class);
    private static final Field<byte[]> AUDIT_MESSAGE =
            field(name("secondhand_im_destroy_audit", "message_id"), byte[].class);
    private static final Field<byte[]> AUDIT_LISTING =
            field(name("secondhand_im_destroy_audit", "listing_id"), byte[].class);
    private static final Field<LocalDateTime> AUDIT_DESTROYED_AT =
            field(name("secondhand_im_destroy_audit", "destroyed_at"), LocalDateTime.class);
    private static final Field<String> AUDIT_BATCH =
            field(name("secondhand_im_destroy_audit", "batch_no"), String.class);

    private final DSLContext dsl;

    public JooqImRetentionPort(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<Long> tenantsWithExpired(Instant now) {
        return dsl.selectDistinct(MESSAGE_TENANT)
                .from(table(name("direct_message")))
                .where(MESSAGE_CREATED_AT.lt(utc(now)))
                .and(MESSAGE_DESTROYED_AT.isNull())
                .fetch(row -> row.get(MESSAGE_TENANT));
    }

    @Override
    public RetentionBatch findExpiredBatch(long tenantId, Instant cutoff, int limit) {
        List<ExpiredMessage> expired = dsl
                .select(MESSAGE_ID, MESSAGE_CONVERSATION,
                        field(name("conversation", "listing_id"), byte[].class).as("listing_id"))
                .from(table(name("direct_message")))
                .leftJoin(table(name("conversation")))
                .on(field(name("conversation", "id")).eq(MESSAGE_CONVERSATION))
                .where(MESSAGE_TENANT.eq(tenantId))
                .and(MESSAGE_CREATED_AT.lt(utc(cutoff)))
                .and(MESSAGE_DESTROYED_AT.isNull())
                .orderBy(MESSAGE_CREATED_AT)
                .limit(limit)
                .fetch(row -> {
                    byte[] messageId = row.get(MESSAGE_ID);
                    byte[] conversationId = row.get(MESSAGE_CONVERSATION);
                    byte[] listingId = row.get("listing_id", byte[].class);
                    return new ExpiredMessage(PublicId.of(UuidBytes.fromBytes(messageId)),
                            PublicId.of(UuidBytes.fromBytes(conversationId)),
                            listingId == null ? null : PublicId.of(UuidBytes.fromBytes(listingId)));
                });
        return new RetentionBatch(tenantId, expired);
    }

    @Override
    public int destroyBatch(RetentionBatch batch, Instant destroyedAt, String batchNo) {
        Objects.requireNonNull(batch, "batch");
        if (batch.isEmpty()) {
            return 0;
        }
        LocalDateTime at = LocalDateTime.ofInstant(destroyedAt, UTC);
        List<byte[]> messageKeyBytes = batch.messages().stream()
                .map(message -> UuidBytes.toBytes(message.messageId().uuid()))
                .toList();
        dsl.transaction(configuration -> {
            DSLContext tx = configuration.dsl();
            tx.update(table(name("direct_message")))
                    .set(MESSAGE_BODY, (byte[]) null)
                    .set(MESSAGE_BODY_SEARCH, (String) null)
                    .set(MESSAGE_MEDIA, (byte[]) null)
                    .set(MESSAGE_DESTROYED_AT, at)
                    .where(MESSAGE_ID.in(messageKeyBytes))
                    .and(MESSAGE_DESTROYED_AT.isNull())
                    .execute();
            for (ExpiredMessage message : batch.messages()) {
                tx.insertInto(table(name("secondhand_im_destroy_audit")))
                        .set(AUDIT_ID, UuidBytes.toBytes(PublicId.random().uuid()))
                        .set(AUDIT_TENANT, batch.tenantId())
                        .set(AUDIT_CONVERSATION, UuidBytes.toBytes(message.conversationId().uuid()))
                        .set(AUDIT_MESSAGE, UuidBytes.toBytes(message.messageId().uuid()))
                        .set(AUDIT_LISTING, message.listingId() == null
                                ? null : UuidBytes.toBytes(message.listingId().uuid()))
                        .set(AUDIT_DESTROYED_AT, at)
                        .set(AUDIT_BATCH, batchNo)
                        .onConflictDoNothing()
                        .execute();
            }
        });
        return batch.messages().size();
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, UTC);
    }
}

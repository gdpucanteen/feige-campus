package com.feige.v2.infrastructure.db.social;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import static java.time.ZoneOffset.UTC;

import java.time.Instant;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ImRetentionPort;
import org.jooq.DSLContext;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.impl.DSL;

/**
 * IM 保留期销毁的 jOOQ 实现：扫描 {@code direct_message} 中 {@code created_at} 过期且
 * {@code destroyed_at IS NULL} 的消息，清空正文与附件关联并写 {@code secondhand_im_destroy_audit}。
 * 对象存储中的附件字节尚未由本端口销毁，不能把关联清空视为实体删除。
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
    private static final Field<byte[]> RETIRE_MESSAGE =
            field(name("im_attachment_retirement", "message_id"), byte[].class);
    private static final Field<Long> RETIRE_TENANT =
            field(name("im_attachment_retirement", "tenant_id"), Long.class);
    private static final Field<byte[]> RETIRE_MEDIA =
            field(name("im_attachment_retirement", "media_id"), byte[].class);
    private static final Field<LocalDateTime> RETIRE_CREATED =
            field(name("im_attachment_retirement", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RETIRE_COMPLETED =
            field(name("im_attachment_retirement", "completed_at"), LocalDateTime.class);
    private static final Field<byte[]> RETIRE_LEASE_TOKEN =
            field(name("im_attachment_retirement", "lease_token"), byte[].class);
    private static final Field<LocalDateTime> RETIRE_LEASE_UNTIL =
            field(name("im_attachment_retirement", "lease_until"), LocalDateTime.class);
    private static final Field<Integer> RETIRE_ATTEMPTS =
            field(name("im_attachment_retirement", "attempts"), Integer.class);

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
    public RetentionBatch findExpiredBatch(long tenantId, Scope scope, Instant cutoff, Instant now, int limit) {
        List<ExpiredMessage> expired = dsl
                .select(MESSAGE_ID, MESSAGE_CONVERSATION,
                        field(name("conversation", "listing_id"), byte[].class).as("listing_id"))
                .from(table(name("direct_message")))
                .join(table(name("conversation")))
                .on(field(name("conversation", "id")).eq(MESSAGE_CONVERSATION))
                .where(MESSAGE_TENANT.eq(tenantId))
                .and(field(name("conversation", "tenant_id"), Long.class).eq(tenantId))
                .and(scope == Scope.SECONDHAND
                        ? field(name("conversation", "listing_id"), byte[].class).isNotNull()
                        : field(name("conversation", "listing_id"), byte[].class).isNull())
                .and(scope == Scope.SECONDHAND ? noOpenArbitration(tenantId, now) : DSL.trueCondition())
                .and(scope == Scope.FORUM ? noOpenHistoricalArbitration(tenantId, now) : DSL.trueCondition())
                .and(noActiveEvidenceHold(tenantId, false))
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
        List<byte[]> requestedIds = batch.messages().stream()
                .map(message -> UuidBytes.toBytes(message.messageId().uuid())).toList();
        return dsl.transactionResult(configuration -> {
            DSLContext tx = configuration.dsl();
            var listingId = field(name("conversation", "listing_id"), byte[].class);
            List<byte[]> listingIds = batch.messages().stream().map(ExpiredMessage::listingId)
                    .filter(Objects::nonNull).distinct()
                    .map(id -> UuidBytes.toBytes(id.uuid())).toList();
            List<byte[]> conversationIds = batch.messages().stream()
                    .map(message -> UuidBytes.toBytes(message.conversationId().uuid())).toList();
            var orderId = field(name("secondhand_order", "id"), byte[].class);
            var orderListing = field(name("secondhand_order", "listing_id"), byte[].class);
            var orderState = field(name("secondhand_order", "order_state"), String.class);
            var paymentState = field(name("secondhand_order", "payment_state"), String.class);
            var legacyListing = field(name("conversation_listing_link", "listing_id"), byte[].class);
            var legacyConversation = field(name("conversation_listing_link", "conversation_id"), byte[].class);
            if (!conversationIds.isEmpty()) {
                var listing = table(name("secondhand_listing"));
                var lockListingId = field(name("secondhand_listing", "id"), byte[].class);
                var listingTenant = field(name("secondhand_listing", "tenant_id"), Long.class);
                var listingDeleted = field(name("secondhand_listing", "deleted_at"));
                tx.select(lockListingId).from(listing)
                        .where(listingTenant.eq(batch.tenantId()))
                        .and(listingDeleted.isNull())
                        .and(lockListingId.in(listingIds).or(lockListingId.in(DSL.select(legacyListing)
                                .from(table(name("conversation_listing_link")))
                                .where(field(name("conversation_listing_link", "tenant_id"), Long.class)
                                        .eq(batch.tenantId()))
                                .and(legacyConversation.in(conversationIds)))))
                        .orderBy(lockListingId).forUpdate().fetch();
            }
            var lockedOrders = tx.select(orderId, orderState, paymentState).from(table(name("secondhand_order")))
                    .where(field(name("secondhand_order", "tenant_id"), Long.class).eq(batch.tenantId()))
                    .and(orderListing.in(listingIds).or(orderListing.in(DSL.select(legacyListing)
                            .from(table(name("conversation_listing_link")))
                            .where(field(name("conversation_listing_link", "tenant_id"), Long.class)
                                    .eq(batch.tenantId()))
                            .and(legacyConversation.in(conversationIds)))))
                    .orderBy(orderId).forUpdate().fetch();
            // Consume this locking read: it sees orders committed while this transaction waited for the
            // listing lock. The correlated NOT EXISTS projection below can use an older consistent-read
            // snapshot under REPEATABLE READ, so relying on that projection alone could destroy active messages.
            if (lockedOrders.stream().anyMatch(row -> java.util.Set.of("CREATED", "RESERVED", "PAID", "SHIPPED")
                    .contains(row.get(orderState)) || "REFUND_REQUESTED".equals(row.get(paymentState)))) {
                return 0;
            }
            record Eligible(ExpiredMessage message, byte[] mediaId) {}
            List<Eligible> eligible = tx.select(MESSAGE_ID, MESSAGE_CONVERSATION, listingId, MESSAGE_MEDIA)
                    .from(table(name("direct_message")))
                    .join(table(name("conversation")))
                    .on(field(name("conversation", "id")).eq(MESSAGE_CONVERSATION))
                    .where(MESSAGE_ID.in(requestedIds))
                    .and(MESSAGE_TENANT.eq(batch.tenantId()))
                    .and(field(name("conversation", "tenant_id"), Long.class).eq(batch.tenantId()))
                    .and(MESSAGE_DESTROYED_AT.isNull())
                    .and(noOpenArbitration(batch.tenantId(), destroyedAt))
                    .and(noOpenHistoricalArbitration(batch.tenantId(), destroyedAt))
                    .and(noActiveEvidenceHold(batch.tenantId(), true))
                    .forUpdate()
                    .fetch(row -> new Eligible(new ExpiredMessage(
                            PublicId.of(UuidBytes.fromBytes(row.get(MESSAGE_ID))),
                            PublicId.of(UuidBytes.fromBytes(row.get(MESSAGE_CONVERSATION))),
                            row.get(listingId) == null ? null : PublicId.of(UuidBytes.fromBytes(row.get(listingId)))),
                            row.get(MESSAGE_MEDIA)));
            if (eligible.isEmpty()) return 0;
            List<byte[]> eligibleIds = eligible.stream()
                    .map(item -> UuidBytes.toBytes(item.message().messageId().uuid())).toList();
            int affected = tx.update(table(name("direct_message")))
                    .set(MESSAGE_BODY, new byte[0]) // LONGBLOB NOT NULL；零长度保留表约束但不保留密文。
                    .set(MESSAGE_MEDIA, (byte[]) null)
                    .set(MESSAGE_DESTROYED_AT, at)
                    .where(MESSAGE_ID.in(eligibleIds))
                    .and(MESSAGE_TENANT.eq(batch.tenantId()))
                    .and(MESSAGE_DESTROYED_AT.isNull())
                    .execute();
            if (affected != eligible.size()) throw new IllegalStateException("IM 销毁批次影响行数不一致");
            for (Eligible item : eligible) {
                ExpiredMessage message = item.message();
                if (item.mediaId() != null) {
                    tx.insertInto(table(name("im_attachment_retirement")))
                            .set(RETIRE_MESSAGE, UuidBytes.toBytes(message.messageId().uuid()))
                            .set(RETIRE_TENANT, batch.tenantId())
                            .set(RETIRE_MEDIA, item.mediaId())
                            .set(RETIRE_CREATED, at)
                            .execute();
                }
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
            return affected;
        });
    }

    @Override
    public List<AttachmentRetirement> claimAttachmentRetirements(Instant now, Duration lease, int limit) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(lease, "lease");
        if (lease.isZero() || lease.isNegative() || limit < 1) throw new IllegalArgumentException("invalid retirement lease");
        List<AttachmentRetirement> claimed = new ArrayList<>();
        var candidates = dsl.select(RETIRE_MESSAGE, RETIRE_TENANT, RETIRE_MEDIA, RETIRE_ATTEMPTS)
                .from(table(name("im_attachment_retirement")))
                .where(RETIRE_COMPLETED.isNull())
                .and(RETIRE_LEASE_UNTIL.isNull().or(RETIRE_LEASE_UNTIL.le(utc(now))))
                .orderBy(RETIRE_CREATED.asc())
                .limit(limit)
                .fetch();
        for (var row : candidates) {
            byte[] messageId = row.get(RETIRE_MESSAGE);
            PublicId token = PublicId.random();
            int affected = dsl.update(table(name("im_attachment_retirement")))
                    .set(RETIRE_LEASE_TOKEN, UuidBytes.toBytes(token.uuid()))
                    .set(RETIRE_LEASE_UNTIL, utc(now.plus(lease)))
                    .set(RETIRE_ATTEMPTS, RETIRE_ATTEMPTS.add(1))
                    .where(RETIRE_MESSAGE.eq(messageId))
                    .and(RETIRE_COMPLETED.isNull())
                    .and(RETIRE_LEASE_UNTIL.isNull().or(RETIRE_LEASE_UNTIL.le(utc(now))))
                    .execute();
            if (affected == 1) {
                claimed.add(new AttachmentRetirement(PublicId.of(UuidBytes.fromBytes(messageId)),
                        row.get(RETIRE_TENANT), PublicId.of(UuidBytes.fromBytes(row.get(RETIRE_MEDIA))), token,
                        row.get(RETIRE_ATTEMPTS) + 1));
            }
        }
        return claimed;
    }

    @Override
    public boolean completeAttachmentRetirement(PublicId messageId, PublicId token, Instant now) {
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(now, "now");
        return dsl.update(table(name("im_attachment_retirement")))
                .set(RETIRE_COMPLETED, utc(now))
                .set(RETIRE_LEASE_TOKEN, (byte[]) null)
                .set(RETIRE_LEASE_UNTIL, (LocalDateTime) null)
                .where(RETIRE_MESSAGE.eq(UuidBytes.toBytes(messageId.uuid())))
                .and(RETIRE_LEASE_TOKEN.eq(UuidBytes.toBytes(token.uuid())))
                .and(RETIRE_LEASE_UNTIL.gt(utc(now)))
                .and(RETIRE_COMPLETED.isNull())
                .execute() == 1;
    }

    @Override
    public boolean deferAttachmentRetirement(PublicId messageId, PublicId token, Instant now, Duration delay) {
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(delay, "delay");
        if (delay.isZero() || delay.isNegative()) throw new IllegalArgumentException("positive retry delay required");
        return dsl.update(table(name("im_attachment_retirement")))
                .set(RETIRE_LEASE_TOKEN, (byte[]) null)
                .set(RETIRE_LEASE_UNTIL, utc(now.plus(delay)))
                .where(RETIRE_MESSAGE.eq(UuidBytes.toBytes(messageId.uuid())))
                .and(RETIRE_LEASE_TOKEN.eq(UuidBytes.toBytes(token.uuid())))
                .and(RETIRE_LEASE_UNTIL.gt(utc(now)))
                .and(RETIRE_COMPLETED.isNull())
                .execute() == 1;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, UTC);
    }

    private static Condition orderParticipantsMatch(String orderAlias) {
        var buyer = field(name(orderAlias, "buyer_id"), byte[].class);
        var seller = field(name(orderAlias, "seller_id"), byte[].class);
        var first = field(name("conversation", "participant_a"), byte[].class);
        var second = field(name("conversation", "participant_b"), byte[].class);
        return buyer.eq(first).and(seller.eq(second))
                .or(buyer.eq(second).and(seller.eq(first)));
    }

    private static Condition noActiveEvidenceHold(long tenantId, boolean lockingRead) {
        var order = table(name("secondhand_order")).as("evidence_order");
        var hold = table(name("secondhand_order_image_hold")).as("evidence_hold");
        var history = table(name("conversation_listing_link")).as("evidence_history");
        var attribution = table(name("secondhand_order_message_link")).as("evidence_attribution");
        var orderId = field(name("evidence_order", "id"), byte[].class);
        var orderTenant = field(name("evidence_order", "tenant_id"), Long.class);
        var orderedListing = field(name("evidence_order", "listing_id"), byte[].class);
        var conversationId = field(name("conversation", "id"), byte[].class);
        var currentListing = field(name("conversation", "listing_id"), byte[].class);

        // V207 mixed threads have no current listing. Keep their evidence only through the historical mapping.
        var historicalListing = DSL.exists(DSL.selectOne().from(history)
                .where(field(name("evidence_history", "tenant_id"), Long.class).eq(orderTenant))
                .and(field(name("evidence_history", "conversation_id"), byte[].class).eq(conversationId))
                .and(field(name("evidence_history", "listing_id"), byte[].class).eq(orderedListing)));
        var belongsToAnotherOrder = DSL.exists(DSL.selectOne().from(attribution)
                .where(field(name("evidence_attribution", "tenant_id"), Long.class).eq(orderTenant))
                .and(field(name("evidence_attribution", "message_id"), byte[].class).eq(MESSAGE_ID))
                .and(field(name("evidence_attribution", "order_id"), byte[].class).ne(orderId)));
        var protectedOrder = DSL.selectOne().from(order).join(hold)
                .on(field(name("evidence_hold", "tenant_id"), Long.class).eq(orderTenant))
                .and(field(name("evidence_hold", "order_id"), byte[].class).eq(orderId))
                .where(orderTenant.eq(tenantId))
                .and(orderParticipantsMatch("evidence_order"))
                .and(orderedListing.eq(currentListing).or(currentListing.isNull().and(historicalListing)))
                .and(belongsToAnotherOrder.not());

        // FOR UPDATE in the outer query does not make a nested query a MySQL current read.
        // Re-read V271 after acquiring the same order lock as the hold writer, including under REPEATABLE READ.
        return DSL.notExists(lockingRead ? protectedOrder.forShare() : protectedOrder);
    }

    private static Condition noOpenArbitration(long tenantId, Instant now) {
        var order = table(name("secondhand_order")).as("hold_order");
        var arbitration = table(name("secondhand_order_arbitration")).as("hold_case");
        var payout = table(name("secondhand_payout_hold")).as("hold_payout");
        var orderId = field(name("hold_order", "id"), byte[].class);
        var orderListing = field(name("hold_order", "listing_id"), byte[].class);
        var orderTenant = field(name("hold_order", "tenant_id"), Long.class);
        var orderState = field(name("hold_order", "order_state"), String.class);
        var paymentState = field(name("hold_order", "payment_state"), String.class);
        var caseOrder = field(name("hold_case", "order_id"), byte[].class);
        var caseTenant = field(name("hold_case", "tenant_id"), Long.class);
        var open = field(name("hold_case", "has_open_case"), Boolean.class);
        var unexecuted = field(name("hold_case", "has_unexecuted_case"), Boolean.class);
        var payoutOrder = field(name("hold_payout", "order_id"), byte[].class);
        var payoutTenant = field(name("hold_payout", "tenant_id"), Long.class);
        var holdUntil = field(name("hold_payout", "hold_until"), LocalDateTime.class);
        var document = field(name("hold_case", "arbitrations_ciphertext"), byte[].class);
        var storedHash = field(name("hold_case", "open_case_document_sha256"), byte[].class);
        var actualHash = field("unhex(sha2({0},256))", byte[].class, document);
        return DSL.notExists(DSL.selectOne().from(order).leftJoin(arbitration)
                .on(caseOrder.eq(orderId).and(caseTenant.eq(orderTenant)))
                .leftJoin(payout).on(payoutOrder.eq(orderId).and(payoutTenant.eq(orderTenant)))
                .where(orderTenant.eq(tenantId))
                .and(orderListing.eq(field(name("conversation", "listing_id"), byte[].class)))
                .and(orderParticipantsMatch("hold_order"))
                .and(orderState.in("CREATED", "RESERVED", "PAID", "SHIPPED")
                        .or(paymentState.eq("REFUND_REQUESTED"))
                        .or(holdUntil.gt(utc(now))).or(caseOrder.isNotNull().and(
                        open.isTrue().or(open.isNull()).or(unexecuted.isTrue()).or(unexecuted.isNull())
                                .or(storedHash.isNull()).or(storedHash.ne(actualHash))))));
    }

    private static Condition noOpenHistoricalArbitration(long tenantId, Instant now) {
        var link = table(name("conversation_listing_link")).as("historical_link");
        var order = table(name("secondhand_order")).as("historical_order");
        var arbitration = table(name("secondhand_order_arbitration")).as("historical_case");
        var payout = table(name("secondhand_payout_hold")).as("historical_payout");
        var linkConversation = field(name("historical_link", "conversation_id"), byte[].class);
        var linkListing = field(name("historical_link", "listing_id"), byte[].class);
        var linkTenant = field(name("historical_link", "tenant_id"), Long.class);
        var orderId = field(name("historical_order", "id"), byte[].class);
        var orderListing = field(name("historical_order", "listing_id"), byte[].class);
        var orderTenant = field(name("historical_order", "tenant_id"), Long.class);
        var orderState = field(name("historical_order", "order_state"), String.class);
        var paymentState = field(name("historical_order", "payment_state"), String.class);
        var caseOrder = field(name("historical_case", "order_id"), byte[].class);
        var caseTenant = field(name("historical_case", "tenant_id"), Long.class);
        var open = field(name("historical_case", "has_open_case"), Boolean.class);
        var unexecuted = field(name("historical_case", "has_unexecuted_case"), Boolean.class);
        var payoutOrder = field(name("historical_payout", "order_id"), byte[].class);
        var payoutTenant = field(name("historical_payout", "tenant_id"), Long.class);
        var holdUntil = field(name("historical_payout", "hold_until"), LocalDateTime.class);
        var document = field(name("historical_case", "arbitrations_ciphertext"), byte[].class);
        var storedHash = field(name("historical_case", "open_case_document_sha256"), byte[].class);
        var actualHash = field("unhex(sha2({0},256))", byte[].class, document);
        return DSL.notExists(DSL.selectOne().from(link).join(order)
                .on(orderListing.eq(linkListing).and(orderTenant.eq(linkTenant)))
                .leftJoin(arbitration).on(caseOrder.eq(orderId).and(caseTenant.eq(orderTenant)))
                .leftJoin(payout).on(payoutOrder.eq(orderId).and(payoutTenant.eq(orderTenant)))
                .where(linkTenant.eq(tenantId))
                .and(linkConversation.eq(field(name("conversation", "id"), byte[].class)))
                .and(orderParticipantsMatch("historical_order"))
                .and(orderState.in("CREATED", "RESERVED", "PAID", "SHIPPED")
                        .or(paymentState.eq("REFUND_REQUESTED"))
                        .or(holdUntil.gt(utc(now))).or(caseOrder.isNotNull().and(
                        open.isTrue().or(open.isNull()).or(unexecuted.isTrue()).or(unexecuted.isNull())
                                .or(storedHash.isNull()).or(storedHash.ne(actualHash))))));
    }
}

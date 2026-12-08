package com.feige.v2.infrastructure.db.social;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.commerce.port.SecondhandOrderConversationLinkPort;
import com.feige.v2.social.port.ConversationListingLinkPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;

/**
 * {@code conversation.listing_id}（V41）的绑定网关：V41 起二手闲置的商品咨询会话在该列登记
 * 商品归属。租户谓词进 WHERE——跨校会话改不到，也不泄露绑定存在性。
 */
public final class JooqConversationListingLinkPort implements ConversationListingLinkPort,
        SecondhandOrderConversationLinkPort {

    private static final Field<Long> TENANT_ID = field(name("conversation", "tenant_id"), Long.class);
    private static final Field<byte[]> CONVERSATION_ID =
            field(name("conversation", "id"), byte[].class);
    private static final Field<byte[]> LISTING_ID =
            field(name("conversation", "listing_id"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_A = field(name("conversation", "participant_a"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_B = field(name("conversation", "participant_b"), byte[].class);
    private static final Field<Long> LISTING_TENANT_ID =
            field(name("secondhand_listing", "tenant_id"), Long.class);
    private static final Field<byte[]> LISTING_PK =
            field(name("secondhand_listing", "id"), byte[].class);
    private static final Field<byte[]> LISTING_SELLER = field(name("secondhand_listing", "seller_id"), byte[].class);
    private static final Field<java.time.LocalDateTime> LISTING_DELETED_AT =
            field(name("secondhand_listing", "deleted_at"), java.time.LocalDateTime.class);

    private final DSLContext dsl;

    public JooqConversationListingLinkPort(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean bind(long tenantId, PublicId conversationId, PublicId listingId) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(listingId, "listingId");
        lockListingScope(tenantId, listingId);
        byte[] conversationKey = UuidBytes.toBytes(conversationId.uuid());
        byte[] listingKey = UuidBytes.toBytes(listingId.uuid());

        boolean conversationExists = dsl.fetchExists(dsl.selectOne()
                .from(table(name("conversation")))
                .where(CONVERSATION_ID.eq(conversationKey))
                .and(TENANT_ID.eq(tenantId))
                .and(LISTING_ID.eq(listingKey)));
        if (!conversationExists) {
            throw com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND
                    .of("商品咨询会话不存在或商品范围不匹配: " + conversationId);
        }

        boolean listingExists = dsl.fetchExists(dsl.selectOne()
                .from(table(name("secondhand_listing")))
                .where(LISTING_PK.eq(listingKey))
                .and(LISTING_TENANT_ID.eq(tenantId))
                .and(LISTING_DELETED_AT.isNull()));
        if (!listingExists) {
            throw com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND
                    .of("商品不存在或不属于当前租户: " + listingId);
        }

        int inserted = dsl.insertInto(table(name("conversation_listing_link")))
                .set(field(name("tenant_id"), Long.class), tenantId)
                .set(field(name("conversation_id"), byte[].class), conversationKey)
                .set(field(name("listing_id"), byte[].class), listingKey)
                .set(field(name("created_at"), java.time.LocalDateTime.class),
                        java.time.LocalDateTime.now(java.time.Clock.systemUTC()))
                .onDuplicateKeyIgnore()
                .execute();

        // The exact-scope relationship is idempotent. Calling this on both create and reopen
        // covers orders placed before the first product conversation existed.
        bindMatchingOrders(tenantId, conversationId);

        return inserted > 0;
    }

    @Override
    public void lockListingScope(long tenantId, PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        byte[] key = UuidBytes.toBytes(listingId.uuid());
        byte[] locked = dsl.select(LISTING_PK).from(table(name("secondhand_listing")))
                .where(LISTING_PK.eq(key)).and(LISTING_TENANT_ID.eq(tenantId)).and(LISTING_DELETED_AT.isNull())
                .forUpdate().fetchOne(LISTING_PK);
        if (locked == null) {
            throw com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND
                    .of("商品不存在或不属于当前租户: " + listingId);
        }
    }

    @Override
    public boolean isListingSeller(long tenantId, PublicId listingId, PublicId actorId) {
        return dsl.fetchExists(dsl.selectOne().from(table(name("secondhand_listing")))
                .where(LISTING_TENANT_ID.eq(tenantId))
                .and(LISTING_PK.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(LISTING_SELLER.eq(UuidBytes.toBytes(actorId.uuid()))));
    }

    @Override
    public void bindMatchingOrders(long tenantId, PublicId conversationId) {
        Objects.requireNonNull(conversationId, "conversationId");
        var conversation = table(name("conversation"));
        var order = table(name("secondhand_order"));
        Field<byte[]> conversationIdField = field(name("conversation", "id"), byte[].class);
        Field<Long> conversationTenant = field(name("conversation", "tenant_id"), Long.class);
        Field<Long> orderTenant = field(name("secondhand_order", "tenant_id"), Long.class);
        Field<byte[]> orderListing = field(name("secondhand_order", "listing_id"), byte[].class);
        Field<byte[]> orderId = field(name("secondhand_order", "id"), byte[].class);
        Field<byte[]> conversationListing = field(name("conversation", "listing_id"), byte[].class);
        Field<byte[]> conversationA = field(name("conversation", "participant_a"), byte[].class);
        Field<byte[]> conversationB = field(name("conversation", "participant_b"), byte[].class);
        Field<byte[]> orderBuyer = field(name("secondhand_order", "buyer_id"), byte[].class);
        Field<byte[]> orderSeller = field(name("secondhand_order", "seller_id"), byte[].class);
        byte[] listingKey = conversationListingId(tenantId, conversationId);
        if (listingKey == null) return;
        lockListingScope(tenantId, PublicId.of(UuidBytes.fromBytes(listingKey)));
        var matchingOrders = dsl.select(orderId).from(order).join(conversation)
                .on(conversationTenant.eq(orderTenant).and(conversationListing.eq(orderListing))
                        .and(conversationA.eq(orderBuyer).and(conversationB.eq(orderSeller))
                                .or(conversationA.eq(orderSeller).and(conversationB.eq(orderBuyer)))))
                .where(conversationTenant.eq(tenantId))
                .and(conversationIdField.eq(UuidBytes.toBytes(conversationId.uuid())))
                .and(orderListing.eq(listingKey))
                .and(conversationListing.isNotNull()).forUpdate().fetch(orderId);
        for (byte[] matchingOrderId : matchingOrders) {
            insertOrderLink(tenantId, matchingOrderId, conversationId, listingKey);
        }
    }

    @Override
    public void bindOrderToExistingConversation(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        var order = table(name("secondhand_order"));
        var conversation = table(name("conversation"));
        Field<Long> orderTenant = field(name("secondhand_order", "tenant_id"), Long.class);
        Field<byte[]> orderKey = field(name("secondhand_order", "id"), byte[].class);
        Field<byte[]> orderListing = field(name("secondhand_order", "listing_id"), byte[].class);
        Field<byte[]> buyer = field(name("secondhand_order", "buyer_id"), byte[].class);
        Field<byte[]> seller = field(name("secondhand_order", "seller_id"), byte[].class);
        Field<Long> conversationTenant = field(name("conversation", "tenant_id"), Long.class);
        Field<byte[]> conversationKey = field(name("conversation", "id"), byte[].class);
        Field<byte[]> conversationListing = field(name("conversation", "listing_id"), byte[].class);
        Field<byte[]> participantA = field(name("conversation", "participant_a"), byte[].class);
        Field<byte[]> participantB = field(name("conversation", "participant_b"), byte[].class);
        byte[] listingKey = dsl.select(orderListing).from(order)
                .where(orderTenant.eq(tenantId)).and(orderKey.eq(UuidBytes.toBytes(orderId.uuid())))
                .fetchOne(orderListing);
        if (listingKey == null) return;
        PublicId listingId = PublicId.of(UuidBytes.fromBytes(listingKey));
        lockListingScope(tenantId, listingId);
        Record match = dsl.select(conversationKey, conversationListing).from(order).join(conversation)
                .on(conversationTenant.eq(orderTenant).and(conversationListing.eq(orderListing))
                        .and(participantA.eq(buyer).and(participantB.eq(seller))
                                .or(participantA.eq(seller).and(participantB.eq(buyer)))))
                .where(orderTenant.eq(tenantId)).and(orderKey.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(conversationListing.isNotNull()).forUpdate().fetchOne();
        if (match != null) {
            insertOrderLink(tenantId, UuidBytes.toBytes(orderId.uuid()),
                    PublicId.of(UuidBytes.fromBytes(match.get(conversationKey))),
                    match.get(conversationListing));
        }
    }

    @Override
    public java.util.Optional<PublicId> conversationForOrder(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        var link = table(name("secondhand_order_conversation_link")).as("order_conversation_link");
        var conversationTable = table(name("conversation")).as("order_conversation");
        var orderTable = table(name("secondhand_order")).as("linked_order");
        Field<byte[]> linkConversation = field(name("order_conversation_link", "conversation_id"), byte[].class);
        Field<Long> linkTenant = field(name("order_conversation_link", "tenant_id"), Long.class);
        Field<byte[]> linkOrder = field(name("order_conversation_link", "order_id"), byte[].class);
        Field<byte[]> linkListing = field(name("order_conversation_link", "listing_id"), byte[].class);
        Field<Long> conversationTenant = field(name("order_conversation", "tenant_id"), Long.class);
        Field<byte[]> conversationKey = field(name("order_conversation", "id"), byte[].class);
        Field<byte[]> conversationListing = field(name("order_conversation", "listing_id"), byte[].class);
        Field<byte[]> conversationA = field(name("order_conversation", "participant_a"), byte[].class);
        Field<byte[]> conversationB = field(name("order_conversation", "participant_b"), byte[].class);
        Field<Long> orderTenant = field(name("linked_order", "tenant_id"), Long.class);
        Field<byte[]> orderKey = field(name("linked_order", "id"), byte[].class);
        Field<byte[]> orderListing = field(name("linked_order", "listing_id"), byte[].class);
        Field<byte[]> orderBuyer = field(name("linked_order", "buyer_id"), byte[].class);
        Field<byte[]> orderSeller = field(name("linked_order", "seller_id"), byte[].class);
        byte[] result = dsl.select(linkConversation).from(link).join(orderTable)
                .on(orderKey.eq(linkOrder).and(orderTenant.eq(linkTenant)))
                .join(conversationTable)
                .on(conversationKey.eq(linkConversation).and(conversationTenant.eq(linkTenant))
                        .and(conversationListing.eq(linkListing)).and(orderListing.eq(linkListing))
                        .and(conversationA.eq(orderBuyer).and(conversationB.eq(orderSeller))
                                .or(conversationA.eq(orderSeller).and(conversationB.eq(orderBuyer)))))
                .where(linkTenant.eq(tenantId)).and(orderTenant.eq(tenantId)).and(conversationTenant.eq(tenantId))
                .and(linkOrder.eq(UuidBytes.toBytes(orderId.uuid())))
                .fetchOne(linkConversation);
        return result == null ? java.util.Optional.empty()
                : java.util.Optional.of(PublicId.of(UuidBytes.fromBytes(result)));
    }

    @Override
    public java.util.Optional<PublicId> conversationIdForOrder(long tenantId, PublicId orderId) {
        return conversationForOrder(tenantId, orderId);
    }

    @Override
    public boolean hasMultipleOrdersForConversation(long tenantId, PublicId conversationId) {
        Objects.requireNonNull(conversationId, "conversationId");
        Field<byte[]> orderId = field(name("secondhand_order_conversation_link", "order_id"), byte[].class);
        Field<Long> linkTenant = field(name("secondhand_order_conversation_link", "tenant_id"), Long.class);
        Field<byte[]> linkConversation = field(name("secondhand_order_conversation_link", "conversation_id"), byte[].class);
        return dsl.select(orderId).from(table(name("secondhand_order_conversation_link")))
                .where(linkTenant.eq(tenantId))
                .and(linkConversation.eq(UuidBytes.toBytes(conversationId.uuid())))
                .limit(2).fetch().size() > 1;
    }

    @Override
    public void bindMessageToOrder(long tenantId, PublicId orderId, PublicId conversationId, PublicId messageId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(messageId, "messageId");
        dsl.execute("""
                INSERT INTO secondhand_order_message_link (tenant_id, order_id, message_id, linked_at)
                SELECT ?, ?, dm.id, UTC_TIMESTAMP(6)
                  FROM direct_message dm
                  JOIN secondhand_order_conversation_link oc
                    ON oc.tenant_id = dm.tenant_id
                   AND oc.conversation_id = dm.conversation_id
                   AND oc.order_id = ?
                 WHERE dm.tenant_id = ? AND dm.id = ? AND dm.conversation_id = ?
                ON DUPLICATE KEY UPDATE message_id = VALUES(message_id)
                """, tenantId, UuidBytes.toBytes(orderId.uuid()), UuidBytes.toBytes(orderId.uuid()), tenantId,
                UuidBytes.toBytes(messageId.uuid()), UuidBytes.toBytes(conversationId.uuid()));
        PublicId linkedOrder = orderIdForMessage(tenantId, messageId).orElseThrow(() ->
                com.feige.v2.kernel.error.ErrorCode.ACCESS_DENIED.of("消息或订单不属于当前商品会话"));
        if (!linkedOrder.equals(orderId)) {
            throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("消息已归属另一笔订单");
        }
    }

    @Override
    public java.util.Optional<PublicId> orderIdForMessage(long tenantId, PublicId messageId) {
        Objects.requireNonNull(messageId, "messageId");
        byte[] result = dsl.select(field(name("order_id"), byte[].class))
                .from(table(name("secondhand_order_message_link")))
                .where(field(name("tenant_id"), Long.class).eq(tenantId))
                .and(field(name("message_id"), byte[].class).eq(UuidBytes.toBytes(messageId.uuid())))
                .fetchOne(field(name("order_id"), byte[].class));
        return result == null ? java.util.Optional.empty()
                : java.util.Optional.of(PublicId.of(UuidBytes.fromBytes(result)));
    }

    private byte[] conversationListingId(long tenantId, PublicId conversationId) {
        return dsl.select(LISTING_ID).from(table(name("conversation")))
                .where(TENANT_ID.eq(tenantId)).and(CONVERSATION_ID.eq(UuidBytes.toBytes(conversationId.uuid())))
                .fetchOne(LISTING_ID);
    }

    private void insertOrderLink(long tenantId, byte[] orderId, PublicId conversationId, byte[] listingId) {
        dsl.insertInto(table(name("secondhand_order_conversation_link")))
                .set(field(name("tenant_id"), Long.class), tenantId)
                .set(field(name("order_id"), byte[].class), orderId)
                .set(field(name("conversation_id"), byte[].class), UuidBytes.toBytes(conversationId.uuid()))
                .set(field(name("listing_id"), byte[].class), listingId)
                .set(field(name("linked_at"), java.time.LocalDateTime.class),
                        java.time.LocalDateTime.now(java.time.Clock.systemUTC()))
                .onDuplicateKeyIgnore().execute();
    }

    @Override
    public Map<PublicId, PublicId> listingIds(long tenantId, List<PublicId> conversationIds) {
        Objects.requireNonNull(conversationIds, "conversationIds");
        if (conversationIds.isEmpty()) {
            return Map.of();
        }
        Map<PublicId, PublicId> result = new HashMap<>();
        dsl.select(CONVERSATION_ID, LISTING_ID)
                .from(table(name("conversation")))
                .where(TENANT_ID.eq(tenantId))
                .and(CONVERSATION_ID.in(conversationIds.stream()
                        .map(pid -> UuidBytes.toBytes(pid.uuid())).toList())
                        .and(LISTING_ID.isNotNull()))
                .fetch(row -> {
                    byte[] conversation = row.get(CONVERSATION_ID);
                    byte[] listing = row.get(LISTING_ID);
                    if (conversation != null && listing != null) {
                        result.put(PublicId.of(UuidBytes.fromBytes(conversation)),
                                PublicId.of(UuidBytes.fromBytes(listing)));
                    }
                    return row;
                });
        return Map.copyOf(result);
    }
    @Override
    public Map<PublicId, List<PublicId>> listingIdsForConversations(long tenantId, List<PublicId> conversationIds) {
        Objects.requireNonNull(conversationIds, "conversationIds");
        if (conversationIds.isEmpty()) {
            return Map.of();
        }
        Field<byte[]> linkConversation = field(name("conversation_id"), byte[].class);
        Field<byte[]> linkListing = field(name("listing_id"), byte[].class);
        Map<PublicId, List<PublicId>> result = new HashMap<>();
        dsl.select(linkConversation, linkListing)
                .from(table(name("conversation_listing_link")))
                .where(field(name("tenant_id"), Long.class).eq(tenantId))
                .and(linkConversation.in(conversationIds.stream()
                        .map(pid -> UuidBytes.toBytes(pid.uuid())).toList()))
                .orderBy(field(name("created_at")))
                .fetch(row -> {
                    byte[] conversation = row.get(linkConversation);
                    byte[] listing = row.get(linkListing);
                    if (conversation != null && listing != null) {
                        PublicId conversationId = PublicId.of(UuidBytes.fromBytes(conversation));
                        result.computeIfAbsent(conversationId, ignored -> new ArrayList<>())
                                .add(PublicId.of(UuidBytes.fromBytes(listing)));
                    }
                    return row;
                });
        result.replaceAll((key, value) -> List.copyOf(value));
        return Map.copyOf(result);
    }

    @Override
    public List<PublicId> conversationIdsForListing(long tenantId, PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        Field<Long> linkTenant = field(name("conversation_listing_link", "tenant_id"), Long.class);
        Field<byte[]> linkConversation = field(name("conversation_listing_link", "conversation_id"), byte[].class);
        Field<byte[]> linkListing = field(name("conversation_listing_link", "listing_id"), byte[].class);
        return dsl.select(linkConversation)
                .from(table(name("conversation_listing_link")))
                .join(table(name("conversation")))
                .on(CONVERSATION_ID.eq(linkConversation))
                .and(TENANT_ID.eq(linkTenant))
                .and(LISTING_ID.eq(linkListing))
                .where(linkTenant.eq(tenantId))
                .and(linkListing.eq(UuidBytes.toBytes(listingId.uuid())))
                .orderBy(field(name("conversation_listing_link", "created_at")))
                .fetch(row -> PublicId.of(UuidBytes.fromBytes(row.get(linkConversation))));
    }

    @Override
    public List<PublicId> conversationIdsForListing(long tenantId, PublicId listingId, int limit) {
        Objects.requireNonNull(listingId, "listingId");
        Field<Long> linkTenant = field(name("conversation_listing_link", "tenant_id"), Long.class);
        Field<byte[]> linkConversation = field(name("conversation_listing_link", "conversation_id"), byte[].class);
        Field<byte[]> linkListing = field(name("conversation_listing_link", "listing_id"), byte[].class);
        return dsl.select(linkConversation)
                .from(table(name("conversation_listing_link")))
                .join(table(name("conversation")))
                .on(CONVERSATION_ID.eq(linkConversation))
                .and(TENANT_ID.eq(linkTenant))
                .and(LISTING_ID.eq(linkListing))
                .where(linkTenant.eq(tenantId))
                .and(linkListing.eq(UuidBytes.toBytes(listingId.uuid())))
                .orderBy(field(name("conversation_listing_link", "created_at")), linkConversation)
                .limit(limit)
                .fetch(row -> PublicId.of(UuidBytes.fromBytes(row.get(linkConversation))));
    }

}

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
import com.feige.v2.social.port.ConversationListingLinkPort;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jooq.Field;

/**
 * {@code conversation.listing_id}（V41）的绑定网关：V41 起二手闲置的商品咨询会话在该列登记
 * 商品归属。租户谓词进 WHERE——跨校会话改不到，也不泄露绑定存在性。
 */
public final class JooqConversationListingLinkPort implements ConversationListingLinkPort {

    private static final Field<Long> TENANT_ID = field(name("conversation", "tenant_id"), Long.class);
    private static final Field<byte[]> CONVERSATION_ID =
            field(name("conversation", "id"), byte[].class);
    private static final Field<byte[]> LISTING_ID =
            field(name("conversation", "listing_id"), byte[].class);
    private static final Field<Long> LISTING_TENANT_ID =
            field(name("secondhand_listing", "tenant_id"), Long.class);
    private static final Field<byte[]> LISTING_PK =
            field(name("secondhand_listing", "id"), byte[].class);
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
        return dsl.transactionResult(configuration -> {
            DSLContext tx = DSL.using(configuration);
            byte[] conversationKey = UuidBytes.toBytes(conversationId.uuid());
            byte[] listingKey = UuidBytes.toBytes(listingId.uuid());

            boolean conversationExists = tx.fetchExists(tx.selectOne()
                    .from(table(name("conversation")))
                    .where(CONVERSATION_ID.eq(conversationKey))
                    .and(TENANT_ID.eq(tenantId)));
            if (!conversationExists) {
                throw com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND
                        .of("会话不存在或不属于当前租户: " + conversationId);
            }

            boolean listingExists = tx.fetchExists(tx.selectOne()
                    .from(table(name("secondhand_listing")))
                    .where(LISTING_PK.eq(listingKey))
                    .and(LISTING_TENANT_ID.eq(tenantId))
                    .and(LISTING_DELETED_AT.isNull()));
            if (!listingExists) {
                throw com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND
                        .of("商品不存在或不属于当前租户: " + listingId);
            }

            int inserted = tx.insertInto(table(name("conversation_listing_link")))
                    .set(field(name("tenant_id"), Long.class), tenantId)
                    .set(field(name("conversation_id"), byte[].class), conversationKey)
                    .set(field(name("listing_id"), byte[].class), listingKey)
                    .set(field(name("created_at"), java.time.LocalDateTime.class),
                            java.time.LocalDateTime.now(java.time.Clock.systemUTC()))
                    .onDuplicateKeyIgnore()
                    .execute();

            // 绑定 link 行的同时把会话主列的 listing_id 补上（仅当为空，幂等）
            tx.update(table(name("conversation")))
                    .set(LISTING_ID, listingKey)
                    .where(CONVERSATION_ID.eq(conversationKey))
                    .and(TENANT_ID.eq(tenantId))
                    .and(LISTING_ID.isNull())
                    .execute();
            return inserted > 0;
        });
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
        Field<Long> linkTenant = field(name("tenant_id"), Long.class);
        Field<byte[]> linkConversation = field(name("conversation_id"), byte[].class);
        Field<byte[]> linkListing = field(name("listing_id"), byte[].class);
        return dsl.select(linkConversation)
                .from(table(name("conversation_listing_link")))
                .where(linkTenant.eq(tenantId))
                .and(linkListing.eq(UuidBytes.toBytes(listingId.uuid())))
                .orderBy(field(name("created_at")))
                .fetch(row -> PublicId.of(UuidBytes.fromBytes(row.get(linkConversation))));
    }

}

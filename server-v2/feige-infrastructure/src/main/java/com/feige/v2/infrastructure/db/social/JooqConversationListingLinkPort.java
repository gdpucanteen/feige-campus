package com.feige.v2.infrastructure.db.social;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ConversationListingLinkPort;
import org.jooq.DSLContext;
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

    private final DSLContext dsl;

    public JooqConversationListingLinkPort(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean bind(long tenantId, PublicId conversationId, PublicId listingId) {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(listingId, "listingId");
        int affected = dsl.update(table(name("conversation")))
                .set(LISTING_ID, UuidBytes.toBytes(listingId.uuid()))
                .where(CONVERSATION_ID.eq(UuidBytes.toBytes(conversationId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .execute();
        return affected > 0;
    }

    @Override
    public Map<PublicId, PublicId> listingIds(List<PublicId> conversationIds) {
        Objects.requireNonNull(conversationIds, "conversationIds");
        if (conversationIds.isEmpty()) {
            return Map.of();
        }
        Map<PublicId, PublicId> result = new HashMap<>();
        dsl.select(CONVERSATION_ID, LISTING_ID)
                .from(table(name("conversation")))
                .where(CONVERSATION_ID.in(conversationIds.stream()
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
}

package com.feige.v2.commerce.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/** Immutable order-to-product-conversation association used by audited order communication reads. */
public interface SecondhandOrderConversationLinkPort {
    SecondhandOrderConversationLinkPort NOOP = new SecondhandOrderConversationLinkPort() {
        @Override public void bindOrderToExistingConversation(long tenantId, PublicId orderId) { }
        @Override public Optional<PublicId> conversationForOrder(long tenantId, PublicId orderId) {
            return Optional.empty();
        }
    };

    /** Links the order to the exact existing product conversation, if one exists. */
    void bindOrderToExistingConversation(long tenantId, PublicId orderId);

    /** Returns only a previously persisted, tenant-scoped association. */
    Optional<PublicId> conversationForOrder(long tenantId, PublicId orderId);
}

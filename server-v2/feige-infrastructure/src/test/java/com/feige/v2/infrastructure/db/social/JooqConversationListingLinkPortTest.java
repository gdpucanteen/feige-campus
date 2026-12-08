package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;

class JooqConversationListingLinkPortTest {

    @Test
    void multipleOrderCheckUsesTenantScopedBoundedLinkLookup() {
        var db = new RecordingDatabase(SQLDialect.MYSQL);
        var links = new JooqConversationListingLinkPort(db.dsl());
        db.enqueueEmptySelect();

        assertThat(links.hasMultipleOrdersForConversation(7, PublicId.random())).isFalse();
        String sql = db.last().normalised();
        assertThat(sql).contains("`secondhand_order_conversation_link`")
                .contains("`secondhand_order_conversation_link`.`tenant_id` = ?")
                .contains("`secondhand_order_conversation_link`.`conversation_id` = ?")
                .contains("limit ?");
    }

    @Test
    void listingReverseLookupRequiresCurrentConversationScope() {
        var db = new RecordingDatabase(SQLDialect.MYSQL);
        var links = new JooqConversationListingLinkPort(db.dsl());
        db.enqueueEmptySelect();

        assertThat(links.conversationIdsForListing(7, PublicId.random(), 20)).isEmpty();
        String sql = db.last().normalised();
        assertThat(sql).contains("join `conversation`")
                .contains("`conversation`.`listing_id` = `conversation_listing_link`.`listing_id`")
                .contains("`conversation`.`tenant_id` = `conversation_listing_link`.`tenant_id`")
                .contains("limit ?");
    }
}

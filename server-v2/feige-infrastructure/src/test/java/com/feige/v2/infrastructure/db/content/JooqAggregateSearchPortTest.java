package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

class JooqAggregateSearchPortTest {
    @Test
    void goodsSearchUsesCurrentVisibleListingStateAndExcludesLegacyAnonymousGoods() {
        var db = new RecordingDatabase(SQLDialect.MYSQL);
        new JooqAggregateSearchPort(db.dsl()).searchGoods(32L, "教材", null, 20);

        String sql = db.last().normalised();
        assertThat(sql).contains("`secondhand_listing`.`state` = ?")
                .contains("`secondhand_listing`.`anonymous` = false");
        assertThat(db.lastBindings()).contains("ON_SALE");
    }

    @Test
    void accountVisibilityIsAppliedWithinThePaginatedQuery() {
        var db = new RecordingDatabase(SQLDialect.MYSQL);
        new JooqAggregateSearchPort(db.dsl()).searchUsers(32L, java.util.UUID.randomUUID(), "College", null, 2);

        String sql = db.last().normalised();
        assertThat(sql).containsSubsequence("profile_privacy_setting", "allow_search_indexing",
                "user_block", "blocker_id", "blocked_id", "order by", "limit");
        assertThat(db.statementCount()).isOne();
    }
}

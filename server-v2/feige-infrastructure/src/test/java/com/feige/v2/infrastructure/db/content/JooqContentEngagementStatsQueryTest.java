package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

class JooqContentEngagementStatsQueryTest {
    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqContentEngagementStatsQuery query = new JooqContentEngagementStatsQuery(db.dsl());

    @Test void pageUsesTwoGroupedTenantQueriesAndDisplayAdjustmentDoesNotAffectActualCount() {
        PublicId content = PublicId.random();
        db.enqueueRows(new Field<?>[] {DSL.field(DSL.name("target_id"), byte[].class),
                DSL.field(DSL.name("actual_count"), Long.class)}, new Object[] {UuidBytes.toBytes(content.uuid()), 5L});
        db.enqueueRows(new Field<?>[] {DSL.field(DSL.name("target_id"), byte[].class),
                DSL.field(DSL.name("adjustment"), Long.class)}, new Object[] {UuidBytes.toBytes(content.uuid()), -9L});
        var stats = query.byContentIds(41, java.util.List.of(content)).get(content);
        assertThat(stats.actualReactionCount()).isEqualTo(5);
        assertThat(stats.reactionCount()).isZero();
        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(db.executed().get(0).normalised()).contains("target_type", "content", "tenant_id", "revoked_at");
        assertThat(db.executed().get(0).normalised()).doesNotContain("content_fact");
        assertThat(db.executed().get(1).normalised()).contains("reaction_display_adjustment", "tenant_id");
    }
}

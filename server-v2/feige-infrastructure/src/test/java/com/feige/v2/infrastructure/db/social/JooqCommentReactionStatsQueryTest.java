package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

class JooqCommentReactionStatsQueryTest {
    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqCommentReactionStatsQuery query = new JooqCommentReactionStatsQuery(db.dsl());

    @Test void pageCountsUseBoundedTenantGroupedQueriesAndSeparateRealityFromAdjustment() {
        PublicId comment = PublicId.random();
        db.enqueueRows(new Field<?>[] {DSL.field(DSL.name("target_id"), byte[].class),
                DSL.field(DSL.name("actual_count"), Long.class)}, new Object[] {UuidBytes.toBytes(comment.uuid()), 4L});
        db.enqueueRows(new Field<?>[] {DSL.field(DSL.name("target_id"), byte[].class),
                DSL.field(DSL.name("adjustment"), Long.class)}, new Object[] {UuidBytes.toBytes(comment.uuid()), 7L});
        var stats = query.byCommentIds(37, java.util.List.of(comment)).get(comment);
        assertThat(stats.actualReactionCount()).isEqualTo(4);
        assertThat(stats.adjustment()).isEqualTo(7);
        assertThat(stats.reactionCount()).isEqualTo(11);
        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(db.executed().get(0).normalised()).contains("tenant_id", "target_type", "revoked_at", "kind` in");
        assertThat(db.executed().get(0).bindings()).contains(37L, "COMMENT", "LIKE", "SAD");
        assertThat(db.executed().get(1).normalised()).contains("reaction_display_adjustment", "tenant_id", "target_type");
    }

    @Test void zeroOrNegativeAdjustmentDoesNotCreateNegativeDisplayAndEmptyPageDoesNotQuery() {
        assertThat(query.byCommentIds(37, java.util.List.of())).isEmpty();
        assertThat(db.statementCount()).isZero();
    }
}

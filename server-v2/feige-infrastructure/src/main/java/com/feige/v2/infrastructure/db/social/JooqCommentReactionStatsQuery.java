package com.feige.v2.infrastructure.db.social;

import static org.jooq.impl.DSL.*;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.port.CommentReactionStatsQueryPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** One grouped reaction read plus one grouped adjustment read for a page of comments. */
public final class JooqCommentReactionStatsQuery implements CommentReactionStatsQueryPort {
    private static final Table<?> R = table(name("content_reaction"));
    private static final Field<Long> RTENANT = field(name("content_reaction", "tenant_id"), Long.class);
    private static final Field<byte[]> RTARGET = field(name("content_reaction", "target_id"), byte[].class);
    private static final Field<String> RTYPE = field(name("content_reaction", "target_type"), String.class);
    private static final Field<String> RKIND = field(name("content_reaction", "kind"), String.class);
    private static final Field<java.time.LocalDateTime> REVOKED = field(name("content_reaction", "revoked_at"), java.time.LocalDateTime.class);
    private static final Table<?> A = table(name("reaction_display_adjustment"));
    private static final Field<Long> ATENANT = field(name("reaction_display_adjustment", "tenant_id"), Long.class);
    private static final Field<byte[]> ATARGET = field(name("reaction_display_adjustment", "target_id"), byte[].class);
    private static final Field<String> ATYPE = field(name("reaction_display_adjustment", "target_type"), String.class);
    private static final Field<Long> DELTA = field(name("reaction_display_adjustment", "adjustment"), Long.class);
    private final DSLContext dsl;
    public JooqCommentReactionStatsQuery(DSLContext dsl) { this.dsl = Objects.requireNonNull(dsl); }

    @Override public Map<PublicId, Stats> byCommentIds(long tenantId, Collection<PublicId> commentIds) {
        if (commentIds == null || commentIds.isEmpty()) return Map.of();
        var ids = commentIds.stream().distinct().toList();
        var bytes = ids.stream().map(id -> UuidBytes.toBytes(id.uuid())).toList();
        var kinds = java.util.Arrays.stream(ReactionKind.values()).filter(ReactionKind::publicCountable).map(ReactionKind::name).toList();
        Map<PublicId, Long> actuals = new HashMap<>();
        dsl.select(RTARGET, count().as("actual_count")).from(R).where(RTENANT.eq(tenantId))
                .and(RTYPE.eq("COMMENT")).and(RTARGET.in(bytes)).and(RKIND.in(kinds)).and(REVOKED.isNull())
                .groupBy(RTARGET).fetch(row -> actuals.put(PublicId.of(UuidBytes.fromBytes(row.get(RTARGET))), row.get("actual_count", Long.class)));
        Map<PublicId, Long> deltas = new HashMap<>();
        dsl.select(ATARGET, DELTA).from(A).where(ATENANT.eq(tenantId)).and(ATYPE.eq("COMMENT"))
                .and(ATARGET.in(bytes)).fetch(row -> deltas.put(PublicId.of(UuidBytes.fromBytes(row.get(ATARGET))), row.get(DELTA)));
        Map<PublicId, Stats> result = new HashMap<>();
        for (PublicId id : ids) {
            long actual = actuals.getOrDefault(id, 0L), delta = deltas.getOrDefault(id, 0L);
            long display;
            try { display = Math.max(0, Math.addExact(actual, delta)); }
            catch (ArithmeticException ex) { throw new IllegalStateException("display reaction count overflow", ex); }
            result.put(id, new Stats(actual, delta, display));
        }
        return Map.copyOf(result);
    }
}

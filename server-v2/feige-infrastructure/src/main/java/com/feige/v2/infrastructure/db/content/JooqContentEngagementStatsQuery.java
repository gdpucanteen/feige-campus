package com.feige.v2.infrastructure.db.content;

import static org.jooq.impl.DSL.*;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import com.feige.v2.content.port.ContentEngagementStatsQuery;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ReactionKind;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** Bounded, per-page engagement aggregation: two grouped reads and no per-content query. */
public final class JooqContentEngagementStatsQuery implements ContentEngagementStatsQuery {
    private static final Table<?> REACTIONS = table(name("content_reaction"));
    private static final Field<Long> RTENANT = field(name("content_reaction", "tenant_id"), Long.class);
    private static final Field<byte[]> RTARGET = field(name("content_reaction", "target_id"), byte[].class);
    private static final Field<String> RTYPE = field(name("content_reaction", "target_type"), String.class);
    private static final Field<String> RKIND = field(name("content_reaction", "kind"), String.class);
    private static final Field<java.time.LocalDateTime> RREVOKED = field(name("content_reaction", "revoked_at"), java.time.LocalDateTime.class);
    private static final Table<?> ADJUSTMENTS = table(name("reaction_display_adjustment"));
    private static final Field<Long> ATENANT = field(name("reaction_display_adjustment", "tenant_id"), Long.class);
    private static final Field<byte[]> ATARGET = field(name("reaction_display_adjustment", "target_id"), byte[].class);
    private static final Field<String> ATYPE = field(name("reaction_display_adjustment", "target_type"), String.class);
    private static final Field<Long> DELTA = field(name("reaction_display_adjustment", "adjustment"), Long.class);
    private final DSLContext dsl;
    public JooqContentEngagementStatsQuery(DSLContext dsl) { this.dsl = Objects.requireNonNull(dsl); }

    @Override public Map<PublicId, Stats> byContentIds(long tenantId, Collection<PublicId> contentIds) {
        if (contentIds == null || contentIds.isEmpty()) return Map.of();
        var ids = contentIds.stream().distinct().toList();
        var bytes = ids.stream().map(value -> UuidBytes.toBytes(value.uuid())).toList();
        Map<PublicId, Long> actuals = new HashMap<>();
        var publicKinds = java.util.Arrays.stream(ReactionKind.values()).filter(ReactionKind::publicCountable)
                .map(ReactionKind::name).toList();
        dsl.select(RTARGET, count().as("actual_count")).from(REACTIONS)
                .where(RTENANT.eq(tenantId)).and(RTYPE.eq("CONTENT")).and(RTARGET.in(bytes))
                .and(RKIND.in(publicKinds)).and(RREVOKED.isNull()).groupBy(RTARGET)
                .fetch(r -> actuals.put(PublicId.of(UuidBytes.fromBytes(r.get(RTARGET))), r.get("actual_count", Long.class)));
        Map<PublicId, Long> deltas = new HashMap<>();
        dsl.select(ATARGET, DELTA).from(ADJUSTMENTS).where(ATENANT.eq(tenantId)).and(ATYPE.eq("CONTENT"))
                .and(ATARGET.in(bytes)).fetch(r -> deltas.put(PublicId.of(UuidBytes.fromBytes(r.get(ATARGET))), r.get(DELTA)));
        Map<PublicId, Stats> result = new HashMap<>();
        for (PublicId target : ids) {
            long actual = actuals.getOrDefault(target, 0L);
            long delta = deltas.getOrDefault(target, 0L);
            long display;
            try { display = Math.max(0, Math.addExact(actual, delta)); }
            catch (ArithmeticException ex) { throw new IllegalStateException("display reaction count overflow", ex); }
            result.put(target, new Stats(actual, delta, display));
        }
        return Map.copyOf(result);
    }
}

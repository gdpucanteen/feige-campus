package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.commerce.port.LegacyNoticeHistoryRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** 批量聚合历史匿名提醒，不在调度循环内对每条候选执行 N+1 查询。 */
public final class JooqLegacyNoticeHistoryRepository implements LegacyNoticeHistoryRepository {

    private static final Table<?> NOTIFICATION = table(name("notification"));
    private static final Field<Long> TENANT = field(name("notification", "tenant_id"), Long.class);
    private static final Field<byte[]> RECIPIENT = field(name("notification", "recipient_id"), byte[].class);
    private static final Field<String> KIND = field(name("notification", "kind"), String.class);
    private static final Field<String> TARGET_TYPE = field(name("notification", "target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("notification", "target_id"), byte[].class);
    private static final Field<String> DEDUPE_KEY = field(name("notification", "dedupe_key"), String.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("notification", "created_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqLegacyNoticeHistoryRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Map<NoticeTarget, History> findHistory(Collection<NoticeTarget> targets) {
        Objects.requireNonNull(targets, "targets");
        if (targets.isEmpty()) return Map.of();
        if (targets.size() > 100) throw new IllegalArgumentException("legacy notice history batch exceeds 100");
        Map<NoticeTarget, NoticeTarget> ordinaryTargets = new HashMap<>();
        Map<String, NoticeTarget> disposalTargets = new HashMap<>();
        Condition predicate = null;
        for (NoticeTarget target : targets) {
            Objects.requireNonNull(target, "target");
            if (target.tenantId() <= 0) throw new IllegalArgumentException("tenantId must be positive");
            Condition targetPredicate = TENANT.eq(target.tenantId())
                    .and(RECIPIENT.eq(UuidBytes.toBytes(target.recipientId().uuid())))
                    .and(TARGET_TYPE.eq(target.targetType()))
                    .and(KIND.eq(target.templateKey()))
                    .and(TARGET_ID.eq(UuidBytes.toBytes(target.targetId().uuid())));
            if (target.disposalPolicyRevision() != null) {
                String key = disposalDedupeKey(target);
                if (disposalTargets.putIfAbsent(scopedKey(target, key), target) != null) continue;
                targetPredicate = targetPredicate.and(DEDUPE_KEY.eq(key));
            } else {
                if (ordinaryTargets.putIfAbsent(target, target) != null) continue;
                targetPredicate = targetPredicate.and(DEDUPE_KEY.notLike("%:overdue:%"));
            }
            predicate = predicate == null ? targetPredicate : predicate.or(targetPredicate);
        }
        Map<NoticeTarget, MutableHistory> collected = new HashMap<>();
        dsl.select(TENANT, RECIPIENT, KIND, TARGET_TYPE, TARGET_ID, CREATED_AT, DEDUPE_KEY)
                .from(NOTIFICATION).where(predicate).orderBy(CREATED_AT.asc())
                .fetch().forEach(row -> {
                    var target = new NoticeTarget(row.get(TENANT), PublicId.of(UuidBytes.fromBytes(row.get(RECIPIENT))),
                            row.get(TARGET_TYPE), row.get(KIND), PublicId.of(UuidBytes.fromBytes(row.get(TARGET_ID))));
                    var dedupe = row.get(DEDUPE_KEY);
                    var known = dedupe != null && dedupe.contains(":overdue:")
                            ? disposalTargets.get(scopedKey(target, dedupe))
                            : ordinaryTargets.get(target);
                    if (known == null) return;
                    var at = row.get(CREATED_AT).toInstant(ZoneOffset.UTC);
                    collected.computeIfAbsent(known, ignored -> new MutableHistory()).add(at);
                });
        Map<NoticeTarget, History> result = new HashMap<>();
        collected.forEach((target, history) -> result.put(target,
                new History(history.count, history.first, history.last)));
        return Map.copyOf(result);
    }

    private static String disposalDedupeKey(NoticeTarget target) {
        String id = java.util.HexFormat.of().withUpperCase().formatHex(
                UuidBytes.toBytes(target.targetId().uuid()));
        return target.templateKey() + ":" + target.targetType() + ":" + id
                + ":reminder:1:overdue:" + target.disposalPolicyRevision();
    }

    private static String scopedKey(NoticeTarget target, String dedupe) {
        return target.tenantId() + ":" + target.recipientId().value() + ":" + dedupe;
    }

    private static final class MutableHistory {
        private int count;
        private Instant first;
        private Instant last;

        void add(Instant at) {
            count++;
            if (first == null || at.isBefore(first)) first = at;
            if (last == null || at.isAfter(last)) last = at;
        }
    }
}

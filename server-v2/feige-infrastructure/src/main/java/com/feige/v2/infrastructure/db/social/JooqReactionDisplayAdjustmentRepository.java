package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.*;
import static org.jooq.impl.DSL.*;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ReactionDisplayAdjustment;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.ReactionDisplayAdjustmentRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

public final class JooqReactionDisplayAdjustmentRepository implements ReactionDisplayAdjustmentRepository {
    private static final Table<?> T = table(name("reaction_display_adjustment"));
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET = field(name("target_id"), byte[].class);
    private static final Field<Long> ADJUSTMENT = field(name("adjustment"), Long.class);
    private static final Field<Long> REVISION = field(name("revision"), Long.class);
    private static final Field<byte[]> ACTOR = field(name("changed_by"), byte[].class);
    private static final Field<LocalDateTime> UPDATED = field(name("updated_at"), LocalDateTime.class);
    private final DSLContext dsl;
    public JooqReactionDisplayAdjustmentRepository(DSLContext dsl) { this.dsl = Objects.requireNonNull(dsl); }

    @Override public Optional<ReactionDisplayAdjustment> find(long tenantId, ReactionTargetType type, PublicId targetId) {
        return dsl.select(TENANT, TYPE, TARGET, ADJUSTMENT, REVISION, ACTOR, UPDATED).from(T)
                .where(TENANT.eq(tenantId)).and(TYPE.eq(type.name())).and(TARGET.eq(bytes(targetId)))
                .fetchOptional(r -> new ReactionDisplayAdjustment(r.get(TENANT), ReactionTargetType.valueOf(r.get(TYPE)),
                        id(r.get(TARGET)), r.get(ADJUSTMENT), r.get(REVISION), id(r.get(ACTOR)), instant(r.get(UPDATED))));
    }

    @Override public void save(ReactionDisplayAdjustment v, long expectedRevision) {
        requireNextVersion(v.revision(), Math.addExact(expectedRevision, 1), "reaction adjustment", v.targetId());
        try {
            if (expectedRevision == 0) {
                dsl.insertInto(T).set(TENANT, v.tenantId()).set(TYPE, v.targetType().name()).set(TARGET, bytes(v.targetId()))
                        .set(ADJUSTMENT, v.adjustment()).set(REVISION, v.revision()).set(ACTOR, bytes(v.changedBy()))
                        .set(UPDATED, utc(v.updatedAt())).execute();
            } else if (dsl.update(T).set(ADJUSTMENT, v.adjustment()).set(REVISION, v.revision())
                    .set(ACTOR, bytes(v.changedBy())).set(UPDATED, utc(v.updatedAt()))
                    .where(TENANT.eq(v.tenantId())).and(TYPE.eq(v.targetType().name())).and(TARGET.eq(bytes(v.targetId())))
                    .and(REVISION.eq(expectedRevision)).execute() != 1) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("展示数已被其他管理员修改，请刷新后重试");
            }
        } catch (org.jooq.exception.DataAccessException ex) {
            if (!isDuplicateKey(ex)) throw ex;
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("展示数已被其他管理员修改，请刷新后重试");
        }
    }
}

package com.feige.v2.infrastructure.db.platform;

import com.feige.v2.platform.operation.AgreementActionPolicy;
import com.feige.v2.platform.operation.AgreementActionPolicyStore;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

public final class JooqAgreementActionPolicyRepository implements AgreementActionPolicyStore {

    private static final org.jooq.Table<?> POLICY = DSL.table(DSL.name("agreement_action_policy"));
    private static final org.jooq.Table<?> CLAUSE = DSL.table(DSL.name("agreement_action_policy_clause"));
    private static final Field<String> ACTION_KEY = DSL.field(DSL.name("action_key"), String.class);
    private static final Field<String> DOC_KEY = DSL.field(DSL.name("doc_key"), String.class);
    private static final Field<Long> EDIT_REVISION = DSL.field(DSL.name("edit_revision"), Long.class);
    private static final Field<String> UPDATED_BY = DSL.field(DSL.name("updated_by"), String.class);
    private static final Field<LocalDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), LocalDateTime.class);
    private static final Field<Boolean> CONSENT_REQUIRED =
            DSL.field(DSL.name("explicit_consent_required"), Boolean.class);
    private static final Field<Short> SORT_ORDER = DSL.field(DSL.name("sort_order"), Short.class);
    private static final Field<String> POLICY_KEY =
            DSL.field(DSL.name("agreement_action_policy", "action_key"), String.class);
    private static final Field<String> CLAUSE_ACTION =
            DSL.field(DSL.name("agreement_action_policy_clause", "action_key"), String.class);

    private final DSLContext dsl;

    public JooqAgreementActionPolicyRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<AgreementActionPolicy> find(String actionKey) {
        var rows = dsl.select(POLICY_KEY, EDIT_REVISION, UPDATED_BY, UPDATED_AT, DOC_KEY, CONSENT_REQUIRED)
                .from(POLICY)
                .leftJoin(CLAUSE).on(CLAUSE_ACTION.eq(POLICY_KEY))
                .where(POLICY_KEY.eq(actionKey))
                .orderBy(SORT_ORDER.asc(), DOC_KEY.asc())
                .fetch();
        if (rows.isEmpty()) return Optional.empty();
        Record row = rows.getFirst();
        List<AgreementActionPolicy.Clause> clauses = rows.stream().filter(record -> record.get(DOC_KEY) != null)
                .map(record -> new AgreementActionPolicy.Clause(
                        record.get(DOC_KEY), Boolean.TRUE.equals(record.get(CONSENT_REQUIRED)))).toList();
        return Optional.of(new AgreementActionPolicy(row.get(POLICY_KEY), row.get(EDIT_REVISION), clauses,
                row.get(UPDATED_BY), toInstant(row.get(UPDATED_AT))));
    }

    @Override
    public boolean replace(String actionKey, long expectedRevision, List<AgreementActionPolicy.Clause> clauses,
                           String updatedBy, Instant updatedAt) {
        int changed = dsl.update(POLICY)
                .set(EDIT_REVISION, EDIT_REVISION.add(1L))
                .set(UPDATED_BY, updatedBy)
                .set(UPDATED_AT, toDateTime(updatedAt))
                .where(ACTION_KEY.eq(actionKey).and(EDIT_REVISION.eq(expectedRevision)))
                .execute();
        if (changed == 0) return false;
        dsl.deleteFrom(CLAUSE).where(ACTION_KEY.eq(actionKey)).execute();
        for (int index = 0; index < clauses.size(); index++) {
            AgreementActionPolicy.Clause clause = clauses.get(index);
            dsl.insertInto(CLAUSE)
                    .columns(ACTION_KEY, DOC_KEY, CONSENT_REQUIRED, SORT_ORDER)
                    .values(actionKey, clause.docKey(), clause.explicitConsentRequired(), (short) index)
                    .execute();
        }
        return true;
    }

    private static LocalDateTime toDateTime(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant toInstant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}

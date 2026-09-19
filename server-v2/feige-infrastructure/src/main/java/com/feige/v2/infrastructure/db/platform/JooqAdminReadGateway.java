package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.AdminReadGateway;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * 管理后台列表/统计/导出的 jOOQ 只读网关（{@code AdminReadGateway}）。
 *
 * <p>端口契约的三条硬规则在本类的落点：
 * <ul>
 *   <li><b>SQL 层租户收窄</b>：{@link TenantScoped#tenantFilter()} 非空（领域构造器已强制），
 *       {@code tenant_id IN (...)} 直接进 WHERE；不存在"先取全量再内存筛"的路径；
 *       游标键集在 {@code id} 上（UUIDv7 时间序），不用 offset；</li>
 *   <li><b>只回脱敏字段</b>：每个登记的 subjectType 只投影管理端允许的列——反馈联系方式
 *       根本不进 SELECT，字段表里以 {@code masked=true} 的占位行登记，导出任务的
 *       {@code masked_columns} 门禁据此核对"实际带出 = 已登记"；</li>
 *   <li><b>统计按租户分组</b>：{@code GROUP BY tenant_id}，绝不返回未收窄的总量。</li>
 * </ul>
 *
 * <p>登记的 subjectType（本批运营/课程半区的表；其他上下文的清单由各自网关登记）：
 * {@code FEEDBACK_TICKET / ANNOUNCEMENT / AD_SLOT / COURSE_RATING / COURSE_MATERIAL}。
 */
public final class JooqAdminReadGateway implements AdminReadGateway {

    /** 一个登记条目的表与列形状：管理端只看到这里的白名单投影。 */
    private record SubjectSpec(
            Table<?> table,
            Field<byte[]> id,
            Field<Long> tenantId,
            Field<?> state,
            Field<LocalDateTime> createdAt,
            List<FieldProjection> projections) {

        Field<?>[] selectColumns() {
            List<Field<?>> columns = new ArrayList<>();
            columns.add(id);
            columns.add(tenantId);
            columns.add(state);
            columns.add(createdAt);
            for (FieldProjection projection : projections) {
                // masked 占位行的 field 为 null：列根本不进 SELECT（这是脱敏的第一道闸）
                if (projection.field() != null) {
                    columns.add(projection.field());
                }
            }
            return columns.toArray(Field<?>[]::new);
        }
    }

    /** 投影列 → 管理字段；{@code masked} 的值不可逆（占位行，列本身不进 SELECT）。 */
    private record FieldProjection(Field<?> field, String name, boolean masked) {
    }

    private static final Field<byte[]> F_ID = field(name("id"), byte[].class);
    private static final Field<Long> F_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> F_STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> F_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<String> F_KIND = field(name("kind"), String.class);
    private static final Field<String> F_TITLE = field(name("title"), String.class);
    private static final Field<String> F_PLACEMENT = field(name("placement"), String.class);
    private static final Field<java.math.BigDecimal> F_SCORE =
            field(name("score"), java.math.BigDecimal.class);
    private static final Field<String> NO_STATE = DSL.val("-");

    private static final Map<String, SubjectSpec> SUBJECTS = buildSubjects();

    private static Map<String, SubjectSpec> buildSubjects() {
        // FEEDBACK_TICKET 的 contact_ciphertext 永远不进 SELECT；以 masked 占位行登记给导出门禁核对
        return Map.of(
                "FEEDBACK_TICKET", new SubjectSpec(table(name("feedback_ticket")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_KIND, "kind", false),
                                new FieldProjection(null, "contact_ciphertext", true))),
                "ANNOUNCEMENT", new SubjectSpec(table(name("announcement")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false))),
                "AD_SLOT", new SubjectSpec(table(name("ad_slot")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_PLACEMENT, "placement", false))),
                "COURSE_RATING", new SubjectSpec(table(name("course_rating")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_SCORE, "score", false))),
                "COURSE_MATERIAL", new SubjectSpec(table(name("course_material")), F_ID, F_TENANT, NO_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false))));
    }

    private final DSLContext dsl;

    public JooqAdminReadGateway(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public CursorPage<AdminRow> list(TenantScoped scope, String subjectType, PublicId cursor, int limit) {
        SubjectSpec spec = spec(subjectType);
        List<AdminRow> fetched = fetch(scope, spec, subjectType, cursor, limit + 1);
        boolean hasMore = fetched.size() > limit;
        List<AdminRow> items = hasMore ? fetched.subList(0, limit) : fetched;
        String nextCursor = hasMore ? items.get(items.size() - 1).recordId().value() : null;
        return new CursorPage<>(List.copyOf(items), nextCursor, hasMore);
    }

    @Override
    public List<AdminStatRow> stats(TenantScoped scope, String subjectType, Instant from, Instant to) {
        SubjectSpec spec = spec(subjectType);
        return dsl.select(spec.tenantId(), DSL.count())
                .from(spec.table())
                .where(tenantPredicate(scope, spec))
                .and(timeWindow(spec, from, to))
                .groupBy(spec.tenantId())
                .fetch(row -> new AdminStatRow(Objects.requireNonNull(row.get(spec.tenantId())),
                        subjectType, "count", ((Number) row.get(1)).longValue()));
    }

    @Override
    public List<AdminRow> exportBatch(TenantScoped scope, String subjectType, PublicId cursor, int limit) {
        return fetch(scope, spec(subjectType), subjectType, cursor, limit);
    }

    private List<AdminRow> fetch(TenantScoped scope, SubjectSpec spec, String subjectType, PublicId cursor,
                                 int limit) {
        Condition condition = tenantPredicate(scope, spec)
                .and(cursor == null ? DSL.trueCondition()
                        : spec.id().greaterThan(UuidBytes.toBytes(cursor.uuid())));
        return dsl.select(spec.selectColumns())
                .from(spec.table())
                .where(condition)
                .orderBy(spec.id())
                .limit(limit)
                .fetch(row -> mapRow(row, spec, subjectType));
    }

    /** 租户收窄：非跨校时领域已保证 filter == {tenantId}；跨校是显式授权集合（端口 record 校验）。 */
    private static Condition tenantPredicate(TenantScoped scope, SubjectSpec spec) {
        return spec.tenantId().in(scope.tenantFilter());
    }

    private static Condition timeWindow(SubjectSpec spec, Instant from, Instant to) {
        Condition condition = DSL.trueCondition();
        if (from != null) {
            condition = condition.and(spec.createdAt().ge(LocalDateTime.ofInstant(from, ZoneOffset.UTC)));
        }
        if (to != null) {
            condition = condition.and(spec.createdAt().lt(LocalDateTime.ofInstant(to, ZoneOffset.UTC)));
        }
        return condition;
    }

    private AdminRow mapRow(Record row, SubjectSpec spec, String subjectType) {
        PublicId recordId = PublicId.of(UuidBytes.fromBytes(Objects.requireNonNull(row.get(spec.id()), "id")));
        List<AdminField> fields = new ArrayList<>();
        for (FieldProjection projection : spec.projections()) {
            if (projection.masked()) {
                // 密文/PII 列不进投影，这里只登记"该字段存在且已脱敏"
                fields.add(new AdminField(projection.name(), "[MASKED]", true));
                continue;
            }
            Object value = row.get(projection.field());
            fields.add(new AdminField(projection.name(), value == null ? null : String.valueOf(value),
                    false));
        }
        return new AdminRow(subjectType, recordId,
                Objects.requireNonNull(row.get(spec.tenantId()), "tenant_id"),
                String.valueOf(row.get(spec.state())),
                toInstant(row.get(spec.createdAt())), List.copyOf(fields));
    }

    private static Instant toInstant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static SubjectSpec spec(String subjectType) {
        SubjectSpec spec = SUBJECTS.get(subjectType);
        if (spec == null) {
            throw ErrorCode.VALIDATION_FAILED.of("未登记的管理端 subjectType: " + subjectType
                    + "，可用: " + SUBJECTS.keySet());
        }
        return spec;
    }
}

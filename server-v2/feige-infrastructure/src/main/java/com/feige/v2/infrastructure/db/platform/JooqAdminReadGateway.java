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

    /** 主域 subject 的投影列（契约字段名直接做字段表键名，交付层映射一一对应）。 */
    private static final Field<String> F_NAME = field(name("name"), String.class);
    private static final Field<Integer> F_SORT_ORDER = field(name("sort_order"), Integer.class);
    private static final Field<Integer> F_ACTIVE = field(name("active"), Integer.class);
    private static final Field<String> F_CODE = field(name("code"), String.class);
    private static final Field<String> F_SLUG = field(name("slug"), String.class);
    private static final Field<Integer> F_VERSION = field(name("version"), Integer.class);
    private static final Field<java.math.BigDecimal> F_CREDIT = field(name("credit"), java.math.BigDecimal.class);
    private static final Field<LocalDateTime> F_START_AT = field(name("start_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> F_END_AT = field(name("end_at"), LocalDateTime.class);
    private static final Field<java.math.BigDecimal> F_FEE = field(name("fee_minor"), java.math.BigDecimal.class);
    private static final Field<String> F_CURRENCY = field(name("currency"), String.class);
    private static final Field<byte[]> F_COURSE_ID = field(name("course_id"), byte[].class);
    private static final Field<byte[]> F_ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<LocalDateTime> F_PUBLISH_AT = field(name("publish_at"), LocalDateTime.class);
    /** board 无 state 列：active 位即上下架状态（1=ACTIVE）。 */
    private static final Field<String> BOARD_STATE =
            DSL.field("case when active = 1 then 'ACTIVE' else 'INACTIVE' end", String.class);

    private static final Map<String, SubjectSpec> SUBJECTS = buildSubjects();

    private static Map<String, SubjectSpec> buildSubjects() {
        // FEEDBACK_TICKET 的 contact_ciphertext 永远不进 SELECT；以 masked 占位行登记给导出门禁核对
        return Map.ofEntries(
                Map.entry("FEEDBACK_TICKET", new SubjectSpec(table(name("feedback_ticket")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_KIND, "kind", false),
                                new FieldProjection(null, "contact_ciphertext", true)))),
                Map.entry("ANNOUNCEMENT", new SubjectSpec(table(name("announcement")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false)))),
                Map.entry("AD_SLOT", new SubjectSpec(table(name("ad_slot")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_PLACEMENT, "placement", false)))),
                Map.entry("COURSE_RATING", new SubjectSpec(table(name("course_rating")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_SCORE, "score", false)))),
                Map.entry("COURSE_MATERIAL", new SubjectSpec(table(name("course_material")), F_ID, F_TENANT, NO_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false)))),
                // ---- 管理端主域路由（小写键 = 控制器传入的 subjectType，见 V2AdminReadController）----
                Map.entry("board", new SubjectSpec(table(name("board")), F_ID, F_TENANT, BOARD_STATE,
                        F_CREATED, List.of(new FieldProjection(F_NAME, "name", false),
                                new FieldProjection(F_SORT_ORDER, "sortIndex", false),
                                new FieldProjection(F_CODE, "code", false)))),
                Map.entry("announcement", new SubjectSpec(table(name("announcement")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false),
                                new FieldProjection(F_PUBLISH_AT, "publishedAt", false),
                                new FieldProjection(field(name("expire_at"), LocalDateTime.class),
                                        "offlineAt", false)))),
                Map.entry("page", new SubjectSpec(table(name("page_template")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_SLUG, "key", false),
                                new FieldProjection(F_NAME, "name", false),
                                new FieldProjection(field(name("version"), Integer.class), "version", false)))),
                Map.entry("activity", new SubjectSpec(table(name("activity")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false),
                                new FieldProjection(F_START_AT, "startsAt", false),
                                new FieldProjection(F_END_AT, "endsAt", false),
                                new FieldProjection(field(name("capacity"), Integer.class), "capacity", false),
                                new FieldProjection(field(name("fee_minor"), Long.class), "ticketAmountMinor", false),
                                new FieldProjection(F_CURRENCY, "currency", false)))),
                Map.entry("course", new SubjectSpec(table(name("course")), F_ID, F_TENANT, NO_STATE,
                        F_CREATED, List.of(new FieldProjection(F_CODE, "code", false),
                                new FieldProjection(F_NAME, "name", false),
                                new FieldProjection(F_CREDIT, "credit", false)))),
                Map.entry("rating", new SubjectSpec(table(name("course_rating")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_SCORE, "score", false),
                                new FieldProjection(F_COURSE_ID, "targetId", false),
                                new FieldProjection(field(name("account_id"), byte[].class),
                                        "raterUserId", false)))),
                Map.entry("feedback", new SubjectSpec(table(name("feedback_ticket")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_KIND, "category", false),
                                new FieldProjection(field(name("account_id"), byte[].class),
                                        "submitterUserId", false)))),
                // 订单 = 二手 ⋃ 跑腿 双表联合派生表（bizType 区分来源）；列名与契约 AdminOrderRecord 对齐
                Map.entry("order", new SubjectSpec(
                        table("(select id, tenant_id, order_state as state, amount_minor, currency,"
                                + " created_at, buyer_id as buyer_user_id, seller_id as seller_user_id,"
                                + " cast(null as binary(16)) as rider_user_id, 'SECONDHAND' as biz_type"
                                + " from secondhand_order"
                                + " union all"
                                + " select id, tenant_id, order_state as state, fee_minor as amount_minor,"
                                + " currency, created_at, requester_id as buyer_user_id,"
                                + " cast(null as binary(16)) as seller_user_id, rider_id as rider_user_id,"
                                + " 'ERRAND' as biz_type"
                                + " from errand_order) ord"),
                        field(name("ord", "id"), byte[].class),
                        field(name("ord", "tenant_id"), Long.class),
                        field(name("ord", "state"), String.class),
                        field(name("ord", "created_at"), LocalDateTime.class),
                        List.of(new FieldProjection(field(name("ord", "biz_type"), String.class),
                                        "bizType", false),
                                new FieldProjection(field(name("ord", "amount_minor"), Long.class),
                                        "amountMinor", false),
                                new FieldProjection(field(name("ord", "currency"), String.class),
                                        "currency", false),
                                new FieldProjection(field(name("ord", "buyer_user_id"), byte[].class),
                                        "buyerUserId", false),
                                new FieldProjection(field(name("ord", "seller_user_id"), byte[].class),
                                        "sellerUserId", false),
                                new FieldProjection(field(name("ord", "rider_user_id"), byte[].class),
                                        "riderUserId", false)))),
                Map.entry("user", new SubjectSpec(table(name("account")), F_ID,
                        field(name("home_school_id"), Long.class), field(name("status"), String.class),
                        F_CREATED, List.of(new FieldProjection(field(name("display_name"), String.class),
                                "nickname", false),
                                new FieldProjection(field(name("phone_hmac_index"), String.class), "phone", true),
                                // 角色在本校的有效成员关系（多条取最早授予）；子查询列须带表限定名
                                new FieldProjection(DSL.field("(select m.role from tenant_membership m"
                                        + " where m.account_id = account.id"
                                        + " and m.tenant_id = account.home_school_id"
                                        + " and m.revoked_at is null order by m.granted_at limit 1)",
                                        String.class), "role", false)))),
                Map.entry("content", new SubjectSpec(table(name("content")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_KIND, "kind", false),
                                new FieldProjection(F_TITLE, "title", false),
                                new FieldProjection(field(name("author_id"), byte[].class), "authorId", false),
                                new FieldProjection(field(name("submitted_at"), LocalDateTime.class),
                                        "submittedAt", false),
                                new FieldProjection(field(name("board_id"), byte[].class), "boardId", false)))));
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
            if (value instanceof byte[] bytes) {
                // BINARY(16) 主键列投影为 UUID 字符串（PublicId 线格式），而不是 JDBC 的字节串
                value = com.feige.v2.infrastructure.db.UuidBytes.fromBytes(bytes).toString();
            }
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

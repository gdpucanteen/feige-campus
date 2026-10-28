package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.AdminPushTargetGateway;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 运营推送目标枚举（{@code account} LEFT JOIN {@code user_points}）。
 *
 * <p>口径：只数有效账号（status=ACTIVE 未删除）且必须有归属学校（home_school_id 非空——
 * 通知事实 tenant_id 落不下来的账号没法收）。游标按账号 id 升序 keyset 翻页：
 * {@code account.id > :cursor}。
 *
 * <p>活跃度分层按 user_points.total_points 划档（与 GrowthLevel 档位对齐）：
 * NEW < 100 / ACTIVE 100..999 / LOYAL >= 1000；没有积分行的账号按 0 分计入 NEW。
 *
 * <p>restrictTenantId 与 schoolIds 互斥收窄：校级管理员任务走 restrictTenantId（本校全部）；
 * 平台管理员 SCHOOLS 任务走 schoolIds 集合。两者同现时先收本校（应用层不会发这种组合）。
 */
public final class JooqAdminPushTargetGateway implements AdminPushTargetGateway {

    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Table<?> POINTS = table(name("user_points"));
    private static final Field<byte[]> A_ID = field(name("account", "id"), byte[].class);
    private static final Field<Long> A_SCHOOL = field(name("account", "home_school_id"), Long.class);
    private static final Field<String> A_STATUS = field(name("account", "status"), String.class);
    private static final Field<Object> A_DELETED = field(name("account", "deleted_at"), Object.class);
    private static final Field<Long> P_POINTS = field(name("user_points", "total_points"), Long.class);

    private final DSLContext dsl;

    public JooqAdminPushTargetGateway(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<Recipient> listBatch(Filter filter, PublicId cursorAccount, int limit) {
        List<Condition> conditions = baseConditions(filter, cursorAccount);
        return dsl.select(A_ID, A_SCHOOL)
                .from(ACCOUNT)
                .leftJoin(POINTS).on(field(name("user_points", "account_id")).eq(A_ID))
                .where(conditions)
                .orderBy(A_ID.asc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public long estimate(Filter filter) {
        List<Condition> conditions = baseConditions(filter, null);
        Long count = dsl.selectCount()
                .from(ACCOUNT)
                .leftJoin(POINTS).on(field(name("user_points", "account_id")).eq(A_ID))
                .where(conditions)
                .fetchOne(0, long.class);
        return count == null ? 0L : count;
    }

    private List<Condition> baseConditions(Filter filter, PublicId cursorAccount) {
        List<Condition> conditions = new ArrayList<>();
        conditions.add(A_STATUS.eq("ACTIVE"));
        conditions.add(A_DELETED.isNull());
        conditions.add(A_SCHOOL.isNotNull());
        if (filter.restrictTenantId() != null) {
            conditions.add(A_SCHOOL.eq(filter.restrictTenantId()));
        } else if (!filter.schoolIds().isEmpty()) {
            conditions.add(A_SCHOOL.in(filter.schoolIds()));
        }
        if (!filter.tiers().isEmpty()) {
            conditions.add(tierCondition(filter.tiers()));
        }
        if (cursorAccount != null) {
            conditions.add(A_ID.greaterThan(bytes(cursorAccount)));
        }
        return conditions;
    }

    /** 分层谓词：多档取并集；无积分行按 0 分。 */
    private Condition tierCondition(Set<String> tiers) {
        Field<Long> points = org.jooq.impl.DSL.coalesce(P_POINTS, 0L);
        Condition combined = null;
        for (String tier : tiers) {
            Condition bucket = switch (tier) {
                // 与 GrowthLevel 档位对齐：100 / 1000 两条分界
                case "NEW" -> points.lessThan(100L);
                case "ACTIVE" -> points.greaterOrEqual(100L).and(points.lessThan(1000L));
                case "LOYAL" -> points.greaterOrEqual(1000L);
                default -> throw new IllegalArgumentException("未知用户分层: " + tier);
            };
            combined = combined == null ? bucket : combined.or(bucket);
        }
        return Objects.requireNonNull(combined, "tiers");
    }

    private Recipient map(Record row) {
        return new Recipient(id(row.get(A_ID)),
                row.get(A_SCHOOL));
    }
}

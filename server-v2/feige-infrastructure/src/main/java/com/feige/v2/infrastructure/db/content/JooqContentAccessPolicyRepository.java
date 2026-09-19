package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentValues.requireColumn;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireInstant;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.content.domain.SchoolAccessPolicy;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.kernel.error.ErrorCode;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * V9 {@code school_access_policy} 的 jOOQ 读取实现。
 *
 * <p>只读：策略的写入方是身份上下文（变更同时落 {@code access_policy_change} 追溯表），
 * 内容侧按端口契约只消费<b>当前</b>策略——快照里的 policyVersion 只用于缓存 key 与
 * "是否需要重算"，不作为判定依据。无记录时端口 default 方法回退
 * {@link SchoolAccessPolicy#off}（缺配置不得变成全站拒绝），本类不重复实现。
 *
 * <p>表是 GLOBAL 分类（学校即租户本身），主键 {@code school_id} 就是端口的 tenantId。
 */
public final class JooqContentAccessPolicyRepository implements AccessPolicyRepository {

    private static final Table<?> POLICY = table(name("school_access_policy"));
    private static final Field<Long> SCHOOL_ID = field(name("school_access_policy", "school_id"), Long.class);
    private static final Field<String> MODE = field(name("school_access_policy", "mode"), String.class);
    private static final Field<Long> POLICY_VERSION =
            field(name("school_access_policy", "policy_version"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("school_access_policy", "updated_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqContentAccessPolicyRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<SchoolAccessPolicy> findPolicy(long tenantId) {
        Record row = dsl.select(MODE, POLICY_VERSION, UPDATED_AT)
                .from(POLICY)
                .where(SCHOOL_ID.eq(tenantId))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new SchoolAccessPolicy(tenantId,
                modeOf(row.get(MODE), tenantId),
                requireColumn(row.get(POLICY_VERSION), "policy_version", "访问策略", tenantId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "访问策略", tenantId)));
    }

    /** 库里的脏值必须可定位：未知 mode 不能静默当 OFF（那会把闸门学校当成不设防学校）。 */
    private static SchoolAccessPolicyMode modeOf(String raw, long tenantId) {
        try {
            return SchoolAccessPolicyMode.valueOf(requireColumn(raw, "mode", "访问策略", tenantId));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("学校 " + tenantId + " 的访问策略 mode 列含未知枚举值: " + raw, ex);
        }
    }
}

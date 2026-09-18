package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 管理后台列表/统计/导出的数据端口（各上下文的 jOOQ 实现）。
 *
 * <p>本端口的**每一个方法都必须携带** {@link TenantScoped}：实现方在 SQL 层加
 * {@code tenant_id IN (...)} 收窄，平台侧不允许"先取全量再在内存里筛"。
 * 需要跨校聚合时不走本端口，而走 {@link CrossTenantReadGateway}（CROSS_TENANT_READ_MODEL）。
 */
public interface AdminReadGateway {

    CursorPage<AdminRow> list(TenantScoped scope, String subjectType, PublicId cursor, int limit);

    /** 统计：按租户分组返回，绝不允许返回未收窄的总量。 */
    List<AdminStatRow> stats(TenantScoped scope, String subjectType, Instant from, Instant to);

    /** 导出批次读取：实现必须按 scope 收窄并只回脱敏后的字段。 */
    List<AdminRow> exportBatch(TenantScoped scope, String subjectType, PublicId cursor, int limit);

    /**
     * 已收窄的查询范围。
     *
     * @param tenantId        当前安全租户（写路径与本校读路径的唯一依据）
     * @param tenantFilter    SQL 收窄用的租户集合；对校级管理员恒为 {@code {tenantId}}
     * @param crossTenant     是否为显式授权的跨校读取（只允许 PLATFORM_ADMIN，必须落审计）
     * @param requestedBy     操作者
     */
    record TenantScoped(long tenantId, List<Long> tenantFilter, boolean crossTenant, PublicId requestedBy) {

        public TenantScoped {
            tenantFilter = tenantFilter == null ? List.of() : List.copyOf(tenantFilter);
            if (tenantFilter.isEmpty()) {
                throw new IllegalArgumentException("管理端查询必须给出租户收窄集合，禁止无条件读取");
            }
            if (!crossTenant && !(tenantFilter.size() == 1 && tenantFilter.get(0) == tenantId)) {
                throw new IllegalArgumentException("非跨校读取的收窄集合只能是当前租户自身");
            }
        }

        /** 校级管理员：强制本校，忽略任何外部传入的 schoolId。 */
        public static TenantScoped self(long tenantId, PublicId requestedBy) {
            return new TenantScoped(tenantId, List.of(tenantId), false, requestedBy);
        }

        public boolean contains(long schoolId) {
            return tenantFilter.contains(schoolId);
        }
    }

    /**
     * 管理端列表行。
     *
     * @param fields 已按 PII 规则脱敏的字段；{@code masked=true} 的字段值不可逆
     */
    record AdminRow(String subjectType, PublicId recordId, long tenantId, String state,
                    Instant createdAt, List<AdminField> fields) {

        public AdminRow {
            fields = fields == null ? List.of() : List.copyOf(fields);
        }

        public List<String> maskedFieldNames() {
            return fields.stream().filter(AdminField::masked).map(AdminField::name).toList();
        }
    }

    record AdminField(String name, String value, boolean masked) {
    }

    record AdminStatRow(long tenantId, String subjectType, String metric, long value) {
    }
}

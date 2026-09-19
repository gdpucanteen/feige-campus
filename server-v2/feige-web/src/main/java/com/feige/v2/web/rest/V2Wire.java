package com.feige.v2.web.rest;

/**
 * 契约 {@code TenantId} 的线上形态：十进制字符串。
 *
 * <p>取值域是数值（{@code ActiveTenant.tenantId()} 是 long、{@code school.id} 是 BIGINT），
 * 但一律以字符串出 JSON——JSON number 是 IEEE-754 双精度，超过 2^53 的学校 ID 会在前端
 * {@code JSON.parse} 时静失真，且 {@code 101 === "101"} 这类比较会莫名失败。
 * 契约里 21 处 {@code tenantId} 全部引用 {@code TenantId}（string），没有一处是 integer，
 * 所以视图记录一律声明 {@code String tenantId}：让编译器替新代码把关，而不是靠注解约定。
 *
 * <p>只对"学校/租户 ID"这一个语义做字符串化：其它 int64（计数、金额分、版本）按契约保持数值，
 * 否则前端拿到满屏字符串反而更糟。
 */
public final class V2Wire {

    private V2Wire() {
    }

    public static String tenant(long tenantId) {
        return Long.toString(tenantId);
    }

    /** 平台级审计行的 tenant_id 可为空（跨校动作没有归属学校），空值原样传下去由 {@code non_null} 省略。 */
    public static String tenant(Long tenantId) {
        return tenantId == null ? null : Long.toString(tenantId);
    }
}

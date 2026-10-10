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

    /**
     * {@code TenantId} 线格式 → 服务端 long（{@link #tenant(long)} 的反向）。
     *
     * <p>路径/查询参数上收的租户标识必须是这一形：非法值按 VALIDATION_FAILED 判 400，
     * 而不是让 {@code NumberFormatException} 冒成 500；19 位以上溢出的十进制串同样拒。
     */
    public static long tenantId(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (!trimmed.matches("[0-9]{1,19}")) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("租户标识必须是十进制整数字符串");
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException overflow) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("租户标识超出可表示范围");
        }
    }

    /**
     * 契约 {@code Rating.scoreBps} 的口径：评分 ×1000 的整数（4.5 → 4500），禁止浮点上线。
     *
     * <p>放在这里而不是各控制器各写一遍：评价列表走通用读模型、处置详情走领域对象，两条路都在发同一枚
     * 契约格，倍数写岔过一次（×10000 那条把 4.5 星发成 45000，越过契约的 {@code maximum: 10000}，
     * 前端 {@code formatBps(x, 1000)} 就把它显示成 45.0 分）。值域闸判得出"越界没有"，判不出"两处同不同"。
     */
    public static Long scoreBps(java.math.BigDecimal score) {
        return score == null ? null
                : score.movePointRight(3).stripTrailingZeros().longValueExact();
    }

    /**
     * 契约 {@code Course.creditBps} 的口径：学分 ×100 的整数（3.50 → 350），禁止小数上线。
     *
     * <p>与 {@link #scoreBps} 同族、同一理由：列是 {@code DECIMAL(4,2) NULL}，契约写的是
     * {@code 学分×100 / maximum: 2000}，而这一度按 ×10000 折——"基点"那个说法是交付层自造的，
     * 契约里没有那一句话，于是 3.00 学分的课在页面上读成 300.0（前端 {@code formatBps(x, 100)}
     * 与它的样例都是 ×100）。
     */
    public static Integer creditBps(java.math.BigDecimal credit) {
        return credit == null ? null : credit.movePointRight(2).stripTrailingZeros().intValueExact();
    }
}

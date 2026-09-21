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

    CursorPage<AdminRow> list(TenantScoped scope, String subjectType, PublicId cursor, int limit,
                              AdminFilter filter);

    /**
     * 列表过滤条件；{@code null} 值 = 该参数不参与查询。<b>端口故意不给"无过滤"留默认重载</b>：
     * 新调用方漏传过滤器应当是编译错误，而不是又一次"契约收了参数、SQL 把它丢了"——
     * 那种缺席在 C4 之前是管理端列表的常态（能力登记表里那八条 {@code filter} 登记就是它）。
     *
     * <p>{@code state} 能否生效由网关按 subject 判定：只有该 subject 的 state 是真实列时才落进
     * WHERE；{@code board}（由 active 位推导）与 {@code course}（表上没有该列）拿到非空 state 会
     * <b>响亮拒绝</b>，绝不静默返回全量。列表页按"服务端筛没筛"决定要不要撤掉本地筛选，
     * 静默忽略等于造出一个"看起来在筛"的假页面。
     */
    record AdminFilter(String state) {

        public static AdminFilter none() {
            return new AdminFilter(null);
        }
    }

    /**
     * 已登记的 subjectType 全集。
     *
     * <p>它存在的理由是<b>把真库遍历的分母交给注册表本身</b>：新增一个 subject 只要进了注册表，
     * 就会被 {@code AdminReadModelIT} 的遍历用例在真 MySQL 上 SELECT 一次。列名写错、投影了表里
     * 根本没有的列（{@code board}/{@code activity}/{@code ad_slot} 都无 {@code created_at}，
     * 早期版本照抄了别的 subject 的投影 ⇒ 三条管理端路由一上真库就 500，而所有 mock 测试全绿）
     * 都会当场翻红，而不是靠人记得补测试。
     */
    java.util.Set<String> subjectTypes();

    /**
     * 统计总览：返回的行以 {@code metric} 命名（契约 {@code StatMetrics} 的七个属性名），
     * 而不是"某个 subject 的行数"。
     *
     * <p>为什么单开一个方法而不是复用 {@link #stats}：{@code stats} 的形状是"一张表 GROUP BY
     * tenant_id 数行"，把 {@code gmvAmountMinor} 这种跨表求和与"存量 vs 窗口内新增"两种口径
     * 硬塞进去，只会得到一个谁也不敢信的数字。原先 {@code GET /admin/stats/overview} 走的正是
     * {@code stats(scope, "overview", ...)}——{@code "overview"} 从来没登记过，所以那条路由
     * 在真库上必然 {@code VALIDATION_FAILED}（mock 测试把它读成绿灯）。
     *
     * @param from 窗口起点（含）；只作用于"新增/成交/退款"这类流水口径
     * @param to   窗口终点（不含）
     */
    List<AdminStatRow> overviewMetrics(TenantScoped scope, Instant from, Instant to);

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
     * @param createdAt 该行的创建时刻；{@code null} = 这个 subject 根本没有"什么时候建的"这个事实
     *                  （{@code board}/{@code activity}/{@code ad_slot} 三张表无 {@code created_at} 列）。
     *                  调用方不得把它当时间渲染——契约里那三条响应本来就不声明该字段。
     * @param fields    已按 PII 规则脱敏的字段；{@code masked=true} 的字段值不可逆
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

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
     * 列表过滤条件；{@code null}/空白 值 = 该参数不参与查询。<b>端口故意不给"无过滤"留默认重载</b>：
     * 新调用方漏传过滤器应当是编译错误，而不是又一次"契约收了参数、SQL 把它丢了"——
     * 那种缺席在 C4 之前是管理端列表的常态（能力登记表里那八条 {@code filter} 登记就是它）。
     *
     * <p>四个分量各自能否生效由网关按 subject 判定，判定的依据是<b>这一格有没有事实源</b>：
     * <ul>
     *   <li>{@code state}：只有该 subject 的 state 是真实列（或联合派生表里真投影出来的列）时才下推。
     *       {@code board}（由 active 位推导）与 {@code course}（表上没有该列）拿到非空 state 会
     *       <b>响亮拒绝</b>，绝不静默返回全量；</li>
     *   <li>{@code keyword}：只在登记了可搜列的 subject 上生效，且搜的是明文列。
     *       密文/掩码列（{@code detail_ciphertext}、{@code phone_hmac_index}）根本不在可搜列里——
     *       按 HMAC 索引做前缀 LIKE 会把"猜完整手机号"变成一次可查询的枚举；</li>
     *   <li>{@code bizType}：只有该 subject 真有一列区分业务来源时生效（{@code order} 的联合表用
     *       {@code biz_type} 常量列）；</li>
     *   <li>{@code reviewOnly}：只有该 subject 有"待处理队列"这个事实（{@code content} 的
     *       {@code state = UNDER_REVIEW}）时生效，其他 subject 拿到 {@code true} 同样响亮拒绝：
     *       收下却不过滤等于让管理员以为队列已被筛过。</li>
     *   <li>{@code verification}：只有 {@code user} 登记了它，而且它<strong>不是任何一列</strong>——
     *       是 {@code student_verification} 的跨表推导值（规则写在
     *       {@code JooqAdminReadGateway#ACCOUNT_VERIFICATION}：本校 + 最新一条，平手按 id 裁决，
     *       无记录 = UNVERIFIED）。内容侧的作者快照用的是同一张表，但今天缺那半截平手裁决，
     *       两处暂未同一条（台账 §70.7 登记为未决口径）。
     *       没有这一格的 subject 拿到非空值照样响亮拒绝。</li>
     * </ul>
     *
     * <p>取值域由调用方（Web 边界）先把关：{@code AdminStateVocabulary} 按 subject 列出该列真能写的值，
     * 域外的值在进 SQL 之前就成了 400。网关只保证"筛不中就是空集"，不保证"进来的值有意义"——
     * 把编造的状态值筛成空页，和把它收下当没看见，是同一件事的两种做法。
     */
    record AdminFilter(String state, String keyword, String bizType, Boolean reviewOnly, String verification,
                       String authorId, Boolean freeGift, Instant feedbackOverdueAt, Instant resolutionOverdueAt,
                       Instant createdFrom, Instant createdTo, String contentKind, Boolean pinned,
                       String machineDecision) {

        /** 旧九参形状（其它队列与既有调用方保持不变）。 */
        public AdminFilter(String state, String keyword, String bizType, Boolean reviewOnly, String verification,
                           String authorId, Boolean freeGift, Instant feedbackOverdueAt,
                           Instant resolutionOverdueAt) {
            this(state, keyword, bizType, reviewOnly, verification, authorId, freeGift,
                    feedbackOverdueAt, resolutionOverdueAt, null, null, null, null, null);
        }

        public AdminFilter(String state, String keyword, String bizType, Boolean reviewOnly, String verification,
                           String authorId, Boolean freeGift) {
            this(state, keyword, bizType, reviewOnly, verification, authorId, freeGift, null, null);
        }

        public static AdminFilter none() {
            return new AdminFilter(null, null, null, null, null, null);
        }

        /** 只按 state 筛的简写：五条只声明了这一个参数的路由仍在用。 */
        public AdminFilter(String state) {
            this(state, null, null, null, null, null);
        }

        /** 认证维度只有 user 路由会传；其余调用方用这一支，不必在每个调用点补一枚 null。 */
        public AdminFilter(String state, String keyword, String bizType, Boolean reviewOnly) {
            this(state, keyword, bizType, reviewOnly, null, null);
        }

        public AdminFilter(String state, String keyword, String bizType, Boolean reviewOnly, String verification) {
            this(state, keyword, bizType, reviewOnly, verification, null, null);
        }

        public AdminFilter(String state, String keyword, String bizType, Boolean reviewOnly, String verification,
                           String authorId) {
            this(state, keyword, bizType, reviewOnly, verification, authorId, null);
        }

        public AdminFilter {
            reviewOnly = Boolean.TRUE.equals(reviewOnly) ? Boolean.TRUE : null;
            authorId = authorId == null || authorId.isBlank() ? null : authorId.trim();
            contentKind = contentKind == null || contentKind.isBlank() ? null : contentKind.trim();
            machineDecision = machineDecision == null || machineDecision.isBlank()
                    ? null : machineDecision.trim();
        }

        public boolean hasState() {
            return state != null && !state.isBlank();
        }

        public boolean hasKeyword() {
            return keyword != null && !keyword.isBlank();
        }

        public boolean hasBizType() {
            return bizType != null && !bizType.isBlank();
        }

        public boolean hasVerification() {
            return verification != null && !verification.isBlank();
        }

        public boolean hasAuthorId() {
            return authorId != null && !authorId.isBlank();
        }

        public boolean hasContentKind() {
            return contentKind != null && !contentKind.isBlank();
        }

        public boolean hasMachineDecision() {
            return machineDecision != null && !machineDecision.isBlank();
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

    /**
     * 待办队列计数（V69，存量口径不看时间窗）：运营概况/数据看板的"每个队列还有多少条"一格。
     * 名字与契约 {@code AdminStatsOverview.queues} 一一对应；实现必须在 SQL 内收窄到 scope。
     */
    QueuesOverview queueOverview(TenantScoped scope, Instant now);

    /**
     * 运营驾驶舱的存量事实（契约 {@code AdminOpsSnapshot}）：在售商品数与挂牌均价、
     * 跑腿待接单数、当日活跃去重账号数（DAU）。
     *
     * <p>为什么单开一格而不是塞进 {@link #queueOverview}：这三枚不是"待我审的东西"，
     * 而是"经营盘子在转什么"——在售/待接单是供给侧的存量，DAU 是需求侧的当日事实，
     * 与待办队列混在一张卡里会让"没人接单"和"没人审"看起来是一类问题。
     *
     * @param dayStart 当日（UTC）00:00 的绝对时刻，用于 DAU 口径；其余三枚不看时间窗
     */
    OpsSnapshot opsSnapshot(TenantScoped scope, Instant dayStart);

    /** @param avgOnSalePriceMinor 在售挂牌均价（分）；无在售商品时为 null（不编 0） */
    record OpsSnapshot(long onSaleListingCount, Long avgOnSalePriceMinor, long pendingErrandAcceptCount,
                       long todayActiveUserCount) {
    }

    /**
     * 按天时间序列（V69，[from,to) 窗口，UTC 日界）：运营概况/数据看板的趋势图数据源。
     * 没有事实的日期不出行（前端按日期轴补零），一行一个自然日一个指标。
     */
    List<DailySeriesRow> dailySeries(TenantScoped scope, Instant from, Instant to);

    /** @param date UTC 自然日（yyyy-MM-dd） */
    record DailySeriesRow(String date, String metric, long value) {
    }

    /**
     * 留存队列（运营报表扩展）：以 device_session 反推每日 DAU 队列（去重 account_id），
     * 计算次日与第 7 日留存。cohortDate+7 仍在未来时 retainedDay7 为 null。
     *
     * @param cohortFrom 队列起点（含，UTC 日）
     * @param to         窗口终点（不含，UTC）；第 7 日判定会自然延伸到 to+7d
     */
    List<RetentionCohortRow> retentionCohorts(TenantScoped scope, Instant cohortFrom, Instant to);

    /** @param retainedDay7 第 7 日留存数；队列未成熟（cohortDate+7 在未来）时为 null */
    record RetentionCohortRow(String cohortDate, long cohortSize, long retainedNextDay, Long retainedDay7) {
    }

    /**
     * 八个待办队列的存量计数（V69 + 2026-10-30 救援任务 + V129 审批中心）。
     * {@code overdueContentCount} 是 UNDER_REVIEW 且 review_due_at 已过的子集——
     * "待审核"与"已超时"是包含关系，页面分别渲染，不在这里合并。
     */
    record QueuesOverview(long pendingContentCount, long overdueContentCount, long pendingReportCount,
                          long pendingVerificationCount, long pendingSecondhandReviewCount,
                          long openFeedbackCount, long openRescueTaskCount, long pendingApprovalCount,
                          long staleFeedbackCount) {
    }

    /**
     * 二手交易转化漏斗（M3）：窗口内四步各自发生的独立事实数。
     *
     * <p>四个数不是同一批商品的逐步留存（发布不会等于下单），页面只展示步骤间转化率；
     * 软删商品仍计入发布——发布是已发生事实，不因后来下架而消失。
     */
    record FunnelStats(long listingCreatedCount, long orderCreatedCount, long orderPaidCount,
                       long orderCompletedCount, long errandOrderCreatedCount, long errandOrderAcceptedCount,
                       long errandOrderDeliveredCount, long errandOrderCompletedCount) {
    }

    /** 转化漏斗：时间窗与 {@link #overviewMetrics} 同一口径（UTC [from,to)）。 */
    FunnelStats funnel(TenantScoped scope, Instant from, Instant to);

    record SecondhandEfficiency(long matureListingCount, long immatureListingCount, long soldWithinSevenDaysCount,
                                long completedListingCount, Long medianCompletionSeconds,
                                long fullyRefundedOrderCount) {
    }

    record SecondhandEfficiencyFilter(String category, String tradeMode, PublicId campusId) {
        public SecondhandEfficiencyFilter(String category, String tradeMode) {
            this(category, tradeMode, null);
        }

        public static SecondhandEfficiencyFilter all() {
            return new SecondhandEfficiencyFilter(null, null);
        }
    }

    default SecondhandEfficiency secondhandEfficiency(TenantScoped scope, Instant from, Instant asOf) {
        return secondhandEfficiency(scope, from, asOf, SecondhandEfficiencyFilter.all());
    }

    SecondhandEfficiency secondhandEfficiency(TenantScoped scope, Instant from, Instant asOf,
                                              SecondhandEfficiencyFilter filter);

    record SecondhandCompletionGroup(String deliveryMode, String paymentChannel, long paidOrderCount,
                                     long giftOrderCount, long fullyRefundedOrderCount, long testOrderCount) {
        public SecondhandCompletionGroup(String deliveryMode, String paymentChannel, long paidOrderCount,
                                        long giftOrderCount, long fullyRefundedOrderCount) {
            this(deliveryMode, paymentChannel, paidOrderCount, giftOrderCount, fullyRefundedOrderCount, 0);
        }
    }

    List<SecondhandCompletionGroup> secondhandCompletionGroups(TenantScoped scope, Instant from, Instant asOf);

    default List<SecondhandCompletionGroup> secondhandCompletionGroups(
            TenantScoped scope, Instant from, Instant asOf, PublicId campusId) {
        if (campusId != null) throw new UnsupportedOperationException("secondhand completion campus filter");
        return secondhandCompletionGroups(scope, from, asOf);
    }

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

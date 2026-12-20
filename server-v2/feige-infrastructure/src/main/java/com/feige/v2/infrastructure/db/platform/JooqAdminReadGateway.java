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
import com.feige.v2.infrastructure.db.content.ContentReviewSlaSql;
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
            /** 可以没有：{@code board}/{@code activity}/{@code ad_slot} 这三张表根本没有创建时刻列， */
            Field<LocalDateTime> createdAt,
            List<FieldProjection> projections) {

        Field<?>[] selectColumns() {
            List<Field<?>> columns = new ArrayList<>();
            columns.add(id);
            columns.add(tenantId);
            columns.add(state);
            // 无创建时刻列的 subject 投影 null 而不是造一个假时间：视图侧本来就不下发 createdAt，
            // 把它塞进 SELECT 会让整条查询在真库上 "Unknown column" —— 那是一条 500 的列表路由。
            if (createdAt != null) {
                columns.add(createdAt);
            }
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
    private static final Field<LocalDateTime> FEEDBACK_RESPONSE_DEADLINE = FeedbackSlaSql.RESPONSE_DEADLINE;
    private static final Field<LocalDateTime> FEEDBACK_RESOLUTION_DEADLINE = FeedbackSlaSql.RESOLUTION_DEADLINE;
    private static final Field<LocalDateTime> FEEDBACK_REPLIED_AT = FeedbackSlaSql.REPLIED_AT;
    private static final Field<String> F_KIND = field(name("kind"), String.class);
    private static final Field<String> F_OUTCOME = field(name("outcome"), String.class);
    private static final Field<String> F_TITLE = field(name("title"), String.class);
    private static final Field<String> F_PLACEMENT = field(name("placement"), String.class);
    private static final Field<java.math.BigDecimal> F_SCORE =
            field(name("score"), java.math.BigDecimal.class);
    private static final Field<String> NO_STATE = DSL.val("-");
    /** 无创建时刻列的 subject 用这个：既不投影该列，也不接受按时间窗统计（见 timeWindow）。 */
    private static final Field<LocalDateTime> NO_CREATED = null;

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

    /**
     * 账号在本校的认证状态：{@code account} 上没有这一列，它是 {@code student_verification} 的推导值——
     * 取该账号在该校最新一次提交的记录（{@code applied_at} 最大）的状态，没有记录就是 UNVERIFIED。
     *
     * <p>{@code sv.id desc} 不是可有可无的修饰，是<b>这一格能同时出现在 SELECT 与 WHERE 的前提</b>：
     * 同一条表达式在同一条语句里求值两次，MySQL 对每次求值各挑一行。只写 {@code applied_at desc} 时，
     * 同秒提交的两条记录（先 PENDING、审核后又落一条 VERIFIED，两行的 {@code applied_at} 完全可以相同）
     * 会让 WHERE 认其中一条、SELECT 认另一条——筛出来"已认证"的那些人，行里却写着"待审核"，
     * 页面自相矛盾而且换个执行计划就换个样子。加上 {@code id} 平手裁决后全序唯一（id 是主键，
     * BINARY(16) 大端存储 ⇒ 前 48 位就是 UUIDv7 的创建时刻），两次求值必然同解。
     *
     * <p>这一枚排序与仓库里另外两处"每账号最新一条"推导（{@code JooqSocialActorQuery} 的两个相关子查询、
     * {@code JooqLedgerRepository} 的期初余额子查询）<b>同一形状</b>。作者快照侧
     * （{@code JooqAuthorQueryAdapter#latestVerification}）今天还缺这半截平手裁决：那一处只投影不过滤，
     * 不会自相矛盾，但同一个人可能在广场与管理端读出不同的认证徽章。它属于内容域，本切片不代改，
     * 台账 §70 已作为未决口径登记。
     *
     * <p>到期不是这里算的：{@code status} 由策略任务落成 EXPIRED
     * （{@code StudentVerificationApplicationService} 的到期批处理），批处理跑之前这一格读到的仍是
     * VERIFIED。读侧另算一套"看起来更准"的过期判定，只会造出第三份事实。
     */
    private static final Field<String> ACCOUNT_VERIFICATION = DSL.field(
            "coalesce((select sv.status from student_verification sv"
                    + " where sv.account_id = account.id"
                    + " and sv.tenant_id = account.home_school_id"
                    + " order by sv.applied_at desc, sv.id desc limit 1), 'UNVERIFIED')", String.class);

    private static final Map<String, SubjectSpec> SUBJECTS = buildSubjects();

    /**
     * 一个 subject 的过滤能力声明：哪一列可以按值筛、哪些明文列可以搜、有没有区分业务来源的列、
     * "待处理队列"是哪一格、有没有认证状态这一格。
     *
     * <p>为什么不塞进 {@link SubjectSpec}：可展示与可过滤是两件事。{@code board} 能把 active 位
     * <em>显示</em>成 ACTIVE/INACTIVE，却没有一列可以<em>按值筛</em>；{@code order} 的 state 是联合
     * 派生表里真投影出来的列，既能显示也能筛。用投影去表达过滤会重新踩回早期那个坑（给 board/activity
     * 投影了表里根本没有的 created_at ⇒ 三条管理端路由一上真库就 500，而所有 mock 测试全绿）。
     *
     * <p>{@code verificationColumn} 是这里唯一一枚**不是列**的可筛表达式（{@code user} 的跨表推导值）：
     * 它是 {@link #ACCOUNT_VERIFICATION} 那一整段 coalesce 子查询，投影与过滤共用同一个表达式，
     * 所以"读到的值"与"筛得中的值"必然一致——这一条由 {@code AdminReadModelIT} 在真库上钉。
     *
     * <p>没有登记的 subject 走 {@link #filterable} 的默认值：只有"state 恰好是真实 {@code state} 列"
     * 这一格可筛，keyword / bizType / reviewOnly / verification 一律拒绝——即切片一之前那五条路由的语义。
     */
    private record Filterable(Field<String> stateColumn, List<Field<String>> keywordColumns,
                              Field<String> bizTypeColumn, String reviewQueueState,
                              Field<String> verificationColumn, Field<byte[]> authorIdColumn,
                              Field<Integer> freeGiftColumn) {

        Filterable(Field<String> stateColumn, List<Field<String>> keywordColumns,
                   Field<String> bizTypeColumn, String reviewQueueState) {
            this(stateColumn, keywordColumns, bizTypeColumn, reviewQueueState, null, null, null);
        }

        Filterable(Field<String> stateColumn, List<Field<String>> keywordColumns,
                   Field<String> bizTypeColumn, String reviewQueueState, Field<String> verificationColumn) {
            this(stateColumn, keywordColumns, bizTypeColumn, reviewQueueState, verificationColumn, null, null);
        }

        Filterable(Field<String> stateColumn, List<Field<String>> keywordColumns,
                   Field<String> bizTypeColumn, String reviewQueueState, Field<String> verificationColumn,
                   Field<byte[]> authorIdColumn) {
            this(stateColumn, keywordColumns, bizTypeColumn, reviewQueueState, verificationColumn, authorIdColumn, null);
        }
    }

    /** 只有 order 的联合派生表有 biz_type 常量列；course 的两个明文列、content 的标题明文可搜。 */
    private static final Map<String, Filterable> FILTERABLE = Map.of(
            "order", new Filterable(field(name("ord", "state"), String.class), List.of(),
                    field(name("ord", "biz_type"), String.class), null, null, null,
                    field(name("ord", "free_gift"), Integer.class)),
            "course", new Filterable(null, List.of(F_NAME, F_CODE), null, null),
            // content 的 state 是真实列；"只看送审队列"= state = UNDER_REVIEW（ContentStatus 的唯一队列态，
            // 出处 feige-content/ContentStatus#submitForReview；真库复现见 AdminReadModelIT 的 reviewOnly 段）。
            // V69 起登记 authorId：用户档案页"看这个人的帖子"按下推过滤取队列，不再拉全量内存筛。
            // 2026-12-20：标题是明文列（正文才是密文），运营可按标题关键词下推搜索。
            "content", new Filterable(F_STATE, List.of(F_TITLE), null, "UNDER_REVIEW", null,
                    field(name("author_id"), byte[].class)),
            // user 的 state（= account.status）与认证状态是两件事：前者可按值筛的是账号状态列，
            // 后者是下面那枚推导表达式。两格各登记各的，谁也不替谁。
            // keyword 只登记 display_name：phone_hmac_index 是 HMAC 掩码列，不是"明文可搜列"，
            // 按它做 LIKE 等于把"猜完整手机号"变成一次可查询的枚举。
            "user", new Filterable(field(name("status"), String.class),
                    List.of(field(name("display_name"), String.class)), null, null,
                    ACCOUNT_VERIFICATION));

    private static Filterable filterable(String subjectType, SubjectSpec spec) {
        Filterable declared = FILTERABLE.get(subjectType);
        return declared != null ? declared : new Filterable(spec.state() == F_STATE ? F_STATE : null,
                List.of(), null, null);
    }

    /** 总览不是表名，是指标集的名字；{@link #overviewMetrics} 用它标记自己产出的行。 */
    private static final String OVERVIEW = "overview";

    /** 客诉预警的响应时限：未结工单超过 24h 未回复即为"逾期"。 */
    private static final long FEEDBACK_SLA_SECONDS = 24L * 3600L;

    /** 两张订单表的金额事实并成一行集（列名对齐二手侧）：订单数与成交额都从这里数。 */
    private static final Table<?> ORDERS = table("(select tenant_id, amount_minor, payment_state, created_at"
            + " from secondhand_order"
            + " union all"
            + " select tenant_id, fee_minor as amount_minor, payment_state, created_at from errand_order) o");

    private static Map<String, SubjectSpec> buildSubjects() {
        // FEEDBACK_TICKET 的 contact_ciphertext 永远不进 SELECT；以 masked 占位行登记给导出门禁核对
        return Map.ofEntries(
                Map.entry("FEEDBACK_TICKET", new SubjectSpec(table(name("feedback_ticket")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_KIND, "kind", false),
                                new FieldProjection(F_OUTCOME, "outcome", false),
                                new FieldProjection(null, "contact_ciphertext", true)))),
                Map.entry("ANNOUNCEMENT", new SubjectSpec(table(name("announcement")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false)))),
                // ad_slot 只有 start_at/end_at：没有"这条广告位是什么时候建的"这个事实
                Map.entry("AD_SLOT", new SubjectSpec(table(name("ad_slot")), F_ID, F_TENANT, F_STATE,
                        NO_CREATED, List.of(new FieldProjection(F_PLACEMENT, "placement", false)))),
                Map.entry("COURSE_RATING", new SubjectSpec(table(name("course_rating")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_SCORE, "score", false)))),
                Map.entry("COURSE_MATERIAL", new SubjectSpec(table(name("course_material")), F_ID, F_TENANT, NO_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false)))),
                // ---- 管理端主域路由（小写键 = 控制器传入的 subjectType，见 V2AdminReadController）----
                // board 表只有 code/name/description/active/sort_order：V7 起就没有 created_at 列
                Map.entry("board", new SubjectSpec(table(name("board")), F_ID, F_TENANT, BOARD_STATE,
                        NO_CREATED, List.of(new FieldProjection(F_NAME, "name", false),
                                new FieldProjection(field(name("description"), String.class), "description", false),
                                new FieldProjection(F_SORT_ORDER, "sortIndex", false),
                                new FieldProjection(field(name("verified_only"), Boolean.class), "requiresVerification",
                                        false),
                                new FieldProjection(F_CODE, "code", false)))),
                Map.entry("announcement", new SubjectSpec(table(name("announcement")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_TITLE, "title", false),
                                new FieldProjection(field(name("audience"), String.class), "audience", false),
                                new FieldProjection(F_PUBLISH_AT, "publishedAt", false),
                                new FieldProjection(field(name("expire_at"), LocalDateTime.class),
                                        "offlineAt", false)))),
                Map.entry("page", new SubjectSpec(table(name("page_template")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_SLUG, "key", false),
                                new FieldProjection(field(name("page_key"), String.class), "pageKey", false),
                                new FieldProjection(F_NAME, "name", false),
                                new FieldProjection(field(name("version"), Long.class), "version", false),
                                new FieldProjection(field(name("head_revision"), Integer.class), "headRevision", false),
                                new FieldProjection(field(name("published_revision"), Integer.class), "publishedRevision", false)))),
                // activity 的时间列是 start_at/end_at/signup_deadline_at：活动档期不是创建时刻
                Map.entry("activity", new SubjectSpec(table(name("activity")), F_ID, F_TENANT, F_STATE,
                        NO_CREATED, List.of(new FieldProjection(F_TITLE, "title", false),
                                new FieldProjection(field(name("location"), String.class), "location", false),
                                new FieldProjection(field(name("cover_media_id"), byte[].class),
                                        "coverMediaId", false),
                                new FieldProjection(F_START_AT, "startsAt", false),
                                new FieldProjection(F_END_AT, "endsAt", false),
                                new FieldProjection(field(name("settled_at"), LocalDateTime.class),
                                        "settledAt", false),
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
                                        "submitterUserId", false),
                                new FieldProjection(FEEDBACK_REPLIED_AT, "repliedAt", false),
                                new FieldProjection(FEEDBACK_RESPONSE_DEADLINE, "responseDeadline", false),
                                new FieldProjection(FEEDBACK_RESOLUTION_DEADLINE, "resolutionDeadline", false)))),
                // 订单 = 二手 ⋃ 跑腿 ⋃ 会员支付（bizType 区分来源）；列名与契约 AdminOrderRecord 对齐。
                // 会员支付来自 payment_order（business_type='VIP'）：它的原生状态词表
                // （CREATED/AUTHORIZED/PAID/FAILED/CLOSED/REFUNDED_PARTIAL/REFUNDED_FULL）与订单态域不同源，
                // 所以这里逐值映射到 AdminOrderState，绝不把支付态原样漏进订单态筛选（否则筛选器会出现域外值）。
                Map.entry("order", new SubjectSpec(
                        table("(select id, tenant_id, order_state as state, amount_minor,"
                                + " refunded_minor as refunded_amount_minor, currency,"
                                + " created_at, buyer_id as buyer_user_id, seller_id as seller_user_id,"
                                + " cast(null as binary(16)) as rider_user_id,"
                                + " cast(null as binary(16)) as payment_id, 'SECONDHAND' as biz_type,"
                                + " free_gift as free_gift"
                                + " from secondhand_order"
                                + " union all"
                                + " select id, tenant_id, order_state as state, fee_minor as amount_minor,"
                                + " cast(null as signed) as refunded_amount_minor,"
                                + " currency, created_at, requester_id as buyer_user_id,"
                                + " cast(null as binary(16)) as seller_user_id, rider_id as rider_user_id,"
                                + " cast(null as binary(16)) as payment_id, 'ERRAND' as biz_type,"
                                + " cast(null as signed) as free_gift"
                                + " from errand_order"
                                + " union all"
                                + " select id, tenant_id,"
                                + " case state"
                                + " when 'CREATED' then 'CREATED'"      // 建单未授权：和二手 CREATED 同义
                                + " when 'AUTHORIZED' then 'RESERVED'"  // 资金已预授权未扣款：钱被占住
                                + " when 'PAID' then 'PAID'"
                                + " when 'FAILED' then 'CANCELLED'"     // 支付失败 = 本单未成
                                + " when 'CLOSED' then 'CLOSED'"
                                + " when 'REFUNDED_PARTIAL' then 'CLOSED'"  // 退款金额看 refundedAmountMinor
                                + " when 'REFUNDED_FULL' then 'CLOSED'"
                                + " end as state,"
                                + " amount_minor, refunded_amount_minor, currency, created_at, payer_id as buyer_user_id,"
                                + " cast(null as binary(16)) as seller_user_id,"
                                + " cast(null as binary(16)) as rider_user_id,"
                                + " id as payment_id, 'VIP' as biz_type, cast(null as signed) as free_gift"
                                + " from payment_order where business_type = 'VIP') ord"),
                        field(name("ord", "id"), byte[].class),
                        field(name("ord", "tenant_id"), Long.class),
                        field(name("ord", "state"), String.class),
                        field(name("ord", "created_at"), LocalDateTime.class),
                        List.of(new FieldProjection(field(name("ord", "biz_type"), String.class),
                                        "bizType", false),
                                new FieldProjection(field(name("ord", "payment_id"), byte[].class),
                                        "paymentId", false),
                                new FieldProjection(field(name("ord", "amount_minor"), Long.class),
                                        "amountMinor", false),
                                new FieldProjection(field(name("ord", "refunded_amount_minor"), Long.class),
                                        "refundedAmountMinor", false),
                                new FieldProjection(field(name("ord", "free_gift"), Integer.class),
                                        "freeGift", false),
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
                                        String.class), "role", false),
                                // 认证状态是跨表推导值（规则与作者快照同一条，见 ACCOUNT_VERIFICATION）：
                                // 以前这一格根本不下发，页面的认证筛选于是永远筛出空集
                                new FieldProjection(ACCOUNT_VERIFICATION, "verification", false)))),
                Map.entry("content", new SubjectSpec(table(name("content")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(F_KIND, "kind", false),
                                new FieldProjection(F_TITLE, "title", false),
                                new FieldProjection(field(name("author_id"), byte[].class), "authorId", false),
                                // 匿名 persona（V138）：真实 authorId 保留给治理追溯，展示身份用这两列；
                                // pseudonymId 只作存量行（anon_alias 未回填）派生兜底的种子
                                new FieldProjection(field(name("anonymous"), Boolean.class), "anonymous", false),
                                new FieldProjection(field(name("author_pseudonym_id"), byte[].class),
                                        "authorPseudonymId", false),
                                new FieldProjection(field(name("anon_alias"), String.class), "anonAlias", false),
                                new FieldProjection(field(name("anon_avatar_key"), String.class),
                                        "anonAvatarKey", false),
                                new FieldProjection(field(name("submitted_at"), LocalDateTime.class),
                                        "submittedAt", false),
                                // 置顶与折叠是标志位不是状态（V1/V12 两列，Content#pin#collapse 都不动 state）：
                                // 审核台只有拿到它们，才知道该给「折叠」还是「取消折叠」按钮
                                new FieldProjection(field(name("pinned"), Boolean.class), "pinned", false),
                                new FieldProjection(field(name("collapsed"), Boolean.class), "collapsed", false),
                                new FieldProjection(field(name("board_id"), byte[].class), "boardId", false),
                                // V69：人工审核到期时刻与机审结论——SLA 倒计时列与"机审/人审"标签的事实源
                                new FieldProjection(field(name("review_due_at"), LocalDateTime.class),
                                        "reviewDueAt", false),
                                new FieldProjection(field(name("machine_decision"), String.class),
                                        "machineDecision", false),
                                new FieldProjection(field(name("machine_reason"), String.class),
                                        "machineReason", false),
                                new FieldProjection(field(name("visibility"), String.class),
                                        "visibility", false)))),
                // ---- 资金 / 认证 / 审计导出主体（契约 ExportCreateRequest 剩下的四个取值）----
                // payment_order：支付意图与渠道状态。payer 出现的是账号 id（伪标识，与 order 主体同一口径），
                // 渠道流水号 out_trade_no 是商户侧定位键不是 PII。
                Map.entry("payment", new SubjectSpec(table(name("payment_order")), F_ID, F_TENANT, F_STATE,
                        F_CREATED, List.of(new FieldProjection(field(name("business_type"), String.class),
                                        "bizType", false),
                                new FieldProjection(field(name("amount_minor"), Long.class), "amountMinor", false),
                                new FieldProjection(field(name("currency"), String.class), "currency", false),
                                new FieldProjection(field(name("channel"), String.class), "channel", false),
                                new FieldProjection(field(name("payer_id"), byte[].class), "payerUserId", false),
                                new FieldProjection(field(name("out_trade_no"), String.class), "outTradeNo", false),
                                new FieldProjection(field(name("paid_at"), LocalDateTime.class), "paidAt", false)))),
                // money_ledger_entry：append-only 资金事实。tenant_id 可空（平台级账户），校级导出天然
                // 筛不出那些行——平台账户不属于任何学校，本来就不该出现在校级导出里。
                Map.entry("ledger", new SubjectSpec(table(name("money_ledger_entry")), F_ID, F_TENANT, NO_STATE,
                        field(name("occurred_at"), LocalDateTime.class),
                        List.of(new FieldProjection(field(name("business_event_id"), String.class),
                                        "businessEventId", false),
                                new FieldProjection(field(name("direction"), String.class), "direction", false),
                                new FieldProjection(field(name("amount_minor"), Long.class), "amountMinor", false),
                                new FieldProjection(field(name("currency"), String.class), "currency", false),
                                new FieldProjection(field(name("balance_after"), Long.class), "balanceAfter",
                                        false),
                                new FieldProjection(field(name("source_type"), String.class), "sourceType",
                                        false),
                                new FieldProjection(field(name("source_id"), byte[].class), "sourceId", false)))),
                // student_verification：学号密文与 HMAC 索引永不进 SELECT（masked 占位行登记给导出门禁），
                // 与 FEEDBACK_TICKET 的 contact_ciphertext 同一条规则。
                Map.entry("verification", new SubjectSpec(table(name("student_verification")), F_ID, F_TENANT,
                        field(name("status"), String.class), field(name("applied_at"), LocalDateTime.class),
                        List.of(new FieldProjection(field(name("account_id"), byte[].class), "accountId", false),
                                new FieldProjection(field(name("verification_type"), String.class), "type", false),
                                new FieldProjection(null, "student_number_digest", true),
                                new FieldProjection(null, "student_number_hmac", true),
                                new FieldProjection(field(name("verified_at"), LocalDateTime.class),
                                        "verifiedAt", false),
                                new FieldProjection(field(name("expires_at"), LocalDateTime.class),
                                        "expiresAt", false)))),
                // operation_audit：管理动作事实。前后值摘要与理由可能带业务文本，密文列（*_ciphertext）
                // 不进 SELECT，理由/审批引用按管理端审计查询同口径下发；tenant_id 为空的平台级行
                // 同样只属于平台口径，校级导出筛不出。
                Map.entry("audit_log", new SubjectSpec(table(name("operation_audit")), F_ID, F_TENANT, NO_STATE,
                        field(name("occurred_at"), LocalDateTime.class),
                        List.of(new FieldProjection(field(name("action"), String.class), "action", false),
                                new FieldProjection(field(name("actor_id"), byte[].class), "actorId", false),
                                new FieldProjection(field(name("actor_role"), String.class), "actorRole", false),
                                new FieldProjection(field(name("target_type"), String.class), "targetType",
                                        false),
                                new FieldProjection(field(name("target_id"), String.class), "targetId", false),
                                new FieldProjection(field(name("approval_ref"), String.class), "approvalRef",
                                        false),
                                new FieldProjection(field(name("trace_id"), String.class), "traceId", false),
                                new FieldProjection(field(name("ip_prefix"), String.class), "ipPrefix", false),
                                new FieldProjection(null, "before_summary_ciphertext", true),
                                new FieldProjection(null, "after_summary_ciphertext", true)))),
                // ---- 提现记录（WITHDRAWALS）：settlement_record 里 kind='WITHDRAWAL' 的行（提现不是独立表，
                // 与佣金/结算同事实源）。payee_account_id 是收款账号 ID（伪标识，与 payment.payerUserId 同口径）。
                Map.entry("withdrawal", new SubjectSpec(
                        table("(select id, tenant_id, state, requested_at as created_at,"
                                + " business_event_id, amount_minor, currency, payee_account_id, applied_at"
                                + " from settlement_record where kind = 'WITHDRAWAL') sw"),
                        field(name("sw", "id"), byte[].class),
                        field(name("sw", "tenant_id"), Long.class),
                        field(name("sw", "state"), String.class),
                        field(name("sw", "created_at"), LocalDateTime.class),
                        List.of(new FieldProjection(field(name("sw", "business_event_id"), String.class),
                                        "businessEventId", false),
                                new FieldProjection(field(name("sw", "amount_minor"), Long.class),
                                        "amountMinor", false),
                                new FieldProjection(field(name("sw", "currency"), String.class),
                                        "currency", false),
                                new FieldProjection(field(name("sw", "payee_account_id"), byte[].class),
                                        "payeeUserId", false),
                                new FieldProjection(field(name("sw", "applied_at"), LocalDateTime.class),
                                        "appliedAt", false)))),
                // ---- 运营报表（OPERATIONAL_REPORTS）：日报数据源派生表。90 天窗内有事实的 (租户, 日) 各一行：
                // id 用"日戳 << 32"合成 BINARY(16)——高位放秒级日戳，ORDER BY id 即按日正序，
                // keyset 游标（id > cursor）天然成立。日事实缺失的天不出行（前端补零，与 dailySeries 同口径）。
                Map.entry("operational_report", new SubjectSpec(
                        table("(with base as ("
                                + " select tenant_id, date(created_at) as day from content"
                                + "  where created_at >= date_sub(curdate(), interval 90 day)"
                                + " union select tenant_id, date(issued_at) as day from device_session"
                                + "  where issued_at >= date_sub(curdate(), interval 90 day)"
                                + " union select tenant_id, date(created_at) as day from errand_order"
                                + "  where created_at >= date_sub(curdate(), interval 90 day)"
                                + " union select tenant_id, date(created_at) as day from secondhand_order"
                                + "  where created_at >= date_sub(curdate(), interval 90 day)"
                                + ") select cast(unhex(lpad(hex(unix_timestamp(base.day) << 32), 32, '0'))"
                                + "  as binary(16)) as id, base.tenant_id, 'DAILY' as state,"
                                + "  cast(base.day as datetime) as created_at,"
                                + "  (select count(*) from content c where c.tenant_id = base.tenant_id"
                                + "   and date(c.created_at) = base.day) as new_content_count,"
                                + "  (select count(distinct s.account_id) from device_session s"
                                + "   where s.tenant_id = base.tenant_id and date(s.issued_at) = base.day)"
                                + "   as active_user_count,"
                                + "  (select count(*) from errand_order e where e.tenant_id = base.tenant_id"
                                + "   and date(e.created_at) = base.day) as errand_order_count,"
                                + "  (select count(*) from secondhand_order o where o.tenant_id = base.tenant_id"
                                + "   and date(o.created_at) = base.day) as secondhand_order_count,"
                                + "  coalesce((select sum(e.fee_minor) from errand_order e"
                                + "    where e.tenant_id = base.tenant_id and e.payment_state = 'PAID'"
                                + "    and date(e.created_at) = base.day), 0)"
                                + "  + coalesce((select sum(o.amount_minor) from secondhand_order o"
                                + "    where o.tenant_id = base.tenant_id and o.payment_state = 'PAID'"
                                + "    and date(o.created_at) = base.day), 0) as gmv_amount_minor"
                                + " from base group by base.tenant_id, base.day) op"),
                        field(name("op", "id"), byte[].class),
                        field(name("op", "tenant_id"), Long.class),
                        field(name("op", "state"), String.class),
                        field(name("op", "created_at"), LocalDateTime.class),
                        List.of(new FieldProjection(field(name("op", "new_content_count"), Long.class),
                                        "newContentCount", false),
                                new FieldProjection(field(name("op", "active_user_count"), Long.class),
                                        "activeUserCount", false),
                                new FieldProjection(field(name("op", "errand_order_count"), Long.class),
                                        "errandOrderCount", false),
                                new FieldProjection(field(name("op", "secondhand_order_count"), Long.class),
                                        "secondhandOrderCount", false),
                                new FieldProjection(field(name("op", "gmv_amount_minor"), Long.class),
                                        "gmvAmountMinor", false)))));
    }

    private final DSLContext dsl;

    public JooqAdminReadGateway(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public CursorPage<AdminRow> list(TenantScoped scope, String subjectType, PublicId cursor, int limit,
                                   AdminFilter filter) {
        SubjectSpec spec = spec(subjectType);
        List<AdminRow> fetched = fetch(scope, spec, subjectType, cursor, limit + 1,
                filterPredicate(spec, subjectType, filter));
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
        return fetch(scope, spec(subjectType), subjectType, cursor, limit, DSL.trueCondition());
    }

    @Override
    public java.util.Set<String> subjectTypes() {
        return SUBJECTS.keySet();
    }

    /**
     * 统计总览的七个指标（名字与契约 {@code StatMetrics} 的属性一一对应）。
     *
     * <p>口径全部写死在这里，一条一行，每行都可被真库用例 {@code AdminReadModelIT} 的种子数据复核：
     * <b>存量</b>指标（已发布内容、现役会话的用户）不看时间窗，<b>流水</b>指标（新发内容、新送审、
     * 订单数、成交额、退款额）看 {@code [from, to)}。把两种口径混成一个数字是仪表盘最常见的假数。
     */
    @Override
    public List<AdminStatRow> overviewMetrics(TenantScoped scope, Instant from, Instant to) {
        long tenant = scope.tenantId();
        List<AdminStatRow> metrics = new ArrayList<>();
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "publishedContentCount",
                count(table(name("content")), inTenant(scope, "tenant_id").and(text("state").eq("PUBLISHED")))));
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "newContentCount",
                count(table(name("content")), inTenant(scope, "tenant_id").and(window("created_at", from, to)))));
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "activeUserCount",
                countDistinct(table(name("device_session")), inTenant(scope, "tenant_id")
                        .and(text("status").eq("ACTIVE")), "account_id")));
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "newVerificationCount",
                count(table(name("student_verification")), inTenant(scope, "tenant_id")
                        .and(window("applied_at", from, to)))));
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "orderCount",
                count(ORDERS, inTenant(scope, "tenant_id").and(window("created_at", from, to)))));
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "gmvAmountMinor",
                sumAmount(ORDERS, inTenant(scope, "tenant_id").and(text("payment_state").eq("PAID"))
                        .and(window("created_at", from, to)))));
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "refundAmountMinor",
                sumAmount(table(name("refund_order")), inTenant(scope, "tenant_id")
                        .and(text("state").eq("SUCCEEDED")).and(window("created_at", from, to)))));
        // ---- 大屏在岗/异常两格（存量口径，不看时间窗）----
        // 在岗骑手：已批准 + online=1 + 暂停期已过（suspended_until 为空或早于库内当前时刻）。
        // 库内时刻用 SQL NOW()（DSL.currentLocalDateTime），不用应用时钟——跨副本漂移会让卡片数忽高忽低。
        Field<LocalDateTime> suspendedUntil = field(name("suspended_until"), LocalDateTime.class);
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "onlineRiderCount",
                count(table(name("errand_rider_profile")), inTenant(scope, "tenant_id")
                        .and(field(name("approved_at"), LocalDateTime.class).isNotNull())
                        .and(field(name("online"), Integer.class).eq(1))
                        .and(suspendedUntil.isNull()
                                .or(suspendedUntil.lessOrEqual(DSL.currentLocalDateTime()))))));
        // 客户端错误 OPEN 数：client_error_report 未解决计数（V120 表，status='OPEN' 即未处理）。
        metrics.add(new AdminStatRow(tenant, OVERVIEW, "openClientErrorCount",
                count(table(name("client_error_report")), inTenant(scope, "tenant_id")
                        .and(text("status").eq("OPEN")))));
        return List.copyOf(metrics);
    }

    @Override
    public QueuesOverview queueOverview(TenantScoped scope, Instant now) {
        Condition inScope = inTenant(scope, "tenant_id");
        long pendingContent = count(table(name("content")),
                inScope.and(ContentReviewSlaSql.awaitingHumanReview()));
        long overdueContent = count(table(name("content")),
                inScope.and(ContentReviewSlaSql.overdue(now)));
        long pendingReports = count(table(name("content_report")), inScope.and(text("state").eq("OPEN")));
        long pendingVerifications = count(table(name("student_verification")),
                inScope.and(text("status").eq("PENDING")));
        long pendingSecondhandReviews = count(table(name("secondhand_listing")),
                // 软删过滤必须跟着：审核队列的列表读路径（JooqSecondhandListingRepository.scan）
                // 固定加 deleted_at IS NULL，这里不加就是"卡片数字 > 点进去的条数"
                inScope.and(text("state").eq("REVIEWING"))
                        .and(field(name("deleted_at"), LocalDateTime.class).isNull()));
        Condition unresolvedFeedback = inScope.and(F_STATE.in("OPEN", "HANDLING"));
        long openFeedback = count(table(name("feedback_ticket")), unresolvedFeedback);
        LocalDateTime utcNow = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        Condition legacyDeadline = FEEDBACK_RESPONSE_DEADLINE.isNull()
                .and(F_STATE.eq("OPEN"))
                .and(field(name("created_at"), LocalDateTime.class)
                        .lt(utcNow.minusSeconds(FEEDBACK_SLA_SECONDS)));
        long staleFeedback = count(table(name("feedback_ticket")), unresolvedFeedback
                .and(FEEDBACK_REPLIED_AT.isNull())
                .and(FEEDBACK_RESPONSE_DEADLINE.le(utcNow).or(legacyDeadline)));
        // 救援任务存量（异常订单卡片的事实地基）：OPEN 即尚未处置，DONE/CANCELLED 是终态。
        long openRescueTasks = count(table(name("errand_sla_task")), inScope.and(text("status").eq("OPEN")));
        // 审批待办（V129）：只数 PENDING 且未过期；APPROVED 是"待执行"而不是"待复核"。
        // expires_at 必须进谓词：审批页的旧单要靠读路径惰性收敛，若卡片先数进来，
        // 就会出现"卡片 3 条、点进去 0 条"（列表一读就 EXPIRED）——与二手审核队列同一条纪律。
        long pendingApprovals = count(table(name("operation_approval")),
                inScope.and(text("state").eq("PENDING"))
                        .and(field(name("expires_at"), LocalDateTime.class)
                                .gt(LocalDateTime.ofInstant(now, ZoneOffset.UTC))));
        return new QueuesOverview(pendingContent, overdueContent, pendingReports, pendingVerifications,
                pendingSecondhandReviews, openFeedback, openRescueTasks, pendingApprovals, staleFeedback);
    }

    /**
     * 运营驾驶舱存量事实（契约 {@code AdminOpsSnapshot}）。
     *
     * <p>三条口径都写死在这里，且都收窄到 scope：
     * <ul>
     *   <li>在售 = {@code secondhand_listing.state IN (LISTED, RESERVED)} 且未软删——与商品列表读路径
     *       同一条软删过滤，避免"卡片数 > 点进去的条数"；</li>
     *   <li>待接单 = {@code errand_order.order_state IN (CREATED, PAID)} 且 {@code rider_id IS NULL}
     *       ——已过 accept_deadline 的单仍留在这里，因为"没人接"是事实，不是过期就消失；</li>
     *   <li>当日 DAU = {@code device_session.issued_at >= 当日 00:00Z} 的去重 account_id。</li>
     * </ul>
     * 均价用 SQL AVG 后四舍五入到分；无在售商品时 AVG 为 null，下发 null 而不是 0。
     */
    @Override
    public OpsSnapshot opsSnapshot(TenantScoped scope, Instant dayStart) {
        Condition inScope = inTenant(scope, "tenant_id");
        Field<LocalDateTime> deletedAt = field(name("deleted_at"), LocalDateTime.class);
        Field<String> state = text("state");
        Condition onSale = inScope.and(state.in("LISTED", "RESERVED")).and(deletedAt.isNull());
        Table<?> listings = table(name("secondhand_listing"));
        long onSaleCount = count(listings, onSale);
        java.math.BigDecimal avgPrice = dsl.select(DSL.avg(field(name("price_minor"), Long.class)))
                .from(listings)
                .where(onSale)
                .fetchOne(0, java.math.BigDecimal.class);
        long pendingAccept = count(table(name("errand_order")),
                inScope.and(text("order_state").in("CREATED", "PAID"))
                        .and(field(name("rider_id"), byte[].class).isNull()));
        long activeToday = countDistinct(table(name("device_session")),
                inScope.and(field(name("issued_at"), LocalDateTime.class)
                        .ge(LocalDateTime.ofInstant(dayStart, ZoneOffset.UTC))), "account_id");
        Long avgMinor = avgPrice == null ? null
                : avgPrice.setScale(0, java.math.RoundingMode.HALF_UP).longValue();
        return new OpsSnapshot(onSaleCount, avgMinor, pendingAccept, activeToday);
    }

    @Override
    public FunnelStats funnel(TenantScoped scope, Instant from, Instant to) {
        Condition inScope = inTenant(scope, "tenant_id");
        Table<?> errand = table(name("errand_order"));
        long listings = count(table(name("secondhand_listing")),
                inScope.and(field(name("price_minor"), Long.class).gt(0L))
                        .and(inWindow(field(name("created_at"), LocalDateTime.class), from, to)));
        long orders = count(table(name("secondhand_order")),
                inScope.and(field(name("free_gift"), Integer.class).eq(0))
                        .and(inWindow(field(name("created_at"), LocalDateTime.class), from, to)));
        long paid = count(table(name("secondhand_order")),
                inScope.and(field(name("free_gift"), Integer.class).eq(0))
                        .and(field(name("paid_at"), LocalDateTime.class).isNotNull())
                        .and(inWindow(field(name("paid_at"), LocalDateTime.class), from, to)));
        long completed = count(table(name("secondhand_order")),
                inScope.and(field(name("free_gift"), Integer.class).eq(0))
                        .and(field(name("completed_at"), LocalDateTime.class).isNotNull())
                        .and(inWindow(field(name("completed_at"), LocalDateTime.class), from, to)));
        long errandCreated = count(errand,
                inScope.and(inWindow(field(name("created_at"), LocalDateTime.class), from, to)));
        long errandAccepted = count(errand,
                inScope.and(field(name("accepted_at"), LocalDateTime.class).isNotNull())
                        .and(inWindow(field(name("accepted_at"), LocalDateTime.class), from, to)));
        long errandDelivered = count(errand,
                inScope.and(field(name("delivered_at"), LocalDateTime.class).isNotNull())
                        .and(inWindow(field(name("delivered_at"), LocalDateTime.class), from, to)));
        long errandCompleted = count(errand,
                inScope.and(field(name("completed_at"), LocalDateTime.class).isNotNull())
                        .and(inWindow(field(name("completed_at"), LocalDateTime.class), from, to)));
        return new FunnelStats(listings, orders, paid, completed, errandCreated, errandAccepted,
                errandDelivered, errandCompleted);
    }

    // Zero-pay goods are completed sales only after the internal seller settlement commits.
    // Its append-only movement preserves the report's historical cutoff without a provider receipt.
    private static final String ZERO_PAY_SUBSIDY_SETTLED_BEFORE = """
            o.paid_minor = 0 AND o.paid_at IS NULL AND EXISTS (
                SELECT 1 FROM trade_order_move m
                WHERE m.tenant_id = o.tenant_id AND m.aggregate_type = 'secondhand_order'
                  AND m.aggregate_id = o.id AND m.action = 'secondhand.subsidy.settled'
      AND m.settlement_state_to = 'SETTLED' AND m.moved_at < __CUTOFF__
            )
            """;

    @Override
    public SecondhandEfficiency secondhandEfficiency(TenantScoped scope, Instant from, Instant asOf,
                                                     SecondhandEfficiencyFilter filter) {
        // The order movement and its payment transition commit together. The immutable movement time
        // lets an earlier cutoff retain a completion that was fully refunded afterwards.
        String campusPredicate = filter.campusId() == null ? ""
                : "AND l.first_on_sale_campus_id = UUID_TO_BIN(?)";
        var binds = new ArrayList<Object>(java.util.Arrays.asList(
                LocalDateTime.ofInstant(from, ZoneOffset.UTC), LocalDateTime.ofInstant(asOf, ZoneOffset.UTC),
                scope.tenantId(), filter.category(), filter.category(), filter.tradeMode(), filter.tradeMode()));
        if (filter.campusId() != null) binds.add(filter.campusId().value());
        var row = dsl.fetchSingle("""
                WITH report_window AS (
                    SELECT CAST(? AS DATETIME(6)) AS starts_at, CAST(? AS DATETIME(6)) AS cutoff
                ),
                cohort AS (
                    SELECT l.tenant_id, l.id, l.first_on_sale_at, w.cutoff,
                           l.first_on_sale_at + INTERVAL 7 DAY AS seven_day_end
                    FROM secondhand_listing l CROSS JOIN report_window w
                    WHERE l.tenant_id = ?
                      AND l.first_on_sale_at >= w.starts_at AND l.first_on_sale_at < w.cutoff
                      AND l.first_on_sale_price_minor > 0
                      AND (? IS NULL OR l.first_on_sale_category = ?)
                      AND (? IS NULL OR l.first_on_sale_trade_mode = ?)
                      __CAMPUS__
                ),
                completions AS (
                    SELECT c.*, o.completed_at,
                           EXISTS (
                               SELECT 1 FROM trade_order_move m
                               WHERE m.tenant_id = c.tenant_id AND m.aggregate_type = 'secondhand_order'
                                 AND m.aggregate_id = o.id AND m.payment_state_to = 'REFUNDED_FULL'
                                 AND m.payment_state_from <> 'REFUNDED_FULL' AND m.moved_at < c.cutoff
                           ) AS fully_refunded
                    FROM cohort c
                    LEFT JOIN secondhand_order o
                      ON o.tenant_id = c.tenant_id AND o.listing_id = c.id
                     AND o.reporting_test_order = FALSE
                     AND o.free_gift = 0
                     AND ((o.paid_minor > 0 AND o.paid_at <= o.completed_at) OR (__ZERO_PAY__))
                     AND o.completed_at >= c.first_on_sale_at AND o.completed_at < c.cutoff
                ),
                first_completions AS (
                    SELECT id, first_on_sale_at, cutoff, seven_day_end,
                           MIN(CASE WHEN NOT fully_refunded THEN completed_at END) AS first_completed_at,
                           SUM(fully_refunded) AS refunded_orders
                    FROM completions
                    GROUP BY id, first_on_sale_at, cutoff, seven_day_end
                ),
                completion_ranks AS (
                    SELECT TIMESTAMPDIFF(SECOND, first_on_sale_at, first_completed_at) AS elapsed_seconds,
                           ROW_NUMBER() OVER (ORDER BY TIMESTAMPDIFF(SECOND, first_on_sale_at, first_completed_at), id) AS rn,
                           COUNT(*) OVER () AS sample_count
                    FROM first_completions
                    WHERE first_completed_at IS NOT NULL
                )
                SELECT COUNT(CASE WHEN seven_day_end <= cutoff THEN 1 END) AS mature_count,
                       COUNT(CASE WHEN seven_day_end > cutoff THEN 1 END) AS immature_count,
                       COUNT(CASE WHEN seven_day_end <= cutoff AND first_completed_at < seven_day_end THEN 1 END) AS seven_day_count,
                       COUNT(first_completed_at) AS completed_count,
                       (SELECT ROUND(AVG(elapsed_seconds)) FROM completion_ranks
                        WHERE rn BETWEEN FLOOR((sample_count + 1) / 2) AND FLOOR((sample_count + 2) / 2)) AS median_seconds,
                       COALESCE(SUM(refunded_orders), 0) AS fully_refunded_count
                FROM first_completions
                """.replace("__ZERO_PAY__", ZERO_PAY_SUBSIDY_SETTLED_BEFORE.replace("__CUTOFF__", "c.cutoff"))
                        .replace("__CAMPUS__", campusPredicate), binds.toArray());
        return new SecondhandEfficiency(row.get("mature_count", Long.class), row.get("immature_count", Long.class),
                row.get("seven_day_count", Long.class), row.get("completed_count", Long.class),
                row.get("median_seconds", Long.class), row.get("fully_refunded_count", Long.class));
    }

    @Override
    public List<SecondhandCompletionGroup> secondhandCompletionGroups(TenantScoped scope, Instant from, Instant asOf) {
        return secondhandCompletionGroups(scope, from, asOf, null);
    }

    @Override
    public List<SecondhandCompletionGroup> secondhandCompletionGroups(
            TenantScoped scope, Instant from, Instant asOf, PublicId campusId) {
        // The completed payment-consumed claim links the trade order (result_id) to the
        // accepted payment (actor_id). An orphan receipt or a checkout estimate carries no attribution.
        String campusPredicate = campusId == null ? "" : """
                AND EXISTS (
                    SELECT 1 FROM secondhand_listing l
                    WHERE l.tenant_id = o.tenant_id AND l.id = o.listing_id
                      AND l.first_on_sale_campus_id = UUID_TO_BIN(?)
                )
                """;
        var binds = new ArrayList<Object>(List.of(LocalDateTime.ofInstant(from, ZoneOffset.UTC),
                LocalDateTime.ofInstant(asOf, ZoneOffset.UTC), scope.tenantId()));
        if (campusId != null) binds.add(campusId.value());
        return dsl.fetch("""
                WITH report_window AS (
                    SELECT CAST(? AS DATETIME(6)) AS starts_at, CAST(? AS DATETIME(6)) AS cutoff
                ),
                classified AS (
                    SELECT o.free_gift, o.reporting_test_order,
                           CASE WHEN UPPER(o.carrier_code) IN ('CAMPUS_PICKUP', 'IN_PERSON', 'ERRAND', 'EXPRESS')
                                THEN UPPER(o.carrier_code) ELSE 'UNKNOWN' END AS delivery_mode,
                           CASE WHEN o.free_gift = 1 OR o.paid_minor = 0 THEN 'NO_PAYMENT' ELSE (
                               SELECT CASE WHEN COUNT(DISTINCT p.id) = 1
                                            AND MAX(p.channel) IN ('WECHAT', 'WECHAT_FALLBACK', 'TIANQUE')
                                           THEN UPPER(MAX(p.channel)) ELSE 'UNKNOWN' END
                               FROM commerce_command_claim c
                               JOIN payment_order p ON p.id = c.actor_id AND p.tenant_id = c.tenant_id
                               WHERE c.tenant_id = o.tenant_id AND c.result_id = o.id
                                 AND c.action = 'secondhand.payment-consumed' AND c.completed_at < w.cutoff
                                 AND p.biz_type = 'SECONDHAND' AND p.biz_id = o.id AND p.payer_id = o.buyer_id
                                 AND p.state IN ('PAID', 'REFUNDED_PARTIAL', 'REFUNDED_FULL')
                                 AND p.paid_at = o.paid_at AND p.amount_minor = o.paid_minor
                                 AND p.currency = o.currency
                           ) END AS payment_channel,
                           o.free_gift = 0 AND EXISTS (
                               SELECT 1 FROM trade_order_move m
                               WHERE m.tenant_id = o.tenant_id AND m.aggregate_type = 'secondhand_order'
                                 AND m.aggregate_id = o.id AND m.payment_state_to = 'REFUNDED_FULL'
                                 AND m.payment_state_from <> 'REFUNDED_FULL' AND m.moved_at < w.cutoff
                           ) AS fully_refunded
                    FROM secondhand_order o CROSS JOIN report_window w
                    WHERE o.tenant_id = ? AND o.completed_at >= w.starts_at AND o.completed_at < w.cutoff
                      AND (o.free_gift = 1 OR (o.paid_minor > 0 AND o.paid_at <= o.completed_at) OR (__ZERO_PAY__))
                      __CAMPUS__
                )
                SELECT delivery_mode, payment_channel,
                       COUNT(CASE WHEN NOT reporting_test_order AND free_gift = 0 THEN 1 END) AS paid_count,
                       COUNT(CASE WHEN NOT reporting_test_order AND free_gift = 1 THEN 1 END) AS gift_count,
                       COUNT(CASE WHEN NOT reporting_test_order AND fully_refunded THEN 1 END) AS refunded_count,
                       COUNT(CASE WHEN reporting_test_order THEN 1 END) AS test_count
                FROM classified
                GROUP BY delivery_mode, payment_channel
                ORDER BY delivery_mode, payment_channel
                """.replace("__ZERO_PAY__", ZERO_PAY_SUBSIDY_SETTLED_BEFORE.replace("__CUTOFF__", "w.cutoff"))
                        .replace("__CAMPUS__", campusPredicate), binds.toArray()).map(row -> new SecondhandCompletionGroup(
                row.get("delivery_mode", String.class), row.get("payment_channel", String.class),
                row.get("paid_count", Long.class), row.get("gift_count", Long.class),
                row.get("refunded_count", Long.class), row.get("test_count", Long.class)));
    }

    /** UTC [from,to)：与 totals/序列同一窗口口径，边界含头不含尾。 */
    private static Condition inWindow(Field<LocalDateTime> column, Instant from, Instant to) {
        return column.ge(LocalDateTime.ofInstant(from, ZoneOffset.UTC))
                .and(column.lt(LocalDateTime.ofInstant(to, ZoneOffset.UTC)));
    }

    @Override
    public List<DailySeriesRow> dailySeries(TenantScoped scope, Instant from, Instant to) {
        List<DailySeriesRow> rows = new ArrayList<>();
        // 每个指标一条 GROUP BY DATE(时刻列) 的独立查询：行数量级是"天数 × 指标数"，
        // 比一条六表大 JOIN 便宜也好核对；实现必须在 SQL 内收窄租户（与 overviewMetrics 同一规则）。
        rows.addAll(dailyCount(scope, "newContentCount", table(name("content")), "created_at", from, to));
        rows.addAll(dailyCount(scope, "newVerificationCount", table(name("student_verification")),
                "applied_at", from, to));
        rows.addAll(dailyCount(scope, "newSessionCount", table(name("device_session")),
                "issued_at", from, to));
        // 新增用户 ≠ 新增会话：account 的归属列是 home_school_id（不是 tenant_id），
        // 用设备会话数冒充会放大/缩小真实拉新数（一个用户可建多条会话）。
        rows.addAll(dailyCountOnColumn(scope, "newUserCount", table(name("account")),
                "home_school_id", "created_at", from, to));
        rows.addAll(dailyCount(scope, "orderCount", ORDERS, "created_at", from, to));
        rows.addAll(dailySum(scope, "gmvAmountMinor", ORDERS, "created_at", from, to));
        // ---- 运营报表扩展（V2 reports）：评论数 + 跑腿/二手分项 ----
        // newCommentCount：content_comment.created_at 当日新增行数（含楼中楼，软删由 deleted_at IS NULL 过滤）
        rows.addAll(dailyCountWhere(scope, "newCommentCount", table(name("content_comment")),
                "created_at",
                field(name("deleted_at"), LocalDateTime.class).isNull(), from, to));
        // 跑腿分项：errand_order.fee_minor 是用户实付（PAID 口径与合计 GMV 同）
        rows.addAll(dailyCount(scope, "errandOrderCount", table(name("errand_order")), "created_at", from, to));
        rows.addAll(dailySumColumn(scope, "errandGmvAmountMinor", table(name("errand_order")),
                "created_at", "fee_minor", from, to));
        // 二手分项：secondhand_order.amount_minor
        Table<?> secondhandOrders = table(name("secondhand_order"));
        Condition paidSecondhand = text("payment_state").eq("PAID")
                .and(field(name("free_gift"), Integer.class).eq(0));
        rows.addAll(dailyCountWhere(scope, "secondhandOrderCount", secondhandOrders,
                "created_at", paidSecondhand, from, to));
        rows.addAll(dailyCountWhere(scope, "secondhandGiftOrderCount", secondhandOrders,
                "created_at", field(name("free_gift"), Integer.class).eq(1), from, to));
        rows.addAll(dailySumColumnWhere(scope, "secondhandGmvAmountMinor", secondhandOrders,
                "created_at", "amount_minor", field(name("free_gift"), Integer.class).eq(0), from, to));
        // ---- 运营驾驶舱扩展：分项平台佣金（利润口径），按订单 paid_at 归日 ----
        // 二手佣金的事实源是 secondhand_fee_snapshot.platform_revenue_minor（下单时冻结的费率快照），
        // 按 secondhand_order.paid_at 落窗，避免"用今天的费率去重算历史单"。
        rows.addAll(dailySecondhandRevenue(scope, from, to));
        // 跑腿抽成的事实源是 errand_order.platform_fee_minor（同样按 paid_at 落窗）。
        rows.addAll(dailyErrandPlatformFee(scope, from, to));
        // 完成单：按 completed_at 归日，供驾驶舱回答"今天完成了几单"
        rows.addAll(dailyCount(scope, "secondhandOrderCompletedCount", secondhandOrders,
                "completed_at", from, to));
        rows.addAll(dailyCountWhere(scope, "secondhandGiftOrderCompletedCount", secondhandOrders,
                "completed_at", field(name("free_gift"), Integer.class).eq(1), from, to));
        rows.addAll(dailyCount(scope, "secondhandOfflineSoldListingCount", table(name("secondhand_listing")),
                "sold_offline_at", from, to));
        rows.addAll(dailyCount(scope, "errandOrderCompletedCount", table(name("errand_order")),
                "completed_at", from, to));
        return List.copyOf(rows);
    }

    /** 二手平台佣金按日：fee 快照 JOIN 订单，只统计已支付且 paid_at 落在窗口内的行。 */
    private List<DailySeriesRow> dailySecondhandRevenue(TenantScoped scope, Instant from, Instant to) {
        Table<?> order = table(name("secondhand_order")).as("sh_o");
        Table<?> fee = table(name("secondhand_fee_snapshot")).as("sh_f");
        Field<LocalDateTime> paidAt = field(name("sh_o", "paid_at"), LocalDateTime.class);
        Field<String> day = DSL.field("date_format({0}, '%Y-%m-%d')", String.class, paidAt);
        Field<Long> revenue = field(name("sh_f", "platform_revenue_minor"), Long.class);
        return dsl.select(day, DSL.sum(revenue))
                .from(order)
                .join(fee).on(field(name("sh_o", "id"), byte[].class)
                        .eq(field(name("sh_f", "order_id"), byte[].class))
                        .and(field(name("sh_o", "tenant_id"), Long.class)
                                .eq(field(name("sh_f", "tenant_id"), Long.class)))
                        .and(field(name("sh_o", "payment_state"), String.class).eq("PAID")))
                .where(field(name("sh_o", "tenant_id"), Long.class).in(scope.tenantFilter())
                        .and(paidAt.isNotNull())
                        .and(paidAt.ge(LocalDateTime.ofInstant(from, ZoneOffset.UTC)))
                        .and(paidAt.lt(LocalDateTime.ofInstant(to, ZoneOffset.UTC))))
                .groupBy(day)
                .fetch(row -> new DailySeriesRow(row.get(day), "secondhandPlatformRevenueMinor",
                        row.get(1) == null ? 0L : ((Number) row.get(1)).longValue()));
    }

    /** 跑腿平台抽成按日：errand_order.platform_fee_minor，只统计已支付且 paid_at 落在窗口内的行。 */
    private List<DailySeriesRow> dailyErrandPlatformFee(TenantScoped scope, Instant from, Instant to) {
        Field<LocalDateTime> paidAt = field(name("paid_at"), LocalDateTime.class);
        Field<String> day = DSL.field("date_format({0}, '%Y-%m-%d')", String.class, paidAt);
        return dsl.select(day, DSL.sum(field(name("platform_fee_minor"), Long.class)))
                .from(table(name("errand_order")))
                .where(inTenant(scope, "tenant_id")
                        .and(text("payment_state").eq("PAID"))
                        .and(paidAt.isNotNull())
                        .and(paidAt.ge(LocalDateTime.ofInstant(from, ZoneOffset.UTC)))
                        .and(paidAt.lt(LocalDateTime.ofInstant(to, ZoneOffset.UTC))))
                .groupBy(day)
                .fetch(row -> new DailySeriesRow(row.get(day), "errandPlatformFeeMinor",
                        row.get(1) == null ? 0L : ((Number) row.get(1)).longValue()));
    }

    /**
     * 留存队列：以 device_session.issued_at 为活跃时刻，按天去重 account_id 形成 DAU 队列。
     *
     * <p>实现用一条自连接：把"每日去重 (day, account_id)"子集物化后，再 JOIN 自身 N 天之后的 (day, account_id)。
     * 窗口扩大到 to+8d 以保证最后几个 cohort 的第 7 日判定有事实可比；
     * cohortDate+7 仍在未来时 retainedDay7 下发 null（不是 0），前端显示"—"。
     */
    @Override
    public List<RetentionCohortRow> retentionCohorts(TenantScoped scope, Instant cohortFrom, Instant to) {
        // 活跃事实子集：cohort 起点 ~ to+8d（多留 8 天给第 7 日判定）
        Instant activeTo = to.plus(java.time.Duration.ofDays(8));
        Table<?> sessions = table(name("device_session"));
        Field<LocalDateTime> issued = field(name("issued_at"), LocalDateTime.class);
        Field<String> day = DSL.field("date_format({0}, '%Y-%m-%d')", String.class, issued);
        Field<byte[]> account = field(name("account_id"), byte[].class);

        // dau 子查询：每日去重 (d, account_id)
        Table<?> dau = dsl.select(day.as("d"), account.as("acct"))
                .from(sessions)
                .where(inTenant(scope, "tenant_id")
                        .and(issued.ge(LocalDateTime.ofInstant(cohortFrom, ZoneOffset.UTC)))
                        .and(issued.lt(LocalDateTime.ofInstant(activeTo, ZoneOffset.UTC))))
                .groupBy(day, account)
                .asTable("dau");
        Field<String> dD = field(name("dau", "d"), String.class);
        Field<byte[]> dAcct = field(name("dau", "acct"), byte[].class);

        // 队列大小：每日 DAU
        Map<String, Long> cohortSize = dsl.select(dD, DSL.count())
                .from(dau)
                .where(dD.greaterOrEqual(
                        DSL.field("date_format({0}, '%Y-%m-%d')", String.class,
                                LocalDateTime.ofInstant(cohortFrom, ZoneOffset.UTC))))
                .groupBy(dD)
                .fetchMap(dD, r -> r.get(1) == null ? 0L : ((Number) r.get(1)).longValue());

        // 次日留存：JOIN dau b ON b.d = date_add(a.d, INTERVAL 1 DAY) AND b.acct = a.acct
        Map<String, Long> nextDay = joinRetention(dau, dD, dAcct, 1);
        // 第 7 日留存
        Map<String, Long> day7 = joinRetention(dau, dD, dAcct, 7);

        List<RetentionCohortRow> out = new ArrayList<>();
        java.time.LocalDate cursor = java.time.LocalDateTime.ofInstant(cohortFrom, ZoneOffset.UTC).toLocalDate();
        java.time.LocalDate end = java.time.LocalDateTime.ofInstant(to, ZoneOffset.UTC).toLocalDate();
        java.time.LocalDate today = java.time.LocalDate.now(ZoneOffset.UTC);
        while (!cursor.isAfter(end)) {
            String key = cursor.toString();
            long size = cohortSize.getOrDefault(key, 0L);
            long n1 = nextDay.getOrDefault(key, 0L);
            Long n7 = day7.get(key);
            // cohortDate+7 仍在未来 → 队列未成熟，下发 null 而非 0
            if (cursor.plusDays(7).isAfter(today)) {
                n7 = null;
            }
            out.add(new RetentionCohortRow(key, size, n1, n7));
            cursor = cursor.plusDays(1);
        }
        return List.copyOf(out);
    }

    /** 自连接 dau 自身，按 N 天后的同日同账户计数。 */
    private Map<String, Long> joinRetention(Table<?> dau, Field<String> dD, Field<byte[]> dAcct, int plusDays) {
        Table<?> b = dau.as("dau_b");
        Field<String> bD = field(name("dau_b", "d"), String.class);
        Field<byte[]> bAcct = field(name("dau_b", "acct"), byte[].class);
        return dsl.select(dD, DSL.countDistinct(dAcct))
                .from(dau)
                .join(b).on(bAcct.eq(dAcct)
                        .and(bD.eq(DSL.field("date_add(str_to_date({0}, '%Y-%m-%d'), INTERVAL " + plusDays + " DAY)",
                                String.class, dD))))
                .groupBy(dD)
                .fetchMap(dD, r -> r.get(1) == null ? 0L : ((Number) r.get(1)).longValue());
    }

    private List<DailySeriesRow> dailyCount(TenantScoped scope, String metric, Table<?> target,
                                            String momentColumn, Instant from, Instant to) {
        return dailyCountWhere(scope, metric, target, momentColumn, DSL.trueCondition(), from, to);
    }

    /**
     * 与 {@link #dailyCount} 同口径，但租户列由调用方指定：少数表（account）的归属列是
     * home_school_id，硬套 tenant_id 会抛列不存在或统计错租户。
     */
    private List<DailySeriesRow> dailyCountOnColumn(TenantScoped scope, String metric, Table<?> target,
                                                    String tenantColumn, String momentColumn,
                                                    Instant from, Instant to) {
        Field<LocalDateTime> moment = field(name(momentColumn), LocalDateTime.class);
        Field<String> day = DSL.field("date_format({0}, '%Y-%m-%d')", String.class, moment);
        return dsl.select(day, DSL.count())
                .from(target)
                .where(inTenant(scope, tenantColumn).and(window(momentColumn, from, to)))
                .groupBy(day)
                .fetch(row -> new DailySeriesRow(row.get(day), metric, ((Number) row.get(1)).longValue()));
    }

    /** dailyCount 带额外谓词（例如软删过滤）。 */
    private List<DailySeriesRow> dailyCountWhere(TenantScoped scope, String metric, Table<?> target,
                                                 String momentColumn, Condition extra,
                                                 Instant from, Instant to) {
        Field<LocalDateTime> moment = field(name(momentColumn), LocalDateTime.class);
        Field<String> day = DSL.field("date_format({0}, '%Y-%m-%d')", String.class, moment);
        return dsl.select(day, DSL.count())
                .from(target)
                .where(inTenant(scope, "tenant_id").and(window(momentColumn, from, to)).and(extra))
                .groupBy(day)
                .fetch(row -> new DailySeriesRow(row.get(day), metric, ((Number) row.get(1)).longValue()));
    }

    private List<DailySeriesRow> dailySum(TenantScoped scope, String metric, Table<?> target,
                                          String momentColumn, Instant from, Instant to) {
        return dailySumColumn(scope, metric, target, momentColumn, "amount_minor", from, to);
    }

    /** dailySum 允许指定金额列名（errand_order 用 fee_minor，secondhand_order 用 amount_minor）。 */
    private List<DailySeriesRow> dailySumColumn(TenantScoped scope, String metric, Table<?> target,
                                                String momentColumn, String amountColumn,
                                                Instant from, Instant to) {
        return dailySumColumnWhere(scope, metric, target, momentColumn, amountColumn,
                DSL.trueCondition(), from, to);
    }

    private List<DailySeriesRow> dailySumColumnWhere(TenantScoped scope, String metric, Table<?> target,
                                                     String momentColumn, String amountColumn,
                                                     Condition extra, Instant from, Instant to) {
        Field<LocalDateTime> moment = field(name(momentColumn), LocalDateTime.class);
        Field<String> day = DSL.field("date_format({0}, '%Y-%m-%d')", String.class, moment);
        return dsl.select(day, DSL.sum(field(name(amountColumn), Long.class)))
                .from(target)
                .where(inTenant(scope, "tenant_id").and(window(momentColumn, from, to)))
                .and(text("payment_state").eq("PAID"))
                .and(extra)
                .groupBy(day)
                .fetch(row -> new DailySeriesRow(row.get(day), metric,
                        row.get(1) == null ? 0L : ((Number) row.get(1)).longValue()));
    }

    /** 租户收窄：与列表路径同一套谓词——总览数字同样只能在 scope 里数。 */
    private static Condition inTenant(TenantScoped scope, String column) {
        return field(name(column), Long.class).in(scope.tenantFilter());
    }

    private static Field<String> text(String column) {
        return field(name(column), String.class);
    }

    private static Condition window(String column, Instant from, Instant to) {
        Field<LocalDateTime> moment = field(name(column), LocalDateTime.class);
        Condition condition = DSL.trueCondition();
        if (from != null) {
            condition = condition.and(moment.ge(LocalDateTime.ofInstant(from, ZoneOffset.UTC)));
        }
        if (to != null) {
            condition = condition.and(moment.lt(LocalDateTime.ofInstant(to, ZoneOffset.UTC)));
        }
        return condition;
    }

    private long count(Table<?> target, Condition condition) {
        Number rows = dsl.select(DSL.count()).from(target).where(condition).fetchOne(0, Number.class);
        return rows == null ? 0L : rows.longValue();
    }

    private long countDistinct(Table<?> target, Condition condition, String column) {
        Number rows = dsl.select(DSL.countDistinct(field(name(column)))).from(target).where(condition)
                .fetchOne(0, Number.class);
        return rows == null ? 0L : rows.longValue();
    }

    /** SUM 在 MySQL 上回来是 DECIMAL（且全 NULL 时是 NULL），一律按 Number 取 long，不当 BigDecimal 强转。 */
    private long sumAmount(Table<?> target, Condition condition) {
        Number total = dsl.select(DSL.sum(field(name("amount_minor"), Long.class))).from(target)
                .where(condition).fetchOne(0, Number.class);
        return total == null ? 0L : total.longValue();
    }

    private List<AdminRow> fetch(TenantScoped scope, SubjectSpec spec, String subjectType, PublicId cursor,
                                 int limit, Condition extra) {
        Condition condition = tenantPredicate(scope, spec)
                .and(extra)
                .and(cursor == null ? DSL.trueCondition()
                        : spec.id().greaterThan(UuidBytes.toBytes(cursor.uuid())));
        return dsl.select(spec.selectColumns())
                .from(spec.table())
                .where(condition)
                .orderBy(spec.id())
                .limit(limit)
                .fetch(row -> mapRow(row, spec, subjectType));
    }

    /**
     * 四个分量逐个下推，且<b>每一个都可能响亮拒绝</b>：subject 没有这一格的事实源时，
     * 收下参数却不过滤会造出一个"看起来筛过"的空页——那比直接报错更糟（切片一的 state 就是这个判据，
     * 本切片把同一判据推广到 keyword / bizType / reviewOnly）。
     *
     * <p>state 一格里 {@code NO_STATE}（course / course_material 表上没有该列，投影的是常量 "-"）与
     * {@code BOARD_STATE}（board 由 active 位推导）都不是可按值筛的事实，所以拿到非空 state 时抛错，
     * 而不是收下参数返回全量。
     */
    private static Condition filterPredicate(SubjectSpec spec, String subjectType, AdminFilter filter) {
        if (filter == null) {
            return DSL.trueCondition();
        }
        Filterable capable = filterable(subjectType, spec);
        Condition condition = DSL.trueCondition();
        if (filter.hasState()) {
            if (capable.stateColumn() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("subject " + subjectType
                        + " 的 state 不是真实列（推导值或占位值），不能按值过滤；要筛请先给它一列事实源");
            }
            condition = condition.and(capable.stateColumn().eq(filter.state().trim()));
        }
        if (filter.hasBizType()) {
            if (capable.bizTypeColumn() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("subject " + subjectType
                        + " 没有区分业务来源的列，不能按 bizType 过滤");
            }
            condition = condition.and(capable.bizTypeColumn().eq(filter.bizType().trim()));
        }
        if (filter.freeGift() != null) {
            if (capable.freeGiftColumn() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("subject " + subjectType
                        + " 不支持免费赠送筛选");
            }
            condition = condition.and(capable.freeGiftColumn().eq(filter.freeGift() ? 1 : 0));
        }
        if (filter.hasKeyword()) {
            if (capable.keywordColumns().isEmpty()) {
                throw ErrorCode.VALIDATION_FAILED.of("subject " + subjectType
                        + " 没有登记可搜的明文列，不能按 keyword 过滤（密文与掩码列不参与 LIKE）");
            }
            Condition like = DSL.falseCondition();
            String pattern = "%" + likeEscape(filter.keyword().trim()) + "%";
            for (Field<String> column : capable.keywordColumns()) {
                like = like.or(column.like(pattern));
            }
            condition = condition.and(like);
        }
        if (Boolean.TRUE.equals(filter.reviewOnly())) {
            if (capable.reviewQueueState() == null || capable.stateColumn() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("subject " + subjectType
                        + " 没有\"待处理队列\"这一格事实，不能按 reviewOnly 过滤");
            }
            condition = condition.and(capable.stateColumn().eq(capable.reviewQueueState()));
        }
        if (filter.hasAuthorId()) {
            if (capable.authorIdColumn() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("subject " + subjectType
                        + " 没有作者维度的事实列，不能按 authorId 过滤");
            }
            condition = condition.and(capable.authorIdColumn()
                    .eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(parseAuthor(filter.authorId()).uuid())));
        }
        if (filter.hasVerification()) {
            if (capable.verificationColumn() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("subject " + subjectType
                        + " 没有认证状态这一格事实（它是 student_verification 的跨表推导值，"
                        + "只有 user 登记了），不能按 verification 过滤");
            }
            // 过滤与投影用的是同一枚表达式：读到的值就是筛得中的值
            condition = condition.and(capable.verificationColumn().eq(filter.verification().trim()));
        }
        if (filter.feedbackOverdueAt() != null) {
            if (!"feedback".equals(subjectType)) {
                throw ErrorCode.VALIDATION_FAILED.of("首次响应逾期筛选仅适用于反馈工单");
            }
            condition = condition.and(FeedbackSlaSql.responseOverdue(filter.feedbackOverdueAt()));
        }
        if (filter.resolutionOverdueAt() != null) {
            if (!"feedback".equals(subjectType)) {
                throw ErrorCode.VALIDATION_FAILED.of("结案逾期筛选仅适用于反馈工单");
            }
            condition = condition.and(FeedbackSlaSql.resolutionOverdue(filter.resolutionOverdueAt()));
        }
        // 2026-12-20 运营反馈：内容审核台需要按具体日期/更多维度下推筛选（而不是只筛当前已加载页）。
        // 这些维度只对 content 队列有意义；其它 subject 拿到必须响亮拒绝，不能静默忽略成"筛过"。
        if (filter.createdFrom() != null || filter.createdTo() != null) {
            if (!"content".equals(subjectType)) {
                throw ErrorCode.VALIDATION_FAILED.of("createdFrom/createdTo 仅适用于内容审核队列");
            }
            condition = condition.and(timeWindow(spec, filter.createdFrom(), filter.createdTo()));
        }
        if (filter.hasContentKind()) {
            if (!"content".equals(subjectType)) {
                throw ErrorCode.VALIDATION_FAILED.of("kind 筛选仅适用于内容审核队列");
            }
            condition = condition.and(F_KIND.eq(filter.contentKind().trim()));
        }
        if (filter.pinned() != null) {
            if (!"content".equals(subjectType)) {
                throw ErrorCode.VALIDATION_FAILED.of("pinned 筛选仅适用于内容审核队列");
            }
            condition = condition.and(field(name("pinned"), Boolean.class).eq(filter.pinned()));
        }
        if (filter.hasMachineDecision()) {
            if (!"content".equals(subjectType)) {
                throw ErrorCode.VALIDATION_FAILED.of("machine 筛选仅适用于内容审核队列");
            }
            Field<String> machine = field(name("machine_decision"), String.class);
            String wanted = filter.machineDecision().trim();
            condition = condition.and("NONE".equals(wanted) ? machine.isNull() : machine.eq(wanted));
        }
        return condition;
    }

    /** authorId 必须是合法 UUIDv7：拼错的值在进 SQL 前就 400，不落一次注定空集的查询。 */
    private static PublicId parseAuthor(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("authorId 必须是合法的 UUIDv7");
        }
    }

    /**
     * LIKE 的元字符必须转义：管理员搜 {@code 100%} 时不该把 {@code %} 当成"任意后续"，
     * 否则一次本应命中一行的搜索会返回全表。反斜杠本身要先转义（MySQL 的默认 LIKE 转义符就是它，
     * 连接未开 {@code NO_BACKSLASH_ESCAPES}——这一点由 {@code AdminReadModelIT} 在真 MySQL 上复现）。
     */
    static String likeEscape(String raw) {
        StringBuilder escaped = new StringBuilder(raw.length() + 8);
        for (int index = 0; index < raw.length(); index++) {
            char ch = raw.charAt(index);
            if (ch == '\\' || ch == '%' || ch == '_') {
                escaped.append('\\');
            }
            escaped.append(ch);
        }
        return escaped.toString();
    }

    /** 租户收窄：非跨校时领域已保证 filter == {tenantId}；跨校是显式授权集合（端口 record 校验）。 */
    private static Condition tenantPredicate(TenantScoped scope, SubjectSpec spec) {
        return spec.tenantId().in(scope.tenantFilter());
    }

    private static Condition timeWindow(SubjectSpec spec, Instant from, Instant to) {
        if ((from != null || to != null) && spec.createdAt() == null) {
            // 静默忽略时间窗会给出一个"看起来按时间筛过"的总数；缺这个事实就响亮拒绝。
            throw ErrorCode.VALIDATION_FAILED.of("该 subject 没有登记创建时刻列，不能按时间窗统计");
        }
        Condition condition = DSL.trueCondition();
        if (spec.createdAt() == null) {
            return condition;
        }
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
            if (value instanceof LocalDateTime dateTime
                    && (projection.field() == FEEDBACK_RESPONSE_DEADLINE
                        || projection.field() == FEEDBACK_RESOLUTION_DEADLINE || projection.field() == FEEDBACK_REPLIED_AT)) {
                value = toInstant(dateTime);
            }
            fields.add(new AdminField(projection.name(), value == null ? null : String.valueOf(value),
                    false));
        }
        return new AdminRow(subjectType, recordId,
                Objects.requireNonNull(row.get(spec.tenantId()), "tenant_id"),
                String.valueOf(row.get(spec.state())),
                spec.createdAt() == null ? null : toInstant(row.get(spec.createdAt())), List.copyOf(fields));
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

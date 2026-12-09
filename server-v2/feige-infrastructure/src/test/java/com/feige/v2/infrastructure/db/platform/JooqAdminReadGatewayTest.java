package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.AdminReadGateway.AdminField;
import com.feige.v2.platform.port.AdminReadGateway.AdminFilter;
import com.feige.v2.platform.port.AdminReadGateway.AdminRow;
import com.feige.v2.platform.port.AdminReadGateway.AdminStatRow;
import com.feige.v2.platform.port.AdminReadGateway.TenantScoped;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqAdminReadGateway} 的断言：SQL 层租户收窄（tenant_id IN filter）、
 * 反馈联系方式列不进 SELECT 但以 masked 字段行登记、统计按租户分组。
 */
class JooqAdminReadGatewayTest {

    private static final Field<byte[]> F_ID = field(name("id"), byte[].class);
    private static final Field<Long> F_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> F_STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> F_CREATED =
            field(name("created_at"), LocalDateTime.class);
    private static final Field<String> F_KIND = field(name("kind"), String.class);
    private static final Field<String> F_OUTCOME = field(name("outcome"), String.class);

    private RecordingDatabase db;
    private JooqAdminReadGateway gateway;
    private PublicId requesterId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        gateway = new JooqAdminReadGateway(db.dsl());
        requesterId = PublicId.random();
    }

    private Object[] feedbackRow(PublicId id) {
        return new Object[] {com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid()), 7L, "OPEN",
                LocalDateTime.ofInstant(Instant.parse("2026-09-19T02:00:00Z"), ZoneOffset.UTC),
                "BUG", null};
    }

    @Test
    @DisplayName("list：租户谓词进 WHERE（IN filter）；联系方式列不在投影，但登记为 masked 字段")
    void listNarrowedAndMasked() {
        db.enqueueRows(new Field<?>[] {F_ID, F_TENANT, F_STATE, F_CREATED, F_KIND, F_OUTCOME},
                feedbackRow(PublicId.random()));

        CursorPage<AdminRow> page = gateway.list(TenantScoped.self(7L, requesterId),
                "FEEDBACK_TICKET", null, 10, AdminFilter.none());

        assertThat(db.wherePart()).contains("`tenant_id` in").contains("`tenant_id` in (?)");
        assertThat(db.last().normalised()).doesNotContain("contact_ciphertext");
        assertThat(page.items()).hasSize(1);
        AdminRow row = page.items().get(0);
        assertThat(row.tenantId()).isEqualTo(7L);
        assertThat(row.maskedFieldNames()).containsExactly("contact_ciphertext");
        AdminField masked = row.fields().stream()
                .filter(AdminField::masked).findFirst().orElseThrow();
        assertThat(masked.value()).isEqualTo("[MASKED]");
    }

    @Test
    @DisplayName("list：activity 投影含 settled_at，封账时刻能随列表读回（不是只写不读）")
    void activityProjectionReadsSettledAt() {
        PublicId id = PublicId.random();
        PublicId cover = PublicId.random();
        LocalDateTime settledAt = LocalDateTime.ofInstant(
                Instant.parse("2026-11-09T03:00:00Z"), ZoneOffset.UTC);
        db.enqueueRows(RecordingDatabase.fields(
                F_ID, F_TENANT, F_STATE,
                field(name("title"), String.class),
                field(name("location"), String.class),
                field(name("cover_media_id"), byte[].class),
                field(name("start_at"), LocalDateTime.class),
                field(name("end_at"), LocalDateTime.class),
                field(name("settled_at"), LocalDateTime.class),
                field(name("capacity"), Integer.class),
                field(name("fee_minor"), Long.class),
                field(name("currency"), String.class)),
                new Object[] {PlatformValues.bytes(id), 7L, "SETTLED", "社团之夜", "301",
                        PlatformValues.bytes(cover), settledAt.minusSeconds(7200), settledAt, settledAt,
                        50, 0L, "CNY"});

        CursorPage<AdminRow> page = gateway.list(TenantScoped.self(7L, requesterId),
                "activity", null, 10, AdminFilter.none());

        assertThat(db.last().normalised()).contains("`settled_at`");
        AdminField field = page.items().get(0).fields().stream()
                .filter(candidate -> "settledAt".equals(candidate.name())).findFirst().orElseThrow();
        assertThat(field.value()).isEqualTo(settledAt.toString());
    }

    @Test
    @DisplayName("list：未登记 subjectType 直接拒绝（不回退成任意表查询）")
    void unknownSubjectRejected() {
        assertThatThrownBy(() -> gateway.list(TenantScoped.self(7L, requesterId), "SECRET_TABLE",
                null, 10, AdminFilter.none()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(db.executed()).isEmpty();
    }

    @Test
    @DisplayName("stats：GROUP BY tenant_id，按租户分组返回，绝不返回未收窄总量")
    void statsGroupedByTenant() {
        db.enqueueRows(new Field<?>[] {F_TENANT, field(name("count"), Long.class)},
                new Object[] {7L, 12L});

        List<AdminStatRow> stats = gateway.stats(TenantScoped.self(7L, requesterId),
                "FEEDBACK_TICKET",
                Instant.parse("2026-09-01T00:00:00Z"), Instant.parse("2026-09-19T00:00:00Z"));

        String sql = db.last().normalised();
        assertThat(sql).contains("group by");
        assertThat(db.wherePart()).contains("`tenant_id` in").contains("`created_at`");
        assertThat(stats).hasSize(1);
        assertThat(stats.get(0).tenantId()).isEqualTo(7L);
        assertThat(stats.get(0).metric()).isEqualTo("count");
        assertThat(stats.get(0).value()).isEqualTo(12L);
    }

    @Test
    @DisplayName("exportBatch：同一投影、同一收窄（与 list 共用），供导出门禁核对")
    void exportBatchSameNarrowing() {
        db.enqueueRows(new Field<?>[] {F_ID, F_TENANT, F_STATE, F_CREATED, F_KIND, F_OUTCOME},
                feedbackRow(PublicId.random()));

        List<AdminRow> batch = gateway.exportBatch(TenantScoped.self(7L, requesterId),
                "FEEDBACK_TICKET", null, 500);

        assertThat(db.wherePart()).contains("`tenant_id` in");
        assertThat(batch).hasSize(1);
        assertThat(batch.get(0).subjectType()).isEqualTo("FEEDBACK_TICKET");
    }

    @Test
    @DisplayName("跨校显式授权：filter 为显式集合时 IN 条件展开")
    void crossTenantExplicitScope() {
        db.enqueueRows(new Field<?>[] {F_ID, F_TENANT, F_STATE, F_CREATED, F_KIND, F_OUTCOME},
                feedbackRow(PublicId.random()));

        gateway.list(new TenantScoped(7L, List.of(7L, 9L), true, requesterId), "FEEDBACK_TICKET",
                null, 10, AdminFilter.none());

        assertThat(db.wherePart()).contains("`tenant_id` in (?, ?)");
    }
    @Test
    @DisplayName("list：state 过滤下推成一条 `state` = ? 谓词，且先被 trim")
    void stateFilterBecomesOneEqualityPredicate() {
        db.enqueueRows(new Field<?>[] {F_ID, F_TENANT, F_STATE, F_CREATED, F_KIND, F_OUTCOME},
                feedbackRow(PublicId.random()));

        gateway.list(TenantScoped.self(7L, requesterId), "FEEDBACK_TICKET", null, 10,
                new AdminFilter("  IN_PROGRESS  "));

        assertThat(db.wherePart()).as("过滤必须进 WHERE，不是取回全量再在 Java 里筛").contains("`state` = ?");
        assertThat(db.lastBindings()).as("两端空白不是状态值的一部分").contains("IN_PROGRESS")
                .doesNotContain("  IN_PROGRESS  ");
    }

    @Test
    @DisplayName("list：state 不是真实列的 subject 拒绝过滤，而不是收下参数返回全量")
    void stateFilterRefusesSubjectsWithoutRealStateColumn() {
        for (String subject : List.of("course", "board")) {
            assertThatThrownBy(() -> gateway.list(TenantScoped.self(7L, requesterId), subject, null, 10,
                    new AdminFilter("PUBLISHED")))
                    .isInstanceOf(V2Exception.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
        assertThat(db.executed()).as("拒绝发生在打库之前：一条查询都不许发出去").isEmpty();
    }

    @Test
    @DisplayName("order：联合派生表上的 state 与 biz_type 都是可筛列（切片一之前被投影身份判据挡掉）")
    void unionDerivedColumnsAreFilterable() {
        gateway.list(TenantScoped.self(7L, requesterId), "order", null, 10,
                new AdminFilter("PAID", null, "ERRAND", null));

        assertThat(db.wherePart()).as("两格各自一条等值谓词，且用派生表的限定名")
                .contains("`ord`.`state` = ?").contains("`ord`.`biz_type` = ?");
        assertThat(db.lastBindings()).contains("PAID", "ERRAND");
    }

    @Test
    @DisplayName("order：refunded_amount_minor 三分支都投影（二手实值 / 跑腿 null / VIP 实值）——管理台「已退」列的事实来源")
    void orderUnionProjectsRefundedAmountMinor() {
        gateway.list(TenantScoped.self(7L, requesterId), "order", null, 10,
                new AdminFilter(null, null, null, null));

        String sql = db.last().normalised();
        assertThat(sql).as("二手单的累计已退列进派生表")
                .contains("refunded_minor as refunded_amount_minor");
        assertThat(sql).as("跑腿单没有退款事实：null cast 占位，union 列对齐")
                .contains("cast(null as signed) as refunded_amount_minor");
        assertThat(sql).as("VIP 支付单的累计已退列进派生表")
                .contains("refunded_amount_minor, currency");
    }

    @Test
    @DisplayName("order：管理端能区分真实免费赠送单，其他订单分支不伪造赠送标记")
    void orderUnionProjectsExplicitFreeGiftFact() {
        gateway.list(TenantScoped.self(7L, requesterId), "order", null, 10,
                new AdminFilter(null, null, null, null));

        String sql = db.last().normalised();
        assertThat(sql).contains("free_gift as free_gift")
                .contains("cast(null as signed) as free_gift");
    }

    @Test
    @DisplayName("order：免费赠送筛选下推数据库并保持学校范围谓词")
    void freeGiftFilterIsAppliedInSql() {
        gateway.list(TenantScoped.self(7L, requesterId), "order", null, 10,
                new AdminFilter(null, null, "SECONDHAND", null, null, null, true));

        assertThat(db.wherePart()).contains("`ord`.`free_gift` = ?");
        assertThat(db.lastBindings()).contains(1);
    }

    @Test
    @DisplayName("course：keyword 下推成同一括号组里的两条 LIKE（多列 OR 不能被租户谓词拆开）")
    void keywordBecomesOneOrGroupOfLikes() {
        gateway.list(TenantScoped.self(7L, requesterId), "course", null, 10,
                new AdminFilter(null, " 高等数学 ", null, null));

        assertThat(db.wherePart()).as("两列 OR 必须包在一组里，否则 AND/OR 优先级会把租户条件吃掉")
                .containsPattern("\\((?:false or )?`name` like \\? or `code` like \\?\\)");
        assertThat(db.wherePart()).contains("`tenant_id` in").contains(" and (");
        assertThat(db.lastBindings()).as("两端空白先 trim，再包 %")
                .contains("%高等数学%").doesNotContain("% 高等数学 %");
    }

    @Test
    @DisplayName("user：keyword 只下推 display_name 明文列，手机号 HMAC 列不参与 LIKE")
    void userKeywordSearchesDisplayNameOnly() {
        gateway.list(TenantScoped.self(7L, requesterId), "user", null, 10,
                new AdminFilter(null, " 小明 ", null, null));

        assertThat(db.wherePart())
                .as("账号表可搜的明文列只有 display_name；phone 是 HMAC 索引，不能进 LIKE")
                .contains("`display_name` like ?")
                .doesNotContain("phone_hmac_index")
                .doesNotContain("`phone`");
        assertThat(db.lastBindings()).as("两端空白先 trim，再包 %")
                .contains("%小明%").doesNotContain("% 小明 %");
    }

    @Test
    @DisplayName("keyword 里的 % 与 _ 按字面量转义：搜「100%」不该退化成「任意后续」而返回全表")
    void likeMetaCharactersAreEscaped() {
        gateway.list(TenantScoped.self(7L, requesterId), "course", null, 10,
                new AdminFilter(null, "100%_期末", null, null));

        assertThat(db.lastBindings()).as("% 与 _ 前都要有转义符").contains("%100\\%\\_期末%");
    }

    @Test
    @DisplayName("content：reviewOnly 就是队列态那一格（submittedAt 不是队列判据，这里不参与过滤）")
    void reviewOnlyIsTheQueueStatePredicate() {
        gateway.list(TenantScoped.self(7L, requesterId), "content", null, 10,
                new AdminFilter(null, null, null, Boolean.TRUE));

        assertThat(db.wherePart()).contains("`state` = ?");
        assertThat(db.lastBindings()).as("队列 = UNDER_REVIEW，不是 PENDING_REVIEW 那个公开折叠值")
                .contains("UNDER_REVIEW").doesNotContain("PENDING_REVIEW");
    }

    @Test
    @DisplayName("reviewOnly=false 与 null 一样是「不参与查询」，不许变成 state <> UNDER_REVIEW")
    void reviewOnlyFalseIsNotAFilter() {
        gateway.list(TenantScoped.self(7L, requesterId), "content", null, 10,
                new AdminFilter(null, null, null, Boolean.FALSE));

        assertThat(db.wherePart()).as("只剩租户收窄与游标条件").doesNotContain("`state`");
        assertThat(db.wherePart()).contains("`tenant_id` in");
    }

    @Test
    @DisplayName("没有事实源的分量一律响亮拒绝：未登记可搜列的 subject 不许 LIKE，非联合表不许按 bizType 筛")
    void componentsWithoutFactSourceAreRefused() {
        // user 的 keyword 只登记 display_name（见上一条）；公告连明文可搜列都没登记：
        // 收下 keyword 却不过滤等于给管理员一个"看起来搜过"的全量页。
        assertThatThrownBy(() -> gateway.list(TenantScoped.self(7L, requesterId), "announcement", null, 10,
                new AdminFilter(null, "公告", null, null)))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> gateway.list(TenantScoped.self(7L, requesterId), "content", null, 10,
                new AdminFilter(null, null, "ERRAND", null)))
                .as("content 没有区分业务来源的列").isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> gateway.list(TenantScoped.self(7L, requesterId), "announcement", null, 10,
                new AdminFilter(null, null, null, Boolean.TRUE)))
                .as("公告没有「待处理队列」这一格事实").isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> gateway.list(TenantScoped.self(7L, requesterId), "content", null, 10,
                new AdminFilter(null, null, null, null, "VERIFIED")))
                .as("认证状态只有 user 登记了（它是 student_verification 的跨表推导值），"
                        + "内容侧拿它过滤必须拒绝而不是当没看见")
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(db.executed()).as("每一条拒绝都发生在打库之前：一条查询都不许发出去").isEmpty();
    }

    /**
     * user 的认证状态不是 account 上的列，而是 coalesce 出来的跨表推导值。
     *
     * <p>三条判据各盯一种退化：绑定数 +1 盯"参数收了却不进 WHERE"；{@code 'unverified') = ?} 这段
     * 相邻形状盯"拿一个看着像的列顶包"（换成 {@code status = ?} 就筛成账号状态了，页面上一切看着都对）；
     * 子查询里的 {@code sv.tenant_id = account.home_school_id} 盯"跨校认证记录让本校看起来已认证"。
     * 至于"下发的那一格确实是这条表达式"——它在真库上测（AdminReadModelIT 的 verification 段），
     * 拿 SQL 文本相等去钉一段子查询的渲染形状，只会把 jOOQ 的每次格式化都变成假红。
     */
    @Test
    @DisplayName("user：verification 进 WHERE 用的是那条 coalesce 表达式，值按绑定进去")
    void verificationFiltersThroughTheDerivedExpression() {
        gateway.list(TenantScoped.self(7L, requesterId), "user", null, 10, AdminFilter.none());
        int withoutFilter = db.lastBindings().length;
        assertThat(db.lastSql().toLowerCase(java.util.Locale.ROOT))
                .as("不带这一格时不该出现按值比较").doesNotContain("'unverified') = ?");

        gateway.list(TenantScoped.self(7L, requesterId), "user", null, 10,
                new AdminFilter(null, null, null, null, "  VERIFIED  "));

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).as("过滤侧比较的就是那条推导表达式").contains("'unverified') = ?");
        assertThat(sql).as("只认账号归属学校的那条记录").contains("and sv.tenant_id = account.home_school_id");
        assertThat(db.lastBindings()).as("多出来的那一枚绑定就是值（两端空白先 trim）")
                .hasSize(withoutFilter + 1).contains("VERIFIED").doesNotContain("  VERIFIED  ");
    }

    /**
     * 概况卡片的"已超时"与值班告警那条 Gauge（{@code JooqContentReviewSlaProbe}）必须同口径。
     *
     * <p>两处各写一遍谓词时，卡片说 0 条而告警说 3 条（或反过来）谁都不会红，而这两个数在同一个
     * 屏上并排展示、在处置表里指向同一个动作。断言清单与探针那条用例逐格相同（状态、
     * {@code IS NOT NULL}、已过 UTC now），任何一侧改了口径就有一侧先红。
     * 语句按谓词自定位，不按执行序号取——顺序变了要报"找不到/不止一条"，而不是安静地读到别的查询上。
     */
    @Test
    @DisplayName("queueOverview：\"已超时\"那一条只数 UNDER_REVIEW + 到期时刻非空 + 到期时刻已过")
    void queueOverviewOverdueSharesTheSlaCaliber() {
        java.time.Instant now = java.time.Instant.parse("2026-10-11T06:00:00Z");

        gateway.queueOverview(TenantScoped.self(7L, requesterId), now);

        List<RecordingDatabase.Executed> dueStatements = db.executed().stream()
                .filter(statement -> statement.wherePart().contains("review_due_at"))
                .toList();
        assertThat(dueStatements).as("六张队列里只该有一条按到期时刻计数").hasSize(1);
        RecordingDatabase.Executed overdue = dueStatements.get(0);
        assertThat(overdue.wherePart()).contains("`state` =");
        assertThat(overdue.wherePart()).contains("`review_due_at` is not null");
        assertThat(overdue.wherePart()).contains("`review_due_at` <");
        assertThat(overdue.bindings())
                .contains(com.feige.v2.content.domain.ContentStatus.UNDER_REVIEW.name(),
                        LocalDateTime.ofInstant(now, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("queueOverview：审批待办只数未过期的 PENDING（APPROVED 待执行、过期单都不计入）")
    void queueOverviewCountsPendingApprovals() {
        java.time.Instant now = java.time.Instant.parse("2026-10-11T06:00:00Z");
        gateway.queueOverview(TenantScoped.self(7L, requesterId), now);

        RecordingDatabase.Executed approvals = db.executed().stream()
                .filter(statement -> statement.normalised().contains("`operation_approval`"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("queueOverview 没有查询 operation_approval"));
        assertThat(approvals.normalised()).contains("select count(*)");
        assertThat(approvals.wherePart()).contains("`state` =");
        assertThat(approvals.wherePart()).contains("`tenant_id` in");
        assertThat(approvals.wherePart()).as("过期单必须从卡片里排除，否则会出现「卡片有、点进去没有」")
                .contains("`expires_at` >");
        assertThat(approvals.bindings()).contains("PENDING", 7L,
                LocalDateTime.ofInstant(now, ZoneOffset.UTC));
    }

    @Test
    void queueOverviewUsesFrozenFeedbackDeadlineWhenAvailable() {
        java.time.Instant now = java.time.Instant.parse("2026-10-11T06:00:00Z");
        gateway.queueOverview(TenantScoped.self(7L, requesterId), now);

        RecordingDatabase.Executed overdue = db.executed().stream()
                .filter(statement -> statement.normalised().contains("`feedback_ticket`")
                        && statement.wherePart().contains("`created_at`"))
                .findFirst().orElseThrow();
        assertThat(overdue.wherePart())
                .contains("`response_deadline` <=", "`response_deadline` is null", "`replied_at` is null");
        assertThat(overdue.bindings()).contains("OPEN", "HANDLING", 7L,
                LocalDateTime.ofInstant(now, ZoneOffset.UTC), LocalDateTime.ofInstant(now.minusSeconds(86_400), ZoneOffset.UTC));
    }

    @Test
    @DisplayName("funnel：二手四步 + 跑腿四步各一条窗口计数，支付/接单/送达/完成带 IS NOT NULL")
    void funnelCountsFourIndependentFactsInWindow() {
        java.time.Instant from = java.time.Instant.parse("2026-10-01T00:00:00Z");
        java.time.Instant to = java.time.Instant.parse("2026-10-08T00:00:00Z");

        gateway.funnel(TenantScoped.self(7L, requesterId), from, to);

        List<RecordingDatabase.Executed> statements = db.executed().stream()
                .filter(statement -> statement.normalised().contains("select count(*)"))
                .toList();
        assertThat(statements).as("二手四步 + 跑腿四步各一条计数，不多不少").hasSize(8);
        assertThat(statements).allSatisfy(statement -> {
            assertThat(statement.wherePart()).contains("`tenant_id` in");
            assertThat(statement.wherePart()).contains(">=");
            assertThat(statement.wherePart()).contains("<");
        });
        RecordingDatabase.Executed paid = statements.stream()
                .filter(statement -> statement.wherePart().contains("`paid_at`"))
                .findFirst().orElseThrow();
        assertThat(paid.wherePart()).contains("`paid_at` is not null");
        assertThat(statements.stream().filter(statement -> statement.wherePart().contains("`accepted_at`"))
                .findFirst().orElseThrow().wherePart()).contains("`accepted_at` is not null");
        assertThat(statements.stream().filter(statement -> statement.wherePart().contains("`delivered_at`"))
                .findFirst().orElseThrow().wherePart()).contains("`delivered_at` is not null");
        RecordingDatabase.Executed completed = statements.stream()
                .filter(statement -> statement.wherePart().contains("`completed_at`")
                        && statement.normalised().contains("`secondhand_order`"))
                .findFirst().orElseThrow();
        assertThat(completed.wherePart()).contains("`completed_at` is not null");
        assertThat(statements.stream().filter(statement -> statement.normalised()
                .contains("`secondhand_listing`")).count()).isEqualTo(1);
        assertThat(statements.stream().filter(statement -> statement.normalised()
                .contains("`secondhand_order`")).count()).isEqualTo(3);
        assertThat(statements.stream().filter(statement -> statement.normalised()
                .contains("`errand_order`")).count()).isEqualTo(4);
    }
}

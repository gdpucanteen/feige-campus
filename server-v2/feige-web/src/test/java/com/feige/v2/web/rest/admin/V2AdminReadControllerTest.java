package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.commerce.application.SecondhandCampusService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AdminReadGateway.AdminField;
import com.feige.v2.platform.port.AdminReadGateway.AdminRow;
import com.feige.v2.platform.port.AdminReadGateway.AdminStatRow;
import com.feige.v2.platform.port.OperationAuditGateway.AuditFilter;
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;
import com.feige.v2.platform.port.OperationAuditGateway.Outcome;

/**
 * 管理端读路径（12 条 GET）的交付面行为：每条路由 happy path + 未认证 401 +
 * 租户谓词校验（收窄集合只能来自服务端签发的 ActiveTenant，校级管理员无跨校通道）。
 */
@DisplayName("管理端列表 / 审计 / 统计读路径")
class V2AdminReadControllerTest {

    private static final PublicId ROW_ID = PublicId.random();

    /** 已类型化的路由：行视图按契约字段名直出（id/tenantId + 各自的事实列）。 */
    private static final String[] TYPED_PATHS = {"/contents", "/users", "/boards", "/announcements", "/pages",
            "/activities", "/courses", "/ratings", "/feedback"};

    /** 类型化行里有 state 直出的（users 状态叫 status、courses 无 state 列）。 */
    private static final String[] TYPED_WITH_STATE = {"/contents", "/boards", "/announcements", "/pages",
            "/activities", "/ratings", "/feedback"};

    /**
     * 各 subject 自己的一个合法 state 值（值域见 {@link AdminStateVocabulary}，与契约逐字同名）。
     * 这里刻意不共用一个值：共用的那一版把"每格各守各的值域"这件事测成了 0 分量。
     */
    private static final java.util.Map<String, String> TYPED_STATE = java.util.Map.of(
            "/contents", "PUBLISHED", "/boards", "ACTIVE", "/announcements", "DRAFT",
            "/pages", "PUBLISHED", "/activities", "OPEN", "/ratings", "HIDDEN", "/feedback", "HANDLING");

    private AdminQueryService adminQueries;
    private AdminAuditService adminAudit;
    private SecondhandCampusService campuses;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        adminQueries = mock(AdminQueryService.class);
        adminAudit = mock(AdminAuditService.class);
        campuses = mock(SecondhandCampusService.class);
        // V69 统计总览新增的两个聚合入口：默认按"空窗"打桩，单个用例可覆写
        lenient().when(adminQueries.queuesWithinTenant(any(), any()))
                .thenReturn(new AdminReadGateway.QueuesOverview(0, 0, 0, 0, 0, 0, 0, 0, 0));
        lenient().when(adminQueries.funnelWithinTenant(any(), any(), any()))
                .thenReturn(new AdminReadGateway.FunnelStats(0, 0, 0, 0, 0, 0, 0, 0));
        lenient().when(adminQueries.dailySeriesWithinTenant(any(), any(), any()))
                .thenReturn(List.of());
        // 运营驾驶舱存量事实（在售/均价/跑腿待接单/当日 DAU）：服务端实现恒返回记录，
        // 这里是 mock，不主动打桩会拿到 null 让控制器 NPE（不是生产缺陷）。单个用例可覆写。
        lenient().when(adminQueries.opsSnapshotWithinTenant(any(), any()))
                .thenReturn(new AdminReadGateway.OpsSnapshot(0, null, 0, 0));
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminReadController(adminQueries, adminAudit, authors(), campuses),
                V2AdminEndpointHarness.tenants());
    }

    private static AdminRow row(long tenantId) {
        return new AdminRow("user", ROW_ID, tenantId, "ACTIVE", V2AdminEndpointHarness.T0, List.of(
                new AdminField("nickname", "小明", false),
                new AdminField("phone", "138****0001", true),
                // §70 起这一格恒有值：漏了它，交付层的值域闸会直接把这一页判成 500（本轮实测）
                new AdminField("verification", "UNVERIFIED", false),
                // §74 起 role 也过闸：这一格同样必须是 ActorRole 里的真值，不能再拿占位串糊过去
                new AdminField("role", "STUDENT", false)));
    }

    /**
     * 每条类型化路由自己的行：state 用<b>该 subject 值域里的一个真值</b>。
     *
     * <p>§74 之前这里是"一行喂十条路由"，state 一律写 ACTIVE——那时网关不判、交付层也不判，
     * 于是这条判据实际上什么都没测。出参值域闸上线后那种写法会当场 500（内容页的 ACTIVE、
     * 反馈页的 ACTIVE 都不是各自列能写的值），所以每一格各用自己的事实值。
     */
    private static AdminRow rowFor(String path, long tenantId) {
        if ("/users".equals(path)) {
            return row(tenantId);
        }
        return rowWith(path, TYPED_STATE.getOrDefault(path, "-"), null, null);
    }



    /**
     * 造一条"某格域外"的行：state 槽与各 subject 的枚举字段都能单独替换，其余分量保持合法。
     * 只换被审的那一格，才能保证红是因那一格来的，而不是别处先炸。
     */
    private static AdminRow rowWith(String path, String state, String fieldName, String fieldValue) {
        List<AdminField> fields = new java.util.ArrayList<>();
        switch (path) {
            case "/users" -> {
                fields.add(new AdminField("nickname", "小明", false));
                fields.add(new AdminField("role", "STUDENT", false));
                fields.add(new AdminField("verification", "UNVERIFIED", false));
            }
            case "/contents" -> {
                fields.add(new AdminField("kind", "POST", false));
                fields.add(new AdminField("submittedAt", "2026-03-01T08:30:00", false));
            }
            case "/orders" -> {
                fields.add(new AdminField("bizType", "ERRAND", false));
                fields.add(new AdminField("amountMinor", "1200", false));
                fields.add(new AdminField("currency", "CNY", false));
            }
            case "/feedback" -> fields.add(new AdminField("category", "BUG", false));
            // §76 起这些格过了"到场闸"：夹具得给出该 subject 的那几枚事实列。
            // 刻意逐 subject 各写各的，不共用一行——共用那一版（§74 之前）会把"每格各守各的值域"
            // 测成 0 分量，这一轮不能再犯第二次。
            case "/boards" -> {
                fields.add(new AdminField("name", "失物招领", false));
                fields.add(new AdminField("sortIndex", "3", false));
            }
            case "/announcements" -> fields.add(new AdminField("title", "系统维护公告", false));
            case "/pages" -> {
                fields.add(new AdminField("key", "home", false));
                fields.add(new AdminField("version", "2", false));
                fields.add(new AdminField("headRevision", "3", false));
                fields.add(new AdminField("publishedRevision", "2", false));
            }
            case "/courses" -> {
                fields.add(new AdminField("code", "CS101", false));
                fields.add(new AdminField("name", "高等数学", false));
                // course.credit 是 DECIMAL(4,2) NULL：读模型原样交字符串，标度由真库决定（IT 里钉）
                fields.add(new AdminField("credit", "3.50", false));
            }
            case "/activities" -> {
                fields.add(new AdminField("title", "夜跑打卡", false));
                fields.add(new AdminField("startsAt", "2026-04-01T18:00:00", false));
                fields.add(new AdminField("endsAt", "2026-04-01T20:00:00", false));
            }
            case "/ratings" -> {
                fields.add(new AdminField("targetId", ROW_ID.value(), false));
                // course_rating.score 是 DECIMAL(3,1) NOT NULL，读模型原样投影成字符串
                fields.add(new AdminField("score", "4.5", false));
            }
            default -> { }
        }
        if (fieldName != null) {
            fields.removeIf(f -> f.name().equals(fieldName));
            fields.add(new AdminField(fieldName, fieldValue, false));
        }
        return new AdminRow("subject", ROW_ID, V2AdminEndpointHarness.TENANT_A, state,
                V2AdminEndpointHarness.T0, fields);
    }



    @Test
    @DisplayName("七条类型化路由全部 200：行视图按契约字段名直出（id/name/state/sortIndex 等）")
    void typedRoutesAnswerWithContractFieldNames() throws Exception {
        for (String path : TYPED_PATHS) {
            // 每一格各用自己的合法值：一行喂十条路由的那种写法，§74 的闸一上就会全红
            when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                    .thenReturn(new CursorPage<>(List.of(rowFor(path, V2AdminEndpointHarness.TENANT_A)), null, false));
            // 各路由的 ID 字段名随契约：users=userId、contents=contentId、其余=id
            String idField = path.equals("/users") ? "userId" : path.equals("/contents") ? "contentId" : "id";
            var result = mvc.perform(get("/api/v2/admin" + path).header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0]." + idField).value(ROW_ID.value()))
                    .andExpect(jsonPath("$.items[0].tenantId").value("101"))
                    .andReturn();
            // course 表没有 state 列（NO_STATE）、users 的状态列叫 status；其余类型化行直出 state
            if (java.util.Arrays.asList(TYPED_WITH_STATE).contains(path)) {
                String state = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(),
                        "$.items[0].state");
                org.assertj.core.api.Assertions.assertThat(state)
                        .as("%s 直出的应是它那台状态机的值，不是别的 subject 的值", path)
                        .isEqualTo(TYPED_STATE.get(path));
            }
        }
    }

    @Test
    @DisplayName("反馈列表直出结单结论：CLOSED 行带 outcome，管理员不必逐条拉详情")
    void feedbackRowExposesCloseOutcome() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(rowWith("/feedback", "CLOSED", "outcome", "RESOLVED")), null, false));
        mvc.perform(get("/api/v2/admin/feedback").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("CLOSED"))
                .andExpect(jsonPath("$.items[0].outcome").value("RESOLVED"));

        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(rowWith("/feedback", "HANDLING", null, null)), null, false));
        mvc.perform(get("/api/v2/admin/feedback").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].outcome").doesNotExist());
    }

    @Test
    @DisplayName("租户谓词来自服务端上下文：调用服务的 ActiveTenant 恒为令牌租户，路径写不进 schoolId")
    void tenantPredicateComesFromServerContext() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(row(V2AdminEndpointHarness.TENANT_A)), null, false));

        mvc.perform(get("/api/v2/admin/users?cursor=&limit=50")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(adminQueries).listWithinTenant(actor.capture(), eq("user"), any(), eq(50),
                eq(AdminReadGateway.AdminFilter.none()));
        org.assertj.core.api.Assertions.assertThat(actor.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("GET /audit-logs：默认查本人审计，管理员可显式换 actorId 过滤")
    void listsAuditLogs() throws Exception {
        OperationAuditEntry entry = OperationAuditEntry.of(PublicId.random(), V2AdminEndpointHarness.TENANT_A,
                V2AdminEndpointHarness.ADMIN, com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN,
                "ACCOUNT_BAN", "account", PublicId.random(), "屡次发布违规内容", "trace-1", "10.1.2.0/24",
                V2AdminEndpointHarness.T0);
        when(adminAudit.listForActor(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(entry), null, false));

        mvc.perform(get("/api/v2/admin/audit-logs").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action").value("ACCOUNT_BAN"))
                .andExpect(jsonPath("$.items[0].ipMasked").value("10.1.2.0/24"))
                .andExpect(jsonPath("$.items[0].tenantId").value("101"));
    }

    @Test
    @DisplayName("GET /audit-logs 的 state 是三态下发：ALLOWED→APPLIED、DENIED→DENIED、列为 NULL→UNKNOWN")
    void auditStateReflectsTheStoredOutcome() throws Exception {
        // 三条只有 outcome 不同：如果交付层还像 V28 之前那样恒发 APPLIED，这三行会一模一样，
        // 而"被门禁拒过"这件事就又在管理端消失一次（capability.ts 曾为此专门登记过一条）。
        OperationAuditEntry allowed = entryWithOutcome(Outcome.ALLOWED);
        OperationAuditEntry denied = entryWithOutcome(Outcome.DENIED);
        OperationAuditEntry legacy = entryWithOutcome(null);
        when(adminAudit.listForActor(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(allowed, denied, legacy), null, false));

        mvc.perform(get("/api/v2/admin/audit-logs").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("APPLIED"))
                .andExpect(jsonPath("$.items[1].state").value("DENIED"))
                // 第三行是 V28 之前写入的：库里没有结论，折成 APPLIED 等于替一次可能被拒的动作出具"已执行"
                .andExpect(jsonPath("$.items[2].state").value("UNKNOWN"));
    }

    private static OperationAuditEntry entryWithOutcome(Outcome outcome) {
        return new OperationAuditEntry(PublicId.random(), V2AdminEndpointHarness.TENANT_A,
                V2AdminEndpointHarness.ADMIN, com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN,
                "ACCOUNT_BAN", "account", PublicId.random(), null, null, "屡次发布违规内容", null,
                "trace-1", "10.1.2.0/24", V2AdminEndpointHarness.T0, outcome);
    }

    @Test
    @DisplayName("GET /audit-logs 的 action/from/to 必须穿进查询：收了参数不筛，等于给出一份假的核查清单")
    void auditFiltersReachTheQuery() throws Exception {
        when(adminAudit.listForActor(any(), any(), any(), anyInt(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/admin/audit-logs?action=FORCE_REFUND"
                        + "&from=2026-03-01T00:00:00Z&to=2026-03-02T00:00:00Z")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<AuditFilter> filter = ArgumentCaptor.forClass(AuditFilter.class);
        org.mockito.Mockito.verify(adminAudit)
                .listForActor(any(), any(), org.mockito.ArgumentMatchers.isNull(), anyInt(), filter.capture());
        org.assertj.core.api.Assertions.assertThat(filter.getValue().action()).isEqualTo("FORCE_REFUND");
        org.assertj.core.api.Assertions.assertThat(filter.getValue().from())
                .isEqualTo(java.time.Instant.parse("2026-03-01T00:00:00Z"));
        org.assertj.core.api.Assertions.assertThat(filter.getValue().to())
                .isEqualTo(java.time.Instant.parse("2026-03-02T00:00:00Z"));
    }

    @Test
    @DisplayName("缺省查询：三个筛选项都没给时是 NONE 语义（动作码为空、不设时间窗）")
    void auditWithoutFiltersUsesUnconstrainedFilter() throws Exception {
        when(adminAudit.listForActor(any(), any(), any(), anyInt(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/admin/audit-logs").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<AuditFilter> filter = ArgumentCaptor.forClass(AuditFilter.class);
        org.mockito.Mockito.verify(adminAudit)
                .listForActor(any(), any(), org.mockito.ArgumentMatchers.isNull(), anyInt(), filter.capture());
        org.assertj.core.api.Assertions.assertThat(filter.getValue().hasAction()).isFalse();
        org.assertj.core.api.Assertions.assertThat(filter.getValue().from()).isNull();
        org.assertj.core.api.Assertions.assertThat(filter.getValue().to()).isNull();
        org.assertj.core.api.Assertions.assertThat(filter.getValue().hasStates())
                .as("没给 state 时不得凭空加结论谓词——那会把 V28 之前结论为 NULL 的行筛掉")
                .isFalse();
    }

    @Test
    @DisplayName("GET /audit-logs 的 state 穿进查询；FAILED 与错拼都 400，不是\"筛出一个空集\"糊弄过去")
    void auditStateFilterReachesQueryAndRejectsUnwritableValues() throws Exception {
        when(adminAudit.listForActor(any(), any(), any(), anyInt(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/admin/audit-logs?state=DENIED").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        ArgumentCaptor<AuditFilter> filter = ArgumentCaptor.forClass(AuditFilter.class);
        org.mockito.Mockito.verify(adminAudit)
                .listForActor(any(), any(), org.mockito.ArgumentMatchers.isNull(), anyInt(), filter.capture());
        org.assertj.core.api.Assertions.assertThat(filter.getValue().states())
                .containsExactly(com.feige.v2.platform.port.OperationAuditGateway.StateFilter.DENIED);

        // FAILED 在响应的 state 枚举里，但本系统今天不会写入它：按它筛必然 0 行，
        // 那是在替"没发生过的事"出具"查过了"，所以取值域里根本不接受它。
        for (String bad : java.util.List.of("FAILED", "failed", "SOMETHING")) {
            mvc.perform(get("/api/v2/admin/audit-logs?state=" + bad)
                            .header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    @DisplayName("GET /audit-logs 的 actorId 形状错回 400：裸 PublicId.parse 会把用户输入错报成 500")
    void malformedActorIdIsBadRequestNotServerError() throws Exception {
        mvc.perform(get("/api/v2/admin/audit-logs?actorId=not-a-uuid")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(adminAudit);
    }

    @Test
    @DisplayName("GET /stats/overview：本校口径聚合，scope=CURRENT_TENANT 且明细只含本校")
    void statsOverviewIsTenantScoped() throws Exception {
        when(adminQueries.overviewWithinTenant(any(), any(), any()))
                .thenReturn(List.of(
                        new AdminStatRow(V2AdminEndpointHarness.TENANT_A, "overview", "orderCount", 42L),
                        new AdminStatRow(V2AdminEndpointHarness.TENANT_A, "overview", "gmvAmountMinor", 990_00L)));

        mvc.perform(get("/api/v2/admin/stats/overview?rangeDays=7")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("CURRENT_TENANT"))
                .andExpect(jsonPath("$.tenantId").value("101"))
                .andExpect(jsonPath("$.rangeDays").value(7))
                .andExpect(jsonPath("$.totals.orderCount").value(42))
                .andExpect(jsonPath("$.totals.gmvAmountMinor").value(99000))
                .andExpect(jsonPath("$.tenants[0].tenantId").value("101"))
                // V69：队列存量与序列点在响应里各有自己的坐标
                .andExpect(jsonPath("$.queues.pendingContentCount").value(0))
                .andExpect(jsonPath("$.series").isArray());
    }

    @Test
    @DisplayName("V69：显式 from/to 优先于 rangeDays，队列存量按服务端口径回传")
    void statsOverviewAcceptsExplicitWindowAndQueues() throws Exception {
        when(adminQueries.overviewWithinTenant(any(), any(), any())).thenReturn(List.of());
        when(adminQueries.queuesWithinTenant(any(), any()))
                .thenReturn(new AdminReadGateway.QueuesOverview(3, 1, 2, 4, 5, 6, 7, 8, 0));
        when(adminQueries.funnelWithinTenant(any(), any(), any()))
                .thenReturn(new AdminReadGateway.FunnelStats(10, 6, 4, 2, 9, 7, 5, 3));
        when(adminQueries.dailySeriesWithinTenant(any(), any(), any())).thenReturn(List.of(
                new AdminReadGateway.DailySeriesRow("2026-10-08", "newContentCount", 7L),
                new AdminReadGateway.DailySeriesRow("2026-10-08", "secondhandGiftOrderCount", 2L),
                new AdminReadGateway.DailySeriesRow("2026-10-08", "secondhandGiftOrderCompletedCount", 1L),
                new AdminReadGateway.DailySeriesRow("2026-10-08", "secondhandOfflineSoldListingCount", 3L)));

        mvc.perform(get("/api/v2/admin/stats/overview?from=2026-10-01T00:00:00Z&to=2026-10-09T00:00:00Z")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-10-01T00:00:00Z"))
                .andExpect(jsonPath("$.queues.pendingContentCount").value(3))
                .andExpect(jsonPath("$.queues.overdueContentCount").value(1))
                .andExpect(jsonPath("$.queues.openRescueTaskCount").value(7))
                .andExpect(jsonPath("$.queues.pendingApprovalCount").value(8))
                .andExpect(jsonPath("$.funnel.listingCreatedCount").value(10))
                .andExpect(jsonPath("$.funnel.orderCreatedCount").value(6))
                .andExpect(jsonPath("$.funnel.orderPaidCount").value(4))
                .andExpect(jsonPath("$.funnel.orderCompletedCount").value(2))
                .andExpect(jsonPath("$.funnel.errandOrderCreatedCount").value(9))
                .andExpect(jsonPath("$.funnel.errandOrderAcceptedCount").value(7))
                .andExpect(jsonPath("$.funnel.errandOrderDeliveredCount").value(5))
                .andExpect(jsonPath("$.funnel.errandOrderCompletedCount").value(3))
                .andExpect(jsonPath("$.series[0].date").value("2026-10-08"))
                .andExpect(jsonPath("$.series[0].newContentCount").value(7))
                .andExpect(jsonPath("$.series[0].secondhandGiftOrderCount").value(2))
                .andExpect(jsonPath("$.series[0].secondhandGiftOrderCompletedCount").value(1))
                .andExpect(jsonPath("$.series[0].secondhandOfflineSoldListingCount").value(3));
    }

    @Test
    void secondhandEfficiencyIsOptInAndUsesTrustedSchoolAndCutoff() throws Exception {
        var from = java.time.Instant.parse("2026-10-01T00:00:00Z");
        var cutoff = java.time.Instant.parse("2026-10-21T00:00:00Z");
        var filter = new AdminReadGateway.SecondhandEfficiencyFilter("BOOKS", "F2F");
        when(adminQueries.secondhandEfficiencyWithinTenant(any(), eq(from), eq(cutoff), eq(filter)))
                .thenReturn(new AdminReadGateway.SecondhandEfficiency(10, 2, 3, 4, 129_600L, 1));
        String path = "/api/v2/admin/stats/overview?from=" + from + "&to=" + cutoff;
        mvc.perform(get(path).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secondhandEfficiency").doesNotExist());
        org.mockito.Mockito.verify(adminQueries, org.mockito.Mockito.never())
                .secondhandEfficiencyWithinTenant(any(), any(), any(), any());

        mvc.perform(get(path + "&includeSecondhandEfficiency=true&schoolId=9999"
                        + "&secondhandCategory=BOOKS&secondhandTradeMode=F2F")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secondhandEfficiency.version").value(2))
                .andExpect(jsonPath("$.secondhandEfficiency.category").value("BOOKS"))
                .andExpect(jsonPath("$.secondhandEfficiency.tradeMode").value("F2F"))
                .andExpect(jsonPath("$.secondhandEfficiency.asOf").value(cutoff.toString()))
                .andExpect(jsonPath("$.secondhandEfficiency.matureListingCount").value(10))
                .andExpect(jsonPath("$.secondhandEfficiency.immatureListingCount").value(2))
                .andExpect(jsonPath("$.secondhandEfficiency.soldWithinSevenDaysCount").value(3))
                .andExpect(jsonPath("$.secondhandEfficiency.completedListingCount").value(4))
                .andExpect(jsonPath("$.secondhandEfficiency.medianCompletionSeconds").value(129600))
                .andExpect(jsonPath("$.secondhandEfficiency.fullyRefundedOrderCount").value(1));
        var actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(adminQueries).secondhandEfficiencyWithinTenant(actor.capture(), eq(from), eq(cutoff),
                eq(filter));
        org.junit.jupiter.api.Assertions.assertEquals(101L, actor.getValue().tenantId());
        mvc.perform(get(path + "&includeSecondhandEfficiency=true&secondhandTradeMode=UNKNOWN")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(path + "&includeSecondhandEfficiency=true&secondhandCategory=" + "x".repeat(33))
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void secondhandCompletionGroupsAreOptInAndUseTheCurrentSchool() throws Exception {
        var from = java.time.Instant.parse("2026-10-01T00:00:00Z");
        var cutoff = java.time.Instant.parse("2026-10-21T00:00:00Z");
        var groups = List.of(
                new AdminReadGateway.SecondhandCompletionGroup("ERRAND", "WECHAT_FALLBACK", 4, 0, 1),
                new AdminReadGateway.SecondhandCompletionGroup("IN_PERSON", "NO_PAYMENT", 0, 2, 0));
        when(adminQueries.secondhandCompletionGroupsWithinTenant(any(), eq(from), eq(cutoff))).thenReturn(groups);
        String path = "/api/v2/admin/stats/overview?from=" + from + "&to=" + cutoff;
        mvc.perform(get(path).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secondhandCompletions").doesNotExist());
        org.mockito.Mockito.verify(adminQueries, org.mockito.Mockito.never())
                .secondhandCompletionGroupsWithinTenant(any(), any(), any());
        mvc.perform(get(path + "&includeSecondhandCompletions=true&schoolId=9999")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secondhandCompletions.asOf").value(cutoff.toString()))
                .andExpect(jsonPath("$.secondhandCompletions.groups[0].deliveryMode").value("ERRAND"))
                .andExpect(jsonPath("$.secondhandCompletions.groups[0].paymentChannel").value("WECHAT_FALLBACK"))
                .andExpect(jsonPath("$.secondhandCompletions.groups[0].paidOrderCount").value(4))
                .andExpect(jsonPath("$.secondhandCompletions.groups[0].fullyRefundedOrderCount").value(1))
                .andExpect(jsonPath("$.secondhandCompletions.groups[1].giftOrderCount").value(2));
        var actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(adminQueries).secondhandCompletionGroupsWithinTenant(actor.capture(), eq(from), eq(cutoff));
        org.junit.jupiter.api.Assertions.assertEquals(101L, actor.getValue().tenantId());
    }

    @Test
    @DisplayName("GET /stats/overview 走具名指标入口：\"overview\" 不是 subjectType，按表数行永远拿不到七个指标")
    void secondhandCampusOnlyFiltersTheRequestedSecondhandBlocks() throws Exception {
        var from = java.time.Instant.parse("2026-10-08T00:00:00Z");
        var cutoff = java.time.Instant.parse("2026-10-10T00:00:00Z");
        PublicId campus = PublicId.random();
        PublicId foreignCampus = PublicId.random();
        org.mockito.Mockito.doThrow(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND.of("校区未在当前学校登记"))
                .when(campuses).requireKnown(V2AdminEndpointHarness.TENANT_A, foreignCampus);
        var filter = new AdminReadGateway.SecondhandEfficiencyFilter(null, null, campus);
        when(adminQueries.secondhandEfficiencyWithinTenant(any(), eq(from), eq(cutoff), eq(filter)))
                .thenReturn(new AdminReadGateway.SecondhandEfficiency(8, 0, 0, 0, null, 0));
        when(adminQueries.secondhandCompletionGroupsWithinTenant(any(), eq(from), eq(cutoff), eq(campus)))
                .thenReturn(List.of());

        String path = "/api/v2/admin/stats/overview?from=" + from + "&to=" + cutoff;
        mvc.perform(get(path + "&campusId=" + campus.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(path + "&includeSecondhandCompletions=true&campusId=invalid")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(path + "&includeSecondhandCompletions=true&schoolId=" + V2AdminEndpointHarness.TENANT_B
                        + "&campusId=" + foreignCampus.value()).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());
        mvc.perform(get(path + "&includeSecondhandEfficiency=true&includeSecondhandCompletions=true&campusId="
                        + campus.value()).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secondhandEfficiency.campusId").value(campus.value()))
                .andExpect(jsonPath("$.secondhandEfficiency.matureListingCount").value(8))
                .andExpect(jsonPath("$.secondhandCompletions.campusId").value(campus.value()));
    }

    @Test
    void statsOverviewUsesNamedMetrics() throws Exception {
        when(adminQueries.overviewWithinTenant(any(), any(), any())).thenReturn(List.of());

        mvc.perform(get("/api/v2/admin/stats/overview").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(adminQueries).overviewWithinTenant(actor.capture(), any(), any());
        org.mockito.Mockito.verify(adminQueries, org.mockito.Mockito.never())
                .statsWithinTenant(any(), any(), any(), any());
        org.assertj.core.api.Assertions.assertThat(actor.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("未认证 401（TENANT_CONTEXT_MISSING），请求不进入 Controller")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/admin/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(adminQueries);
    }

    @Test
    @DisplayName("非管理角色 403：学生令牌进不了管理端读路径")
    void studentRoleIsRejected() throws Exception {
        mvc.perform(get("/api/v2/admin/orders").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(adminQueries);
    }

    @Test
    @DisplayName("审计跨租户拒绝：校级管理员查询他校 actor 的审计走 listForActor 本校谓词（服务内收窄）")
    void auditQueryKeepsTenantPredicate() throws Exception {
        when(adminAudit.listForActor(any(), any(), any(), anyInt(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/admin/audit-logs?actorId=" + PublicId.random())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(adminAudit).listForActor(actor.capture(), any(), any(), anyInt(), any());
        org.assertj.core.api.Assertions.assertThat(actor.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    private static com.feige.v2.content.port.AuthorQueryPort authors() {
        return new com.feige.v2.content.port.AuthorQueryPort() {
            @Override public java.util.Optional<com.feige.v2.contracts.identity.AuthorSnapshot> findAuthor(
                    com.feige.v2.kernel.id.PublicId authorId) { return java.util.Optional.empty(); }
            @Override public com.feige.v2.kernel.id.PublicId pseudonymFor(com.feige.v2.kernel.id.PublicId authorId,
                    long schoolId) { return com.feige.v2.kernel.id.PublicId.random(); }
            @Override public boolean connected(com.feige.v2.kernel.id.PublicId left,
                    com.feige.v2.kernel.id.PublicId right) { return false; }
        };
    }
    @Test
    @DisplayName("GET /announcements?state=DRAFT：state 穿进服务层的过滤器，不再收下就丢")
    void announcementsThreadStateIntoFilter() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(java.util.List.of(), null, false));

        mvc.perform(get("/api/v2/admin/announcements?state=DRAFT")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<AdminReadGateway.AdminFilter> filter =
                ArgumentCaptor.forClass(AdminReadGateway.AdminFilter.class);
        org.mockito.Mockito.verify(adminQueries)
                .listWithinTenant(any(), eq("announcement"), any(), anyInt(), filter.capture());
        org.assertj.core.api.Assertions.assertThat(filter.getValue().state()).isEqualTo("DRAFT");
    }

    @Test
    @DisplayName("GET /boards（契约本来就没有 state 参数）：下的是「不参与查询」，不是替调用方猜一个")
    void boardsPassEmptyFilter() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(java.util.List.of(), null, false));

        mvc.perform(get("/api/v2/admin/boards").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        org.mockito.Mockito.verify(adminQueries).listWithinTenant(any(), eq("board"), any(), anyInt(),
                org.mockito.ArgumentMatchers.eq(AdminReadGateway.AdminFilter.none()));
    }

    // ------------------------------------------------------------- C4 切片三：参数进 SQL + 值域收口

    /** 抓下服务端最后一次收到的过滤分量（同一条路由在一个用例里被打两次时读最后一次）。 */
    private AdminReadGateway.AdminFilter capturedFilter(String subjectType) {
        ArgumentCaptor<AdminReadGateway.AdminFilter> captor =
                ArgumentCaptor.forClass(AdminReadGateway.AdminFilter.class);
        org.mockito.Mockito.verify(adminQueries, org.mockito.Mockito.atLeastOnce())
                .listWithinTenant(any(), eq(subjectType), any(), anyInt(), captor.capture());
        List<AdminReadGateway.AdminFilter> all = captor.getAllValues();
        org.assertj.core.api.Assertions.assertThat(all).as("%s 至少被打过一次", subjectType).isNotEmpty();
        return all.get(all.size() - 1);
    }

    private void stubEmpty() {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(), null, false));
    }

    @Test
    @DisplayName("GET /contents：state 与 reviewOnly 都穿进查询；reviewOnly=false 归一成「不参与」")
    void contentsFiltersReachQuery() throws Exception {
        stubEmpty();
        mvc.perform(get("/api/v2/admin/contents?state=UNDER_REVIEW&reviewOnly=true")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(capturedFilter("content").state()).isEqualTo("UNDER_REVIEW");
        org.assertj.core.api.Assertions.assertThat(capturedFilter("content").reviewOnly()).isEqualTo(Boolean.TRUE);

        stubEmpty();
        mvc.perform(get("/api/v2/admin/contents?reviewOnly=false")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(capturedFilter("content").reviewOnly())
                .as("false 不是「筛掉队列里的那些」的反义谓词，而是不参与查询")
                .isNull();
    }

    @Test
    @DisplayName("GET /contents：日期区间/标题关键词/类型/置顶/机审全部穿进下推过滤器，非法值 400")
    void contentsNewFiltersReachQueryAndValidate() throws Exception {
        stubEmpty();
        mvc.perform(get("/api/v2/admin/contents?createdFrom=2026-12-19T16:00:00Z"
                        + "&createdTo=2026-12-20T16:00:00Z&keyword=lost&kind=LOST_AND_FOUND&pinned=true&machine=NONE")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        AdminReadGateway.AdminFilter filter = capturedFilter("content");
        org.assertj.core.api.Assertions.assertThat(filter.createdFrom())
                .isEqualTo(java.time.Instant.parse("2026-12-19T16:00:00Z"));
        org.assertj.core.api.Assertions.assertThat(filter.createdTo())
                .isEqualTo(java.time.Instant.parse("2026-12-20T16:00:00Z"));
        org.assertj.core.api.Assertions.assertThat(filter.keyword()).isEqualTo("lost");
        org.assertj.core.api.Assertions.assertThat(filter.contentKind()).isEqualTo("LOST_AND_FOUND");
        org.assertj.core.api.Assertions.assertThat(filter.pinned()).isTrue();
        org.assertj.core.api.Assertions.assertThat(filter.machineDecision()).isEqualTo("NONE");

        // 日期上界必须晚于下界；kind / machine 域外值、超长关键词都在进 SQL 前 400。
        mvc.perform(get("/api/v2/admin/contents?createdFrom=2026-12-20T16:00:00Z"
                        + "&createdTo=2026-12-20T16:00:00Z")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/contents?kind=NOT_A_CONTENT_KIND")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/contents?machine=MAYBE")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/contents?keyword=" + "x".repeat(65))
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /contents?state=PENDING_REVIEW → 400：那是公开读路径折叠出来的词，列里写不出它")
    void contentsRefuseTheFabricatedState() throws Exception {
        stubEmpty();
        for (String fabricated : List.of("PENDING_REVIEW", "FOLDED", "REMOVED", "OFFLINE")) {
            mvc.perform(get("/api/v2/admin/contents?state=" + fabricated)
                            .header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        org.mockito.Mockito.verifyNoMoreInteractions(adminQueries);
    }

    @Test
    @DisplayName("GET /orders：bizType 与 state 穿进查询；REFUNDING（旧输入框的示例值）与错拼业务都 400")
    void ordersFiltersReachQueryAndRefuseForeignValues() throws Exception {
        stubEmpty();
        mvc.perform(get("/api/v2/admin/orders?bizType=ERRAND&state=ACCEPTED")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        AdminReadGateway.AdminFilter order = capturedFilter("order");
        org.assertj.core.api.Assertions.assertThat(order.bizType()).isEqualTo("ERRAND");
        org.assertj.core.api.Assertions.assertThat(order.state()).isEqualTo("ACCEPTED");

        stubEmpty();
        mvc.perform(get("/api/v2/admin/orders?bizType=SECONDHAND&freeGift=true")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(capturedFilter("order").freeGift()).isTrue();

        stubEmpty();
        // REFUNDING/AWAITING_ACCEPT 属于 payment_state/settlement_state 那两列，不在 order_state 里
        for (String bad : List.of("REFUNDING", "AWAITING_ACCEPT", "refund")) {
            mvc.perform(get("/api/v2/admin/orders?state=" + java.net.URLEncoder.encode(bad,
                            java.nio.charset.StandardCharsets.UTF_8))
                            .header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/v2/admin/orders?bizType=CATERING").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/orders?bizType=ERRAND&freeGift=true")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /orders：refundedAmountMinor 按行如实投影——有退款事实行下发、无事实行省略（契约可选，省略≠0）")
    void ordersProjectRefundedAmountPerRow() throws Exception {
        // 有退款事实的行（二手/VIP）：契约可选字段随行下发
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(
                        rowWith("/orders", "PAID", "refundedAmountMinor", "300")), null, false));
        mvc.perform(get("/api/v2/admin/orders").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].refundedAmountMinor").value(300));

        // 跑腿单没有退款事实：字段整格省略（NON_NULL 序列化），绝不补 0 冒充事实
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(
                        rowWith("/orders", "PAID", null, null)), null, false));
        mvc.perform(get("/api/v2/admin/orders").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].refundedAmountMinor").doesNotExist());
    }

    @Test
    @DisplayName("GET /orders：赠送标记只由明确订单事实下发，不从金额零推断")
    void ordersProjectExplicitFreeGiftFact() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(
                        rowWith("/orders", "RESERVED", "freeGift", "1")), null, false));
        mvc.perform(get("/api/v2/admin/orders").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].freeGift").value(true));

        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(
                        rowWith("/orders", "PAID", null, null)), null, false));
        mvc.perform(get("/api/v2/admin/orders").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].freeGift").doesNotExist());
    }

    @Test
    @DisplayName("GET /courses?keyword 穿进查询；超过契约的 64 字符上限 400 而不是发一条没用的 LIKE")
    void coursesKeywordReachesQueryAndLengthIsEnforced() throws Exception {
        stubEmpty();
        // get(String) 会把入参当 URI 模板（不解码），中文关键字要证明"原样穿进查询"必须走 URI 形式
        mvc.perform(get(java.net.URI.create("/api/v2/admin/courses?keyword=%E9%AB%98%E7%AD%89"))
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(capturedFilter("course").keyword()).isEqualTo("高等");

        stubEmpty();
        mvc.perform(get("/api/v2/admin/courses?keyword=" + "x".repeat(65))
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("切片一那五条路由的 state：合法值 200 并穿进查询，域外值 400（旧选项里有四枚是编的）")
    void sliceOneRoutesRefuseValuesTheirColumnCannotHold() throws Exception {
        // 每条路由：[读主体（控制器传给网关的 subjectType）, 合法值, 本切片之前下拉里真摆着的编造值]
        java.util.Map<String, String[]> cases = new java.util.LinkedHashMap<>();
        cases.put("announcements", new String[] {"announcement", "EXPIRED", "OFFLINE"});
        cases.put("pages", new String[] {"page", "ARCHIVED", "OFFLINE"});
        cases.put("activities", new String[] {"activity", "OPEN", "PUBLISHED"});
        cases.put("ratings", new String[] {"rating", "HIDDEN", "REMOVED"});
        cases.put("feedback", new String[] {"feedback", "HANDLING", "RESOLVED"});
        for (java.util.Map.Entry<String, String[]> entry : cases.entrySet()) {
            String subject = entry.getValue()[0];
            stubEmpty();
            mvc.perform(get("/api/v2/admin/" + entry.getKey() + "?state=" + entry.getValue()[1])
                            .header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isOk());
            org.assertj.core.api.Assertions.assertThat(capturedFilter(subject).state())
                    .as("%s 的合法值必须原样进查询", entry.getKey())
                    .isEqualTo(entry.getValue()[1]);

            stubEmpty();
            mvc.perform(get("/api/v2/admin/" + entry.getKey() + "?state=" + entry.getValue()[2])
                            .header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    @DisplayName("GET /contents 的行视图带出 pinned/collapsed：折叠与置顶不是状态，页面无从判断该哪枚按钮")
    void contentRowCarriesTheTwoFlagColumns() throws Exception {
        AdminRow flagged = new AdminRow("content", ROW_ID, V2AdminEndpointHarness.TENANT_A, "PUBLISHED",
                V2AdminEndpointHarness.T0, List.of(
                new AdminField("kind", "POST", false),
                new AdminField("title", "高等数学", false),
                new AdminField("pinned", "true", false),
                new AdminField("collapsed", "false", false)));
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(flagged), null, false));

        mvc.perform(get("/api/v2/admin/contents").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].pinned").value(true))
                .andExpect(jsonPath("$.items[0].collapsed").value(false));
    }

    // ------------------------------------------------- C4 切片四：users 的 verification

    @Test
    @DisplayName("GET /users?verification 穿进查询；域外值 400 且一条查询都不发")
    void usersVerificationReachesQueryAndRefusesForeignValues() throws Exception {
        stubEmpty();
        mvc.perform(get("/api/v2/admin/users?verification=VERIFIED")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        AdminReadGateway.AdminFilter user = capturedFilter("user");
        org.assertj.core.api.Assertions.assertThat(user.verification()).isEqualTo("VERIFIED");
        org.assertj.core.api.Assertions.assertThat(user.hasVerification()).isTrue();

        // APPROVED / PENDING 之类是"审核动作"的词汇；这一列的词汇只有 VerificationStatus 六格。
        // 收下一个筛不中的值 = 给管理员一份"这学校没人认证通过"的核查结论，而真相是"没人处在这个值"。
        int beforeRefusals = org.mockito.Mockito.mockingDetails(adminQueries).getInvocations().size();
        for (String bad : List.of("APPROVED", "PENDING_APPROVED", "verified", "NONE", "ACTIVE")) {
            mvc.perform(get("/api/v2/admin/users?verification=" + bad)
                            .header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        org.assertj.core.api.Assertions.assertThat(
                        org.mockito.Mockito.mockingDetails(adminQueries).getInvocations())
                .as("400 全部发生在打库之前（ACTIVE 是账号状态，不是认证状态：拿它筛 verification 会筛出一空页）")
                .hasSize(beforeRefusals);
    }

    @Test
    @DisplayName("GET /users?keyword 穿进查询；超过契约 64 字符 400，而不是发一条没用的 LIKE")
    void usersKeywordReachesQueryAndRefusesOverlongValues() throws Exception {
        stubEmpty();
        mvc.perform(get(java.net.URI.create("/api/v2/admin/users?keyword=%E5%B0%8F%E6%98%8E"))
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        AdminReadGateway.AdminFilter user = capturedFilter("user");
        org.assertj.core.api.Assertions.assertThat(user.keyword()).isEqualTo("小明");
        org.assertj.core.api.Assertions.assertThat(user.hasKeyword()).isTrue();

        int beforeRefusals = org.mockito.Mockito.mockingDetails(adminQueries).getInvocations().size();
        mvc.perform(get("/api/v2/admin/users?keyword=" + "x".repeat(65))
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        org.assertj.core.api.Assertions.assertThat(
                        org.mockito.Mockito.mockingDetails(adminQueries).getInvocations())
                .as("400 发生在打库之前：超长关键字不许进 SQL")
                .hasSize(beforeRefusals);
    }

    @Test
    @DisplayName("GET /users 的行视图带出 verification：契约已把它列为必发项，页面靠它渲染那一列")
    void userRowCarriesTheDerivedVerification() throws Exception {
        AdminRow derived = new AdminRow("user", ROW_ID, V2AdminEndpointHarness.TENANT_A, "ACTIVE",
                V2AdminEndpointHarness.T0, List.of(
                        new AdminField("nickname", "小明", false),
                        new AdminField("phone", "138****0001", true),
                        new AdminField("role", "STUDENT", false),
                        // 网关下发的是那条 coalesce 子查询的结果：从未提交认证 = UNVERIFIED，不是 null
                        new AdminField("verification", "UNVERIFIED", false)));
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(derived), null, false));

        mvc.perform(get("/api/v2/admin/users").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].verification").value("UNVERIFIED"))
                .andExpect(jsonPath("$.items[0].role").value("STUDENT"));
    }

    @Test
    @DisplayName("库里那一格写着契约说不出的认证状态：这一页报错并点名账号，不把陌生串发给页面也不折成 UNVERIFIED")
    void emittedVerificationOutsideTheContractFailsLoudly() throws Exception {
        AdminRow corrupt = new AdminRow("user", ROW_ID, V2AdminEndpointHarness.TENANT_A, "ACTIVE",
                V2AdminEndpointHarness.T0, List.of(
                new AdminField("nickname", "小明", false),
                new AdminField("role", "STUDENT", false),
                new AdminField("verification", "GRADUATED", false)));
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(corrupt), null, false));

        mvc.perform(get("/api/v2/admin/users").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                // 文案要够修数用：哪一枚账号、收到了什么值；但也仅此而已（表名列名不进响应体）
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("GRADUATED")))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(ROW_ID.value())))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("student_verification"))));
    }

    @Test
    @DisplayName("行视图取的是名为 verification 的那一格，不是名字挨着的 role/status")
    void verificationComesFromTheFieldNamedVerification() throws Exception {
        // §74 之后这一条比原先更硬：两格各用自己值域里的值，视图一旦接错线，
        // 拿 MODERATOR 去填 verification（或反之）都过不了出参闸——串格不再是"能发出去但说不清"，
        // 而是当场 500。早先那版把 VERIFIED 塞进 role 只是证明了"字段名没认错"。
        AdminRow row = new AdminRow("user", ROW_ID, V2AdminEndpointHarness.TENANT_A, "DISABLED",
                V2AdminEndpointHarness.T0, List.of(
                new AdminField("role", "MODERATOR", false),
                new AdminField("verification", "REVOKED", false)));
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(row), null, false));

        mvc.perform(get("/api/v2/admin/users").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].verification").value("REVOKED"))
                .andExpect(jsonPath("$.items[0].role").value("MODERATOR"))
                .andExpect(jsonPath("$.items[0].status").value("DISABLED"));
    }

    /**
     * §74 出参值域闸：必发格写着契约说不出来的值 ⇒ 这一页 500 并点名是哪一行、收到的是什么值。
     *
     * <p>每一枚都是"另一个地方合法"的值，而不是随手编的乱码：ACTIVE 是板块/账号状态、SECONDHAND 是
     * 公开 {@code ContentKind} 里的一格、REFUNDING/RESOLVED/OFFLINE/REMOVED 都曾在页面的旧下拉里出现过。
     * 用它们才证明闸门认的是<b>各 subject 自己的值域</b>，而不是"看起来像个大写枚举"。
     */
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> unknownRequiredValues() {
        return java.util.stream.Stream.of(
                // state 槽给了别的状态机的值
                org.junit.jupiter.params.provider.Arguments.of("/contents", "ACTIVE", null, null),
                org.junit.jupiter.params.provider.Arguments.of("/announcements", "OFFLINE", null, null),
                org.junit.jupiter.params.provider.Arguments.of("/pages", "OFFLINE", null, null),
                org.junit.jupiter.params.provider.Arguments.of("/activities", "PUBLISHED", null, null),
                org.junit.jupiter.params.provider.Arguments.of("/ratings", "REMOVED", null, null),
                org.junit.jupiter.params.provider.Arguments.of("/feedback", "RESOLVED", null, null),
                org.junit.jupiter.params.provider.Arguments.of("/boards", "DRAFT", null, null),
                org.junit.jupiter.params.provider.Arguments.of("/orders", "REFUNDING", null, null),
                org.junit.jupiter.params.provider.Arguments.of("/users", "PENDING", null, null),
                // 同一条行里别的字段越界
                org.junit.jupiter.params.provider.Arguments.of("/contents", "PUBLISHED", "kind", "SECONDHAND"),
                org.junit.jupiter.params.provider.Arguments.of("/users", "ACTIVE", "role", "VERIFIED"));
    }

    @org.junit.jupiter.params.ParameterizedTest(
            name = "GET {0}：state={1} / 覆盖 {2}={3} 时闸门必须响")
    @org.junit.jupiter.params.provider.MethodSource("unknownRequiredValues")
    void requiredCellsRefuseWhatTheContractCannotSay(String path, String state, String field, String value)
            throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(rowWith(path, state, field, value)), null, false));
        String offending = value != null ? value : state;

        mvc.perform(get("/api/v2/admin" + path).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(offending)))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(ROW_ID.value())));
    }

    /** 可选格（契约没写进 required）域外 ⇒ 省略这一格，其余字段照发。 */
    @Test
    @DisplayName("可选格域外只省略自己：一行自由文本不该把整个反馈队列打成 500")
    void optionalCellIsOmittedInsteadOfFailingThePage() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(
                        List.of(rowWith("/feedback", "OPEN", "category", "外卖太慢了")), null, false));

        mvc.perform(get("/api/v2/admin/feedback").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("OPEN"))
                .andExpect(jsonPath("$.items[0].category").doesNotExist());
    }

    /**
     * 契约修正的正面半边：{@code content.kind} 列真写得出的三种值现在发得出去。
     *
     * <p>§74 之前 {@code AdminContentRecord.kind} 指的是公开 {@code ContentKind}，那八格里没有
     * LOST_AND_FOUND/ANNOUNCEMENT/DRAFT——也就是说这三类条目在管理端列表里每一次都是违约响应。
     * 闸门上线的第一版就会把它们打成 500（那是"闸比契约严"的假红），所以这一条同时钉住两件事：
     * 值域对得上列的真值域，且草稿/公告/失物招领都能正常下发。
     */
    @Test
    @DisplayName("列里真写得出的三种 kind 正常下发（旧契约会把它们当场打死）")
    void adminKindDomainCoversWhatTheColumnCanHold() throws Exception {
        for (String kind : List.of("LOST_AND_FOUND", "ANNOUNCEMENT", "DRAFT")) {
            when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                    .thenReturn(new CursorPage<>(List.of(rowWith("/contents", "DRAFT", "kind", kind)), null, false));
            mvc.perform(get("/api/v2/admin/contents").header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].kind").value(kind));
        }
    }

    // ------------------------------------------------- §75：行内嵌套那一格的发射形状

    /** contents 行 + 一枚 authorId：作者快照的两支都由这一条行驱动。 */
    private static AdminRow contentRowWithAuthor(String authorId) {
        return new AdminRow("content", ROW_ID, V2AdminEndpointHarness.TENANT_A, "PUBLISHED",
                V2AdminEndpointHarness.T0, List.of(
                new AdminField("kind", "POST", false),
                new AdminField("submittedAt", "2026-03-01T08:30:00", false),
                new AdminField("authorId", authorId, false)));
    }

    /**
     * 账号行取不到 ⇒ <b>整块 author 缺席</b>。契约 {@code AuthorSnapshotPublic} 把 authorId/handle/
     * verification 三格都列进 required，而身份侧只有别名 ID 这一格有事实——§75 之前这里发的是
     * {@code author:{authorId}} 一枚空壳：响应体自己就违约，而页面按 required 建的标签表会把
     * "身份侧没说"显示成"这一格是空的"（"没这个人"与"这个人没认证"在审核台上是两种事实）。
     *
     * <p>匿名内容（authorId 根本没值）走同一归宿，所以这一条钉的是两支合一的那条线。
     */
    @Test
    @DisplayName("作者快照缺事实 ⇒ 整块 author 不发，而不是发一枚缺两格必填的空壳")
    void authorSnapshotIsOmittedWholeWhenAccountIsGone() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(
                        List.of(contentRowWithAuthor(PublicId.random().value())), null, false));

        mvc.perform(get("/api/v2/admin/contents").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].kind").value("POST"))
                .andExpect(jsonPath("$.items[0].author").doesNotExist());
    }

    /**
     * 反面半边：账号行在 ⇒ author 整块发出且 authorId/handle/verification 三格都有值，
     * verification 走的是 {@code AuthorSnapshotPublic.verification} 这一枚登记格
     * （值出自身份侧枚举，今天与契约逐格同集）。这一条与上一条合起来才把
     * "要么整块缺席、要么整块齐"钉住——只留一条，改回发半空对象的那一手没人挡。
     *
     * <p>注：契约自 2026-10-12 起把该格的 required 收窄到只剩 authorId，verification 改为可选格
     * （身份侧读不到时整键缺席）。这里仍能断言到 "VERIFIED"，是因为桩给了确定的认证态；
     * 它钉住的是"有值时不丢"，而不是"无值时必发"。
     */
    @Test
    @DisplayName("作者快照有事实 ⇒ author 三格齐发，verification 过 AuthorSnapshotPublic 那一枚登记格")
    void authorSnapshotCarriesEveryRequiredCellWhenAccountResolves() throws Exception {
        PublicId authorId = PublicId.random();
        com.feige.v2.content.port.AuthorQueryPort resolvers = new com.feige.v2.content.port.AuthorQueryPort() {
            @Override public java.util.Optional<com.feige.v2.contracts.identity.AuthorSnapshot> findAuthor(
                    com.feige.v2.kernel.id.PublicId id) {
                return java.util.Optional.of(new com.feige.v2.contracts.identity.AuthorSnapshot(
                        id, "小明", 1L, com.feige.v2.contracts.access.VerificationStatus.VERIFIED, false));
            }
            @Override public com.feige.v2.kernel.id.PublicId pseudonymFor(
                    com.feige.v2.kernel.id.PublicId id, long schoolId) { return id; }
            @Override public boolean connected(com.feige.v2.kernel.id.PublicId left,
                    com.feige.v2.kernel.id.PublicId right) { return false; }
        };
        MockMvc withAuthor = V2AdminEndpointHarness.mvc(
                new V2AdminReadController(adminQueries, adminAudit, resolvers, campuses), V2AdminEndpointHarness.tenants());
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(contentRowWithAuthor(authorId.value())), null, false));

        withAuthor.perform(get("/api/v2/admin/contents").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].author.authorId").value(authorId.value()))
                .andExpect(jsonPath("$.items[0].author.handle").value("小明"))
                .andExpect(jsonPath("$.items[0].author.verification").value("VERIFIED"));
    }

    /**
     * 匿名行：真实 authorId 仍随治理列表下发（详情页要能跳用户档案追溯），但展示身份换成
     * persona 三格；真实 handle/verification 不再随匿名行泄漏。V138 的两列是 persona 的事实源。
     */
    @Test
    @DisplayName("匿名内容行：anonymous=true + 固化 persona 两格，真实 handle/verification 不出现")
    void anonymousContentRowCarriesFrozenPersona() throws Exception {
        PublicId authorId = PublicId.random();
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(anonymousContentRow(authorId.value(), null,
                        "秋天的木", "fox")), null, false));

        mvc.perform(get("/api/v2/admin/contents").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].author.authorId").value(authorId.value()))
                .andExpect(jsonPath("$.items[0].author.handle").doesNotExist())
                .andExpect(jsonPath("$.items[0].author.verification").doesNotExist())
                .andExpect(jsonPath("$.items[0].author.anonymous").value(true))
                .andExpect(jsonPath("$.items[0].author.anonymousName").value("秋天的木"))
                .andExpect(jsonPath("$.items[0].author.anonymousAvatar").value("fox"));
    }

    /**
     * 存量行（V138 之前发布）{@code anon_alias} 为 NULL：读侧按 {@code author_pseudonym_id}
     * 确定性派生，同一行每次得到同一 persona；读侧不落库、不随机。
     */
    @Test
    @DisplayName("匿名存量行：persona 列未分配时按 pseudonymId 确定性派生")
    void anonymousLegacyRowDerivesPersonaFromPseudonym() throws Exception {
        PublicId authorId = PublicId.random();
        PublicId pseudonymId = PublicId.random();
        var expected = com.feige.v2.kernel.anon.AnonymousPersonaGenerator.legacyDerive(seedOf(pseudonymId));
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(anonymousContentRow(authorId.value(), pseudonymId.value(),
                        null, null)), null, false));

        mvc.perform(get("/api/v2/admin/contents").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].author.anonymous").value(true))
                .andExpect(jsonPath("$.items[0].author.anonymousName").value(expected.alias()))
                .andExpect(jsonPath("$.items[0].author.anonymousAvatar").value(expected.avatarKey()));
    }

    private static AdminRow anonymousContentRow(String authorId, String pseudonymId,
                                                String anonAlias, String anonAvatarKey) {
        var fields = new java.util.ArrayList<>(contentRowWithAuthor(authorId).fields());
        fields.add(new AdminField("anonymous", "true", false));
        if (pseudonymId != null) {
            fields.add(new AdminField("authorPseudonymId", pseudonymId, false));
        }
        if (anonAlias != null) {
            fields.add(new AdminField("anonAlias", anonAlias, false));
        }
        if (anonAvatarKey != null) {
            fields.add(new AdminField("anonAvatarKey", anonAvatarKey, false));
        }
        return new AdminRow("content", ROW_ID, V2AdminEndpointHarness.TENANT_A, "PUBLISHED",
                V2AdminEndpointHarness.T0, fields);
    }

    private static byte[] seedOf(PublicId id) {
        java.util.UUID uuid = id.uuid();
        return java.nio.ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }

    // ------------------------------------------------- §76：必发格的"值到场"闸

    /** 同一行，但抽掉某一枚投影——模拟"列改了名 / subject 走错表 / 投影漏配"这三件事共同的结果。 */
    private static AdminRow rowWithout(String path, String state, String column) {
        AdminRow base = rowWith(path, state, null, null);
        List<AdminField> kept = new java.util.ArrayList<>(base.fields());
        kept.removeIf(f -> f.name().equals(column));
        return new AdminRow("subject", ROW_ID, base.tenantId(), state, V2AdminEndpointHarness.T0, kept);
    }

    /**
     * 契约写进 required 的非枚举格，投影里却没有值 ⇒ 500 并点名是哪一格、哪一行。
     *
     * <p>这些列在 DDL 上都是 NOT NULL（activity.start_at、course_rating.course_id、page_template.slug……），
     * 所以读到 null 只能说明读模型自己在说谎——把 null 交给 {@code non_null} 序列化，响应体就变成
     * "契约说必有、键却消失"，而那正是 §75 用真库 IT 抓出来的 {@code author:{authorId}} 空壳的形状。
     * 每一格各点各的名：只断言 500 的那种用例，抽掉哪一格都是绿的（等于什么都没测）。
     */
    @org.junit.jupiter.params.ParameterizedTest(name = "{0} 少一格 {1} ⇒ 500 点名 {2}")
    @org.junit.jupiter.params.provider.MethodSource("missingRequiredFactCells")
    void requiredCellsRefuseToEmitWithoutTheirFactColumn(String path, String state, String column, String phrase)
            throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(rowWithout(path, state, column)), null, false));

        mvc.perform(get("/api/v2/admin" + path).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(phrase)))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(ROW_ID.value())));
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> missingRequiredFactCells() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of("/boards", "ACTIVE", "name", "Board 的 name 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/boards", "ACTIVE", "sortIndex",
                        "Board 的 sortIndex 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/announcements", "DRAFT", "title", "Announcement 的 title 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/pages", "PUBLISHED", "key", "PageTemplate 的 key 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/pages", "PUBLISHED", "version",
                        "PageTemplate 的 version 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/pages", "PUBLISHED", "headRevision",
                        "PageTemplate 的 headRevision 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/courses", "-", "code", "Course 的 code 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/courses", "-", "name", "Course 的 name 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/activities", "OPEN", "title", "Activity 的 title 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/activities", "OPEN", "startsAt", "Activity 的 startsAt 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/activities", "OPEN", "endsAt", "Activity 的 endsAt 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/ratings", "HIDDEN", "targetId", "Rating 的 targetId 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/ratings", "HIDDEN", "score", "Rating 的 scoreBps 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/orders", "PAID", "amountMinor", "AdminOrderRecord 的 amountMinor 一格"),
                org.junit.jupiter.params.provider.Arguments.of("/orders", "PAID", "currency", "AdminOrderRecord 的 currency 一格"));
    }

    /**
     * 反面半边：事实列本来就 {@code NULL} 的那两格，缺席是一句合法的话——§76 把它们从契约 required 里
     * 拿掉了，所以既不发 500，也不许将来被人"顺手"接上到场闸（接上就等于要求服务端替一条没发生过的事
     * 出时间戳，那比空壳更糟）。
     */
    @org.junit.jupiter.params.ParameterizedTest(name = "{0} 的 {1} 缺席仍是 200（该列本就可为 NULL）")
    @org.junit.jupiter.params.provider.MethodSource("optionalTimeCells")
    void nullableFactColumnsStaySilentInsteadOfFailingThePage(String path, String state, String column)
            throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(rowWithout(path, state, column)), null, false));

        mvc.perform(get("/api/v2/admin" + path).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0]." + column).doesNotExist());
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> optionalTimeCells() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of("/announcements", "DRAFT", "publishedAt"),
                org.junit.jupiter.params.provider.Arguments.of("/contents", "PUBLISHED", "submittedAt"));
    }

    /**
     * 折算口径钉死：契约说 {@code scoreBps = 评分×1000}（{@code maximum: 10000}），处置详情路由发的就是这个数。
     * 列表这一度按 ×10000 折，于是同一枚契约格在两条路上差 10 倍（4.5 星 ⇒ 45000），前端
     * {@code formatBps(x, 1000)} 把它读成 45.0 分。值域闸判得出"越界"，判不出"两路不一致"——这一条补的
     * 就是那一格：两处必须走同一枚 {@code V2Wire.scoreBps}。
     */
    @Test
    @DisplayName("GET /ratings 的 scoreBps 与处置详情同口径：4.5 星 ⇒ 4500，不是 45000")
    void ratingListUsesTheSameScoreScaleAsTheModerationRoute() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(rowWith("/ratings", "HIDDEN", null, null)), null, false));

        mvc.perform(get("/api/v2/admin/ratings").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].scoreBps").value(4500));
    }

    /**
     * 学分是同一族的第二处漂移：契约 {@code Course.creditBps = 学分×100}（{@code maximum: 2000}），
     * 列表这一度按 ×10000 折，3.50 学分的课在页面上读成 350.0。反面半边也钉住：那一列本可为 NULL
     * （教务导入前常常没填），所以"没有 creditBps 这一格"是合法响应——它是可选格，不许被到场闸打死。
     */
    @Test
    @DisplayName("GET /courses 的 creditBps：3.50 学分 ⇒ 350；列没填 ⇒ 整格省略而不是 500")
    void creditBpsFollowsTheContractScaleAndStaysSilentWhenTheColumnIsEmpty() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(rowWith("/courses", "-", null, null)), null, false));
        mvc.perform(get("/api/v2/admin/courses").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].creditBps").value(350));

        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(rowWithout("/courses", "-", "credit")), null, false));
        mvc.perform(get("/api/v2/admin/courses").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].creditBps").doesNotExist());
    }

}

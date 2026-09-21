package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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

    private AdminQueryService adminQueries;
    private AdminAuditService adminAudit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        adminQueries = mock(AdminQueryService.class);
        adminAudit = mock(AdminAuditService.class);
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminReadController(adminQueries, adminAudit, authors()),
                V2AdminEndpointHarness.tenants());
    }

    private static AdminRow row(long tenantId) {
        return new AdminRow("user", ROW_ID, tenantId, "ACTIVE", V2AdminEndpointHarness.T0, List.of(
                new AdminField("nickname", "小明", false),
                new AdminField("phone", "138****0001", true),
                // §70 起这一格恒有值：漏了它，交付层的值域闸会直接把这一页判成 500（本轮实测）
                new AdminField("verification", "UNVERIFIED", false)));
    }



    @Test
    @DisplayName("七条类型化路由全部 200：行视图按契约字段名直出（id/name/state/sortIndex 等）")
    void typedRoutesAnswerWithContractFieldNames() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(row(V2AdminEndpointHarness.TENANT_A)), null, false));

        for (String path : TYPED_PATHS) {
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
                org.assertj.core.api.Assertions.assertThat(state).isEqualTo("ACTIVE");
            }
        }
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
                .andExpect(jsonPath("$.tenants[0].tenantId").value("101"));
    }

    @Test
    @DisplayName("GET /stats/overview 走具名指标入口：\"overview\" 不是 subjectType，按表数行永远拿不到七个指标")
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
        // REFUNDING/AWAITING_ACCEPT 属于 payment_state/settlement_state 那两列，不在 order_state 里
        for (String bad : List.of("REFUNDING", "AWAITING_ACCEPT", "refund")) {
            mvc.perform(get("/api/v2/admin/orders?state=" + java.net.URLEncoder.encode(bad,
                            java.nio.charset.StandardCharsets.UTF_8))
                            .header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/v2/admin/orders?bizType=CATERING").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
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
        AdminRow row = new AdminRow("user", ROW_ID, V2AdminEndpointHarness.TENANT_A, "DISABLED",
                V2AdminEndpointHarness.T0, List.of(
                new AdminField("role", "VERIFIED", false),          // 故意把一枚契约值放在别的字段上
                new AdminField("verification", "REVOKED", false)));
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(row), null, false));

        mvc.perform(get("/api/v2/admin/users").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].verification").value("REVOKED"))
                .andExpect(jsonPath("$.items[0].role").value("VERIFIED"))
                .andExpect(jsonPath("$.items[0].status").value("DISABLED"));
    }

}
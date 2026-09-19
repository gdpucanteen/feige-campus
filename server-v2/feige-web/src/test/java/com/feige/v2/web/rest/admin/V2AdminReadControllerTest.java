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
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;

/**
 * 管理端读路径（12 条 GET）的交付面行为：每条路由 happy path + 未认证 401 +
 * 租户谓词校验（收窄集合只能来自服务端签发的 ActiveTenant，校级管理员无跨校通道）。
 */
@DisplayName("管理端列表 / 审计 / 统计读路径")
class V2AdminReadControllerTest {

    private static final PublicId ROW_ID = PublicId.random();

    /** 契约声明的 10 条队列路由：逐一命中（列出具名断言之外的按 200+行内容校验）。 */
    private static final String[] QUEUE_PATHS = {"/contents", "/users", "/orders", "/boards", "/announcements",
            "/pages", "/activities", "/courses", "/ratings", "/feedback"};

    private AdminQueryService adminQueries;
    private AdminAuditService adminAudit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        adminQueries = mock(AdminQueryService.class);
        adminAudit = mock(AdminAuditService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminReadController(adminQueries, adminAudit),
                V2AdminEndpointHarness.tenants());
    }

    private static AdminRow row(long tenantId) {
        return new AdminRow("user", ROW_ID, tenantId, "ACTIVE", V2AdminEndpointHarness.T0, List.of(
                new AdminField("nickname", "小明", false),
                new AdminField("phone", "138****0001", true)));
    }

    @Test
    @DisplayName("10 条队列路由全部 200：行视图携带脱敏标记，masked 字段不可逆")
    void everyQueueRouteAnswers() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(row(V2AdminEndpointHarness.TENANT_A)), null, false));

        for (String path : QUEUE_PATHS) {
            mvc.perform(get("/api/v2/admin" + path).header("Authorization", "Bearer admin-token"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].recordId").value(ROW_ID.value()))
                    .andExpect(jsonPath("$.items[0].tenantId").value("101"))
                    .andExpect(jsonPath("$.items[0].fields.phone.masked").value(true))
                    .andExpect(jsonPath("$.items[0].fields.nickname.masked").value(false));
        }
    }

    @Test
    @DisplayName("租户谓词来自服务端上下文：调用服务的 ActiveTenant 恒为令牌租户，路径写不进 schoolId")
    void tenantPredicateComesFromServerContext() throws Exception {
        when(adminQueries.listWithinTenant(any(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(row(V2AdminEndpointHarness.TENANT_A)), null, false));

        mvc.perform(get("/api/v2/admin/users?cursor=&limit=50")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(adminQueries).listWithinTenant(actor.capture(), eq("user"), any(), eq(50));
        org.assertj.core.api.Assertions.assertThat(actor.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("GET /audit-logs：默认查本人审计，管理员可显式换 actorId 过滤")
    void listsAuditLogs() throws Exception {
        OperationAuditEntry entry = OperationAuditEntry.of(PublicId.random(), V2AdminEndpointHarness.TENANT_A,
                V2AdminEndpointHarness.ADMIN, com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN,
                "ACCOUNT_BAN", "account", PublicId.random(), "屡次发布违规内容", "trace-1", "10.1.2.0/24",
                V2AdminEndpointHarness.T0);
        when(adminAudit.listForActor(any(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(entry), null, false));

        mvc.perform(get("/api/v2/admin/audit-logs").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action").value("ACCOUNT_BAN"))
                .andExpect(jsonPath("$.items[0].ipMasked").value("10.1.2.0/24"))
                .andExpect(jsonPath("$.items[0].tenantId").value("101"));
    }

    @Test
    @DisplayName("GET /stats/overview：本校口径聚合，scope=CURRENT_TENANT 且明细只含本校")
    void statsOverviewIsTenantScoped() throws Exception {
        when(adminQueries.statsWithinTenant(any(), any(), any(), any()))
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
        when(adminAudit.listForActor(any(), any(), any(), anyInt())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/admin/audit-logs?actorId=" + PublicId.random())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(adminAudit).listForActor(actor.capture(), any(), any(), anyInt());
        org.assertj.core.api.Assertions.assertThat(actor.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }
}

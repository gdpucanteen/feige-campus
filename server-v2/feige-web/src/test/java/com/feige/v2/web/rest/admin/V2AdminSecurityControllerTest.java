package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.port.AdminIpWhitelistPort;
import com.feige.v2.identity.port.LoginAuditPort;
import com.feige.v2.identity.port.SecurityPolicyPort;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 安全中心管理端交付面（V86/V88/V91）。
 *
 * <p>钉两件事：① 登录日志的 success 缺省必须是"全部"（旧实现 defaultValue=false 让页面永远只看失败登录）；
 * ② 登录审计读取、平台安全策略更新、全局 IP 白名单增删都必须落 {@code operation_audit}——
 * 这些数据/配置的影响面是平台级或含 PII，没有审计行等于无法追责。
 *
 * <p>授权面（平台级权限键 / 校级/版主无权）在 {@code AdminPermissionRegistryTest} 与
 * {@code AdminPermissionEnforcementTest} 里钉；这里只测控制器自己的接线，故用 harness 的
 * admin-token（SCHOOL_ADMIN）直调，不重复权限断言。
 */
@DisplayName("安全中心管理端：登录日志筛选与敏感读/写审计")
class V2AdminSecurityControllerTest {

    private static final Instant T0 = Instant.parse("2026-10-18T00:00:00Z");

    private LoginAuditPort loginAudit;
    private SecurityPolicyPort securityPolicy;
    private AdminIpWhitelistPort ipWhitelist;
    private V2AdminEndpointHarness.RecordingAudit gateway;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        loginAudit = mock(LoginAuditPort.class);
        when(loginAudit.list(any(), anyInt(), any(), any(), anyBoolean(), any()))
                .thenReturn(new CursorPage<>(List.of(), null, false));
        securityPolicy = mock(SecurityPolicyPort.class);
        when(securityPolicy.findAll()).thenReturn(List.of());
        ipWhitelist = mock(AdminIpWhitelistPort.class);
        gateway = new V2AdminEndpointHarness.RecordingAudit();
        AdminAuditService audit = V2AdminEndpointHarness.adminAudit(gateway);
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecurityController(loginAudit, securityPolicy, ipWhitelist, audit, false,
                        mock(AdminMfaService.class)),
                V2AdminEndpointHarness.tenants());
    }

    /** SEC-P2-2 用：按 require-configured 开关构造一版控制器（默认版本保持 false=旧语义）。 */
    private MockMvc mvcWithRequirement(boolean requireConfigured) {
        AdminAuditService audit = V2AdminEndpointHarness.adminAudit(
                new V2AdminEndpointHarness.RecordingAudit());
        return V2AdminEndpointHarness.mvc(
                new V2AdminSecurityController(loginAudit, securityPolicy, ipWhitelist, audit,
                        requireConfigured, mock(AdminMfaService.class)),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("登录日志：不传 success = 全部（回归旧 default=false 只显示失败），并留敏感读审计")
    void loginLogsDefaultIsAllAndAudited() throws Exception {
        mvc.perform(get("/api/v2/admin/security/login-logs")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());

        // admin-token 是 101 校 SCHOOL_ADMIN：租户过滤必须收窄到本校、success 不筛。
        verify(loginAudit).list(isNull(), eq(20), eq(V2AdminEndpointHarness.TENANT_A), isNull(), eq(false), isNull());
        assertThat(gateway.appended).hasSize(1);
        assertThat(gateway.appended.get(0).action()).isEqualTo("SECURITY_LOGIN_LOGS_VIEW");
        assertThat(gateway.appended.get(0).tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
        // harness 的真实 AdminAuditService 用固定的 2026-03-01 时钟（V2AdminEndpointHarness.T0）
        assertThat(gateway.appended.get(0).occurredAt()).isEqualTo(V2AdminEndpointHarness.T0);
    }

    @Test
    @DisplayName("登录日志：显式 success=true 透传到仓储（不是被缺省覆盖）")
    void loginLogsPassesExplicitSuccessFilter() throws Exception {
        mvc.perform(get("/api/v2/admin/security/login-logs")
                        .param("success", "true")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        verify(loginAudit).list(isNull(), eq(20), eq(V2AdminEndpointHarness.TENANT_A), eq(true), eq(false), isNull());
    }

    @Test
    @DisplayName("安全策略更新：落 SECURITY_POLICY_UPDATE 审计，before/after 可回查")
    void policyUpdateIsAudited() throws Exception {
        when(securityPolicy.findAll()).thenReturn(List.of(
                new SecurityPolicyPort.PolicyEntry("login_max_failed_attempts", "5", "阈值", T0)));

        mvc.perform(put("/api/v2/admin/security/policy")
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"values\":{\"login_max_failed_attempts\":\"3\"}}"))
                .andExpect(status().isOk());

        verify(securityPolicy).saveAll(any());
        assertThat(gateway.appended).hasSize(1);
        var entry = gateway.appended.get(0);
        assertThat(entry.action()).isEqualTo("SECURITY_POLICY_UPDATE");
        assertThat(entry.targetType()).isEqualTo("security_policy");
        assertThat(entry.beforeSummary()).contains("login_max_failed_attempts=5");
        assertThat(entry.afterSummary()).contains("login_max_failed_attempts=3");
    }

    @Test
    @DisplayName("密码最小长度低于代码底线：显式 400，不落库也不留审计（不做静默收窄）")
    void passwordMinLengthBelowFloorIsRejected() throws Exception {
        mvc.perform(put("/api/v2/admin/security/policy")
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"values\":{\"password_min_length\":\"8\"}}"))
                .andExpect(status().isBadRequest());

        verify(securityPolicy, never()).saveAll(any());
        assertThat(gateway.appended).isEmpty();
    }

    @Test
    @DisplayName("策略回显与实际执行同口径：库里遗留的 8 位下限读出来就是生效值 10")
    void passwordMinLengthIsEchoedAsEffectiveFloor() throws Exception {
        when(securityPolicy.findAll()).thenReturn(List.of(
                new SecurityPolicyPort.PolicyEntry("password_min_length", "8", "最小长度", T0)));

        mvc.perform(get("/api/v2/admin/security/policy")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.items[0].value").value("10"));
    }

    @Test
    @DisplayName("IP 白名单新增/删除：各落一行 GLOBAL 访问控制审计（删除记录被删 CIDR）")
    void ipWhitelistWritesAreAudited() throws Exception {
        AdminIpWhitelistPort.Entry entry = new AdminIpWhitelistPort.Entry(
                "01900000-0000-7000-8000-000000000007", "10.0.0.0/8", "运维", T0);

        when(ipWhitelist.add(eq("10.0.0.0/8"), eq("运维"))).thenReturn(entry);
        mvc.perform(post("/api/v2/admin/security/ip-whitelist")
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cidr\":\"10.0.0.0/8\",\"note\":\"运维\"}"))
                .andExpect(status().isOk());

        when(ipWhitelist.list()).thenReturn(List.of(entry));
        when(ipWhitelist.delete(entry.id())).thenReturn(true);
        mvc.perform(delete("/api/v2/admin/security/ip-whitelist/" + entry.id())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNoContent());

        assertThat(gateway.appended).hasSize(2);
        assertThat(gateway.appended.get(0).action()).isEqualTo("SECURITY_IP_WHITELIST_ADD");
        assertThat(gateway.appended.get(0).afterSummary()).contains("10.0.0.0/8");
        assertThat(gateway.appended.get(1).action()).isEqualTo("SECURITY_IP_WHITELIST_REMOVE");
        assertThat(gateway.appended.get(1).beforeSummary()).contains("10.0.0.0/8");
    }

    // ------------------------------------------------------------------ SEC-P2-2

    @Test
    @DisplayName("SEC-P2-2：require-configured=true 时删除最后一条 → 409 CONFLICT，且不执行删除")
    void deleteLastWhitelistEntryRejectedWhenRequired() throws Exception {
        AdminIpWhitelistPort.Entry only = new AdminIpWhitelistPort.Entry(
                "01900000-0000-7000-8000-000000000009", "10.0.0.0/8", "运维", T0);
        when(ipWhitelist.list()).thenReturn(List.of(only));
        when(ipWhitelist.delete(only.id())).thenReturn(true);

        mvcWithRequirement(true).perform(delete("/api/v2/admin/security/ip-whitelist/" + only.id())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isConflict());

        verify(ipWhitelist, never()).delete(any());
    }

    @Test
    @DisplayName("SEC-P2-2：require-configured=true 但有多条时允许删除（只拦\"最后一条\"）")
    void deleteAllowedWhenMoreThanOneEntryRequiredMode() throws Exception {
        AdminIpWhitelistPort.Entry first = new AdminIpWhitelistPort.Entry(
                "01900000-0000-7000-8000-00000000000a", "10.0.0.0/8", "运维", T0);
        AdminIpWhitelistPort.Entry second = new AdminIpWhitelistPort.Entry(
                "01900000-0000-7000-8000-00000000000b", "10.20.0.0/16", "备用", T0);
        when(ipWhitelist.list()).thenReturn(List.of(first, second));
        when(ipWhitelist.delete(first.id())).thenReturn(true);

        mvcWithRequirement(true).perform(delete("/api/v2/admin/security/ip-whitelist/" + first.id())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNoContent());

        verify(ipWhitelist).delete(first.id());
    }

    @Test
    @DisplayName("SEC-P2-2：require-configured=false（旧语义）删除最后一条仍允许，不误伤已有部署")
    void deleteLastWhitelistEntryAllowedWhenNotRequired() throws Exception {
        AdminIpWhitelistPort.Entry only = new AdminIpWhitelistPort.Entry(
                "01900000-0000-7000-8000-00000000000c", "10.0.0.0/8", "运维", T0);
        when(ipWhitelist.list()).thenReturn(List.of(only));
        when(ipWhitelist.delete(only.id())).thenReturn(true);

        mvc.perform(delete("/api/v2/admin/security/ip-whitelist/" + only.id())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNoContent());

        verify(ipWhitelist).delete(only.id());
    }
}

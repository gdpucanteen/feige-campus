package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.platform.operation.NavConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 底部导航配置管控（V107）：{@code GET/PUT /api/v2/admin/nav-config}。
 *
 * <p>覆盖：读取（items+样式+version）、保存走乐观锁并带回执、reason 过短契约层 400、
 * 版本冲突 409、非管理角色 403、未认证 401。服务端逐项校验在
 * {@code NavConfigServiceTest} 单测（本层只验证控制器边界与回执投影）。
 */
@DisplayName("管理端 · 底部导航配置")
class V2AdminNavConfigControllerTest {

    private static final Instant T0 = Instant.parse("2026-10-24T08:00:00Z");
    private static final NavConfigService.NavConfig CONFIG = new NavConfigService.NavConfig(List.of(
            new NavConfigService.NavItem("home", "首页", "home", null, null, null, null,
                    "/v2/pages/feed/index", false, null),
            new NavConfigService.NavItem("dm", "消息", "dm", null, null, null, null,
                    "/v2/pages/dm-list/index", false, null),
            new NavConfigService.NavItem("create", "", "create", null, null, null, null,
                    "/v2/pages/publish/index", true, null),
            new NavConfigService.NavItem("notifications", "通知", "notifications", null, null, null, null,
                    "/v2/pages-trade/notifications/index", false, "unread"),
            new NavConfigService.NavItem("profile", "我的", "profile", null, null, null, null,
                    "/v2/pages/profile/index", false, null)),
            "#ffffff", "#999999", "#141414", 120, "black");

    private NavConfigService navConfig;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        navConfig = mock(NavConfigService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminNavConfigController(navConfig),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /admin/nav-config：返回 items + 全局样式 + version；未保存过时回落默认 + version 0")
    void readsConfig() throws Exception {
        when(navConfig.current()).thenReturn(new NavConfigService.Resolved(CONFIG, 0L, T0));

        mvc.perform(get("/api/v2/admin/nav-config").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[2].raised").value(true))
                .andExpect(jsonPath("$.items[3].badge").value("unread"))
                .andExpect(jsonPath("$.height").value(120));
    }

    @Test
    @DisplayName("PUT /admin/nav-config：乐观锁推进版本，回执带 reason 与 updatedBy")
    void updatesConfig() throws Exception {
        when(navConfig.update(any(), eq(3L), eq("上线跑腿导航"), eq(V2AdminEndpointHarness.ADMIN.value())))
                .thenReturn(4L);
        when(navConfig.current()).thenReturn(new NavConfigService.Resolved(CONFIG, 4L, T0));

        mvc.perform(put("/api/v2/admin/nav-config")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"上线跑腿导航\","
                                + "\"items\":[{\"key\":\"home\",\"label\":\"首页\",\"icon\":\"home\","
                                + "\"path\":\"/v2/pages/feed/index\"}],"
                                + "\"backgroundColor\":\"#ffffff\",\"color\":\"#999999\","
                                + "\"selectedColor\":\"#141414\",\"height\":120,\"borderStyle\":\"black\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.reason").value("上线跑腿导航"))
                .andExpect(jsonPath("$.updatedBy").value(V2AdminEndpointHarness.ADMIN.value()));
        verify(navConfig).update(any(), eq(3L), eq("上线跑腿导航"), eq(V2AdminEndpointHarness.ADMIN.value()));
    }

    @Test
    @DisplayName("PUT：skinPolicy 参与绑定并原样交给领域层（强制 + 底栏跟随）")
    void skinPolicyBoundAndPassedThrough() throws Exception {
        var forced = new NavConfigService.NavConfig(
                CONFIG.items(), CONFIG.backgroundColor(), CONFIG.color(), CONFIG.selectedColor(),
                CONFIG.height(), CONFIG.borderStyle(), CONFIG.borderWidth(), CONFIG.borderColor(),
                CONFIG.borderLineStyle(), CONFIG.glass(),
                new NavConfigService.NavSkinPolicy("ocean", "FORCED", Boolean.TRUE));
        when(navConfig.update(any(), eq(3L), eq("统一海盐蓝"), eq(V2AdminEndpointHarness.ADMIN.value())))
                .thenReturn(4L);
        when(navConfig.current()).thenReturn(new NavConfigService.Resolved(forced, 4L, T0));

        mvc.perform(put("/api/v2/admin/nav-config")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"统一海盐蓝\","
                                + "\"items\":[{\"key\":\"home\",\"label\":\"首页\",\"icon\":\"home\","
                                + "\"path\":\"/v2/pages/feed/index\"}],"
                                + "\"backgroundColor\":\"#ffffff\",\"color\":\"#999999\","
                                + "\"selectedColor\":\"#141414\",\"height\":120,\"borderStyle\":\"black\","
                                + "\"skinPolicy\":{\"skin\":\"ocean\",\"policy\":\"FORCED\",\"tabBarFollowSkin\":true}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skinPolicy.skin").value("ocean"))
                .andExpect(jsonPath("$.skinPolicy.policy").value("FORCED"))
                .andExpect(jsonPath("$.skinPolicy.tabBarFollowSkin").value(true));
        verify(navConfig).update(
                org.mockito.ArgumentMatchers.argThat(config ->
                        config.skinPolicy().skin().equals("ocean")
                                && config.skinPolicy().policy().equals("FORCED")
                                && config.skinPolicy().tabBarFollowSkin()),
                eq(3L), eq("统一海盐蓝"), eq(V2AdminEndpointHarness.ADMIN.value()));
    }

    @Test
    @DisplayName("PUT：reason 过短（<2）在契约层 400，不进服务")
    void shortReasonIsValidationFailed() throws Exception {
        mvc.perform(put("/api/v2/admin/nav-config")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"x\","
                                + "\"items\":[],\"backgroundColor\":\"#ffffff\",\"color\":\"#999999\","
                                + "\"selectedColor\":\"#141414\",\"height\":120,\"borderStyle\":\"black\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(navConfig);
    }

    @Test
    @DisplayName("PUT：版本冲突时领域 CONFLICT 出 409")
    void versionConflictIsConflict() throws Exception {
        // 旧管理端不带 skinPolicy 时，控制器会读一次当前配置来沿用策略；这里给出当前值。
        when(navConfig.current()).thenReturn(new NavConfigService.Resolved(CONFIG, 1L, T0));
        when(navConfig.update(any(), anyLong(), anyString(), anyString()))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("导航配置已被他人修改，请刷新后重试"));

        mvc.perform(put("/api/v2/admin/nav-config")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"reason\":\"调整底栏\","
                                + "\"items\":[{\"key\":\"home\",\"label\":\"首页\",\"icon\":\"home\","
                                + "\"path\":\"/v2/pages/feed/index\"}],"
                                + "\"backgroundColor\":\"#ffffff\",\"color\":\"#999999\","
                                + "\"selectedColor\":\"#141414\",\"height\":120,\"borderStyle\":\"black\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    @DisplayName("非管理角色 403；未认证 401，都不进服务")
    void authorizationBoundaries() throws Exception {
        mvc.perform(get("/api/v2/admin/nav-config").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v2/admin/nav-config"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(navConfig);
    }
}

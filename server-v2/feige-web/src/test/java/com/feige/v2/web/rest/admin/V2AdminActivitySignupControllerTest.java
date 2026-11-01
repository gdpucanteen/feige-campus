package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ActivitySignup;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 活动报名管理端交付面（名单 + 签到核销，V94）。
 *
 * <p>三条断言值得留：<b>租户只来自签名态</b>（服务收到的 ActiveTenant 是 admin-token 的 101 校，
 * 路由上没有任何 schoolId 入口）；<b>未认证 401 / 学生 403</b>（管理端闸门）；
 * <b>签到响应就是契约形状</b>（checkedInAt 有值、state=CHECKED_IN）。
 *
 * <p>业务规则（候补不可签到、重复扫码幂等、跨校 409/404）在
 * {@code ActivitySignupTest} 里覆盖，这里不重复 mock 服务自说自话。
 */
@DisplayName("管理端活动报名：名单与签到核销")
class V2AdminActivitySignupControllerTest {

    private static final PublicId ACTIVITY = PublicId.random();
    private static final PublicId SIGNUP = PublicId.random();
    private static final PublicId ACCOUNT = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-10-18T00:00:00Z");

    private ActivitySignupApplicationService signups;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        signups = mock(ActivitySignupApplicationService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminActivitySignupController(signups),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET 名单：200，租户来自令牌（101 校），行形状与契约一致")
    void rosterUsesTokenTenant() throws Exception {
        when(signups.roster(any(ActiveTenant.class), eq(ACTIVITY), any(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(row(ActivitySignup.SIGNED_UP, null)), null, false));

        mvc.perform(get("/api/v2/admin/activities/{id}/signups", ACTIVITY.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(SIGNUP.value()))
                .andExpect(jsonPath("$.items[0].activityId").value(ACTIVITY.value()))
                .andExpect(jsonPath("$.items[0].state").value(ActivitySignup.SIGNED_UP))
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ActiveTenant> tenant = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(signups).roster(tenant.capture(), eq(ACTIVITY), any(), eq(20));
        assertThat(tenant.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
        assertThat(tenant.getValue().actorId()).isEqualTo(V2AdminEndpointHarness.ADMIN);
    }

    @Test
    @DisplayName("POST 核销：200，回 CHECKED_IN 与签到时刻")
    void checkInReturnsCheckedInFact() throws Exception {
        when(signups.checkIn(any(ActiveTenant.class), eq(SIGNUP)))
                .thenReturn(row(ActivitySignup.CHECKED_IN, T0));

        mvc.perform(post("/api/v2/admin/activity-signups/{id}/check-in", SIGNUP.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value(ActivitySignup.CHECKED_IN))
                .andExpect(jsonPath("$.checkedInAt").exists());
    }

    @Test
    @DisplayName("非法 id：400 而不是 500")
    void malformedIdIsValidationError() throws Exception {
        mvc.perform(post("/api/v2/admin/activity-signups/not-a-uuid/check-in")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("未认证 401、学生 403：管理端闸门先于业务")
    void gateRejectsAnonymousAndStudent() throws Exception {
        mvc.perform(get("/api/v2/admin/activities/{id}/signups", ACTIVITY.value()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/admin/activities/{id}/signups", ACTIVITY.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
    }

    private static ActivitySignup row(String state, Instant checkedInAt) {
        return new ActivitySignup(SIGNUP, V2AdminEndpointHarness.TENANT_A, ACTIVITY, ACCOUNT, state, null, null,
                null, checkedInAt, T0, T0, 1L);
    }
}

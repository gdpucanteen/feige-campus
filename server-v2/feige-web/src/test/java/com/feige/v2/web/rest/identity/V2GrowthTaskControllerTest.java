package com.feige.v2.web.rest.identity;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.GrowthTaskApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("每日任务用户侧交付面（V134）")
class V2GrowthTaskControllerTest {

    private static final PublicId ACCOUNT = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-31T08:00:00Z");
    private static final ActiveTenant STUDENT = new ActiveTenant(ACCOUNT, TENANT, TENANT, ActorRole.STUDENT, 1L, null);

    private GrowthTaskApplicationService tasks;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        tasks = mock(GrowthTaskApplicationService.class);
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(STUDENT,
                new TokenClaims("token-1", ACCOUNT, PublicId.random(), TENANT, 1L, TENANT, ActorRole.STUDENT,
                        T0, T0.plusSeconds(900))));
        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders.standaloneSetup(new V2GrowthTaskController(tasks))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("未登录 401：今日任务与领取都不收匿名请求")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/tasks/today")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/tasks/POST/claim")).andExpect(status().isUnauthorized());
        verifyNoInteractions(tasks);
    }

    @Test
    @DisplayName("GET /tasks/today：日期 + 六个任务（进度/完成/领取/奖励）")
    void todayReturnsTasks() throws Exception {
        when(tasks.today(ACCOUNT)).thenReturn(new GrowthTaskApplicationService.TodayTasksView("2026-10-31",
                List.of(
                        new GrowthTaskApplicationService.TaskProgressView("POST", 1, 2, true, true, 5),
                        new GrowthTaskApplicationService.TaskProgressView("COMMENT", 1, 0, false, false, 3))));

        mvc.perform(get("/api/v2/tasks/today").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-10-31"))
                .andExpect(jsonPath("$.tasks[0].code").value("POST"))
                .andExpect(jsonPath("$.tasks[0].progress").value(2))
                .andExpect(jsonPath("$.tasks[0].completed").value(true))
                .andExpect(jsonPath("$.tasks[0].claimed").value(true))
                .andExpect(jsonPath("$.tasks[0].rewardPoints").value(5))
                .andExpect(jsonPath("$.tasks[1].completed").value(false));
    }

    @Test
    @DisplayName("POST /tasks/{code}/claim：路径码原样进用例，返回奖励与是否重放")
    void claimPassesCode() throws Exception {
        when(tasks.claim(STUDENT, "POST")).thenReturn(
                new GrowthTaskApplicationService.ClaimResultView("POST", 5, false, T0));

        mvc.perform(post("/api/v2/tasks/POST/claim").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("POST"))
                .andExpect(jsonPath("$.rewardPoints").value(5))
                .andExpect(jsonPath("$.alreadyClaimed").value(false));

        verify(tasks).claim(STUDENT, "POST");
    }
}

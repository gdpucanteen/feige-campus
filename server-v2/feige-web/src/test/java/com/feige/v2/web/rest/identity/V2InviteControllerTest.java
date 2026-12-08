package com.feige.v2.web.rest.identity;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
import com.feige.v2.identity.application.InviteApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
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

@DisplayName("邀请码用户侧交付面（V133）")
class V2InviteControllerTest {

    private static final PublicId ACCOUNT = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-31T08:00:00Z");
    private static final ActiveTenant STUDENT = new ActiveTenant(ACCOUNT, TENANT, TENANT, ActorRole.STUDENT, 1L, null);

    private InviteApplicationService invites;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        invites = mock(InviteApplicationService.class);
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
        mvc = MockMvcBuilders.standaloneSetup(new V2InviteController(invites))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("未登录 401：五条邀请路由都不收匿名请求")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/invites/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/invites/me/invitees")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/invites/leaderboard")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/invites/me/code")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/invites/redeem").contentType("application/json").content("{\"code\":\"ABCD2345\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(invites);
    }

    @Test
    @DisplayName("GET /invites/me：未建码时 code 缺席；人数、积分与全量档位原样下发")
    void summaryWithoutCode() throws Exception {
        when(invites.summary(TENANT, ACCOUNT)).thenReturn(new InviteApplicationService.InviteSummaryView(
                null, 2L, 60L, List.of(
                        new InviteApplicationService.InviteTierView(1, 3, 30, false, null),
                        new InviteApplicationService.InviteTierView(2, 5, 60, true, T0))));

        mvc.perform(get("/api/v2/invites/me").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").doesNotExist())
                .andExpect(jsonPath("$.invitedCount").value(2))
                .andExpect(jsonPath("$.pointsEarned").value(60))
                .andExpect(jsonPath("$.tiers.length()").value(2))
                .andExpect(jsonPath("$.tiers[0].tier").value(1))
                .andExpect(jsonPath("$.tiers[0].threshold").value(3))
                .andExpect(jsonPath("$.tiers[0].bonusPoints").value(30))
                .andExpect(jsonPath("$.tiers[0].achieved").value(false))
                // 未达成的档不出现 achievedAt（契约里它不是必发字段）
                .andExpect(jsonPath("$.tiers[0].achievedAt").doesNotExist())
                .andExpect(jsonPath("$.tiers[1].achieved").value(true))
                .andExpect(jsonPath("$.tiers[1].achievedAt").exists());
    }

    @Test
    @DisplayName("POST /invites/me/code：200 返回契约形状（code/state/maxUses/usedCount）")
    void ensureCode() throws Exception {
        when(invites.ensureCode(STUDENT)).thenReturn(new InviteApplicationService.InviteCodeView(
                "ABCD2345", "ACTIVE", 20, 3, T0.plusSeconds(3600), T0));

        mvc.perform(post("/api/v2/invites/me/code").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("ABCD2345"))
                .andExpect(jsonPath("$.state").value("ACTIVE"))
                .andExpect(jsonPath("$.maxUses").value(20))
                .andExpect(jsonPath("$.usedCount").value(3))
                .andExpect(jsonPath("$.expiresAt").exists());
    }

    @Test
    @DisplayName("POST /invites/redeem：原样下传邀请码；返回首次奖励、是否重放与本次阶梯奖")
    void redeem() throws Exception {
        when(invites.redeem(eq(STUDENT), eq("abcd2345"))).thenReturn(
                new InviteApplicationService.RedeemResult("ABCD2345", 30, 10, false, T0, 90, List.of(1, 2)));

        mvc.perform(post("/api/v2/invites/redeem")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"code\":\"abcd2345\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("ABCD2345"))
                .andExpect(jsonPath("$.inviterRewardPoints").value(30))
                .andExpect(jsonPath("$.inviteeRewardPoints").value(10))
                .andExpect(jsonPath("$.alreadyRedeemed").value(false))
                .andExpect(jsonPath("$.tierBonusPoints").value(90))
                .andExpect(jsonPath("$.tiersAchieved").isArray())
                .andExpect(jsonPath("$.tiersAchieved.length()").value(2))
                .andExpect(jsonPath("$.tiersAchieved[0]").value(1))
                .andExpect(jsonPath("$.tiersAchieved[1]").value(2));

        verify(invites).redeem(eq(STUDENT), eq("abcd2345"));
    }

    @Test
    @DisplayName("POST /invites/redeem 重放：阶梯字段仍发得出来（0 与空数组，不是缺席）")
    void redeemReplayCarriesZeroTier() throws Exception {
        when(invites.redeem(eq(STUDENT), eq("ABCD2345"))).thenReturn(
                new InviteApplicationService.RedeemResult("ABCD2345", 30, 10, true, T0, 0, List.of()));

        mvc.perform(post("/api/v2/invites/redeem")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"code\":\"ABCD2345\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyRedeemed").value(true))
                .andExpect(jsonPath("$.tierBonusPoints").value(0))
                .andExpect(jsonPath("$.tiersAchieved").isArray())
                .andExpect(jsonPath("$.tiersAchieved.length()").value(0));
    }

    @Test
    @DisplayName("兑换请求体：空码/超长 400，服务不被调用")
    void redeemValidatesBody() throws Exception {
        mvc.perform(post("/api/v2/invites/redeem")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"code\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/invites/redeem")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"code\":\"ABCD2345ABCD2345X\"}"))
                .andExpect(status().isBadRequest());
        verify(invites, never()).redeem(any(), any());
    }

    @Test
    @DisplayName("GET /invites/me/invitees（V137）：昵称掩码 + 兑换时刻 + 六项任务进度原样下发")
    void inviteeProgress() throws Exception {
        when(invites.listInviteeProgress(TENANT, ACCOUNT)).thenReturn(List.of(
                new InviteApplicationService.InviteeProgressView(PublicId.random(), "张**", T0, List.of(
                        new GrowthTaskApplicationService.TaskProgressView("POST", 1, 1, true, false, 5),
                        new GrowthTaskApplicationService.TaskProgressView("COMMENT", 1, 0, false, false, 3))),
                new InviteApplicationService.InviteeProgressView(PublicId.random(), "", T0.minusSeconds(60),
                        List.of())));

        mvc.perform(get("/api/v2/invites/me/invitees").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].nicknameMasked").value("张**"))
                .andExpect(jsonPath("$[0].redeemedAt").exists())
                .andExpect(jsonPath("$[0].tasks.length()").value(2))
                .andExpect(jsonPath("$[0].tasks[0].code").value("POST"))
                .andExpect(jsonPath("$[0].tasks[0].target").value(1))
                .andExpect(jsonPath("$[0].tasks[0].progress").value(1))
                .andExpect(jsonPath("$[0].tasks[0].completed").value(true))
                .andExpect(jsonPath("$[0].tasks[0].claimed").value(false))
                .andExpect(jsonPath("$[0].tasks[0].rewardPoints").value(5))
                // 没有被邀请记录的行：tasks 是空数组而不是缺席
                .andExpect(jsonPath("$[1].tasks.length()").value(0))
                .andExpect(jsonPath("$[1].nicknameMasked").value(""));

        verify(invites).listInviteeProgress(TENANT, ACCOUNT);
    }

    @Test
    @DisplayName("GET /invites/me/invitees（V137）：还没有人被邀请时返回空数组")
    void inviteeProgressEmpty() throws Exception {
        when(invites.listInviteeProgress(TENANT, ACCOUNT)).thenReturn(List.of());

        mvc.perform(get("/api/v2/invites/me/invitees").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("GET /invites/leaderboard（V140）：窗口原样下传，榜单与我名次的契约形状照发")
    void leaderboard() throws Exception {
        when(invites.leaderboard(TENANT, ACCOUNT, "MONTH")).thenReturn(
                new InviteApplicationService.InviteLeaderboardView("MONTH", List.of(
                        new InviteApplicationService.LeaderboardRowView(1, "李**", 3L),
                        new InviteApplicationService.LeaderboardRowView(1, "韩**", 3L),
                        new InviteApplicationService.LeaderboardRowView(3, "", 2L)), 3, 2L));

        mvc.perform(get("/api/v2/invites/leaderboard").header("Authorization", "Bearer student-token")
                        .param("window", "MONTH"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.window").value("MONTH"))
                .andExpect(jsonPath("$.rows.length()").value(3))
                .andExpect(jsonPath("$.rows[0].rank").value(1))
                .andExpect(jsonPath("$.rows[0].nicknameMasked").value("李**"))
                .andExpect(jsonPath("$.rows[0].invitedCount").value(3))
                // 并列第 1：两行同号，服务端算好了，前端不再排
                .andExpect(jsonPath("$.rows[1].rank").value(1))
                // 账号行缺失的邀请人：掩码是空串而不是被省略（前端自己决定空值怎么画）
                .andExpect(jsonPath("$.rows[2].nicknameMasked").value(""))
                .andExpect(jsonPath("$.myRank").value(3))
                .andExpect(jsonPath("$.myInvitedCount").value(2));

        verify(invites).leaderboard(TENANT, ACCOUNT, "MONTH");
    }

    @Test
    @DisplayName("GET /invites/leaderboard（V140）：不带 window 走契约缺省 WEEK；myRank=0 发 0 不发 null")
    void leaderboardDefaultsToWeekAndKeepsZeroRank() throws Exception {
        when(invites.leaderboard(TENANT, ACCOUNT, "WEEK")).thenReturn(
                new InviteApplicationService.InviteLeaderboardView("WEEK", List.of(), 0, 0L));

        mvc.perform(get("/api/v2/invites/leaderboard").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.window").value("WEEK"))
                .andExpect(jsonPath("$.rows.length()").value(0))
                .andExpect(jsonPath("$.myRank").value(0))
                .andExpect(jsonPath("$.myInvitedCount").value(0));
    }

    @Test
    @DisplayName("GET /invites/leaderboard（V140）：词表外的窗口由服务层拒成 400，控制器不吞也不改写")
    void leaderboardRejectsUnknownWindow() throws Exception {
        when(invites.leaderboard(TENANT, ACCOUNT, "DAY"))
                .thenThrow(ErrorCode.VALIDATION_FAILED.of("排行榜窗口只能是 WEEK、MONTH 或 ALL，收到的是 DAY"));

        mvc.perform(get("/api/v2/invites/leaderboard").header("Authorization", "Bearer student-token")
                        .param("window", "DAY"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }
}

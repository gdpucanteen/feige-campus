package com.feige.v2.web.rest.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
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
import com.feige.v2.identity.application.RewardApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.RewardRedemption;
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

/**
 * 积分商城用户侧交付面（V135）。
 *
 * <p>三条最值钱的断言：① 兑换缺 Idempotency-Key 头一律 400（扣分动作不许裸重试）；
 * ② 不限量那一行不下发 {@code stockRemaining}（下发 0 会被页面读成"售罄"）；
 * ③ 租户与账号只来自签名态——用例里没有任何 schoolId 入参可传，路径码是唯一输入。
 */
@DisplayName("积分兑换用户侧交付面（V135）")
class V2RewardControllerTest {

    private static final PublicId ACCOUNT = PublicId.random();
    private static final PublicId REDEMPTION = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-31T08:00:00Z");
    private static final ActiveTenant STUDENT =
            new ActiveTenant(ACCOUNT, TENANT, TENANT, ActorRole.STUDENT, 1L, null);

    private RewardApplicationService rewards;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        rewards = mock(RewardApplicationService.class);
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
        mvc = MockMvcBuilders.standaloneSetup(new V2RewardController(rewards))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("未登录 401：目录、我的兑换、兑换三个口都不收匿名请求")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/rewards")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/rewards/mine")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/rewards/MUG/redeem").header("Idempotency-Key", "reward-key-0001"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(rewards);
    }

    @Test
    @DisplayName("GET /rewards：余额 + 目录行；不限量那行不下发 stockRemaining")
    void catalogShowsMyView() throws Exception {
        when(rewards.catalog(TENANT, ACCOUNT)).thenReturn(new RewardApplicationService.CatalogView(600L,
                List.of(new RewardApplicationService.RewardView("MUG", "马克杯", "到店自取", 400, 4, 1, 1,
                                null, null, true),
                        new RewardApplicationService.RewardView("STICKER", "贴纸", null, 50, null, 3, 0,
                                null, T0.plusSeconds(3600), true))));

        mvc.perform(get("/api/v2/rewards").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availablePoints").value(600))
                .andExpect(jsonPath("$.rewards[0].code").value("MUG"))
                .andExpect(jsonPath("$.rewards[0].stockRemaining").value(4))
                .andExpect(jsonPath("$.rewards[0].usedByMe").value(1))
                .andExpect(jsonPath("$.rewards[0].affordable").value(true))
                .andExpect(jsonPath("$.rewards[1].stockRemaining").doesNotExist())
                .andExpect(jsonPath("$.rewards[1].description").doesNotExist())
                .andExpect(jsonPath("$.rewards[0].startsAt").doesNotExist());
    }

    @Test
    @DisplayName("GET /rewards/mine：游标与 limit 原样进用例，信封是 items/nextCursor/hasMore")
    void mineForwardsCursor() throws Exception {
        PublicId cursor = PublicId.random();
        when(rewards.mine(eq(TENANT), eq(ACCOUNT), any(), anyInt())).thenReturn(
                new RewardApplicationService.RedemptionPage(List.of(redemptionView()), "next-cursor", true));

        mvc.perform(get("/api/v2/rewards/mine").header("Authorization", "Bearer student-token")
                        .param("cursor", cursor.toString()).param("limit", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(REDEMPTION.toString()))
                .andExpect(jsonPath("$.items[0].claimCode").value("ABCDEFGH"))
                .andExpect(jsonPath("$.items[0].state").value(RewardRedemption.REDEEMED))
                .andExpect(jsonPath("$.nextCursor").value("next-cursor"))
                .andExpect(jsonPath("$.hasMore").value(true));

        verify(rewards).mine(TENANT, ACCOUNT, cursor, 7);
    }

    @Test
    @DisplayName("GET /rewards/mine：坏游标 400，不进用例")
    void badCursorIsRejected() throws Exception {
        mvc.perform(get("/api/v2/rewards/mine").header("Authorization", "Bearer student-token")
                        .param("cursor", "not-a-uuid"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(rewards);
    }

    @Test
    @DisplayName("POST /rewards/{code}/redeem：幂等键进用例，回执带核销码与兑换后余额")
    void redeemCarriesIdempotencyKey() throws Exception {
        when(rewards.redeem(TENANT, ACCOUNT, "MUG", "reward-key-0001"))
                .thenReturn(new RewardApplicationService.RedeemResult(redemptionView(), 200L, false));

        mvc.perform(post("/api/v2/rewards/MUG/redeem").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "reward-key-0001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.redemption.claimCode").value("ABCDEFGH"))
                .andExpect(jsonPath("$.remainingPoints").value(200))
                .andExpect(jsonPath("$.replayed").value(false));

        verify(rewards).redeem(TENANT, ACCOUNT, "MUG", "reward-key-0001");
    }

    @Test
    @DisplayName("重放如实回告：同一把幂等键第二次不会伪装成新兑换")
    void replayIsReportedHonestly() throws Exception {
        when(rewards.redeem(TENANT, ACCOUNT, "MUG", "reward-key-0001"))
                .thenReturn(new RewardApplicationService.RedeemResult(redemptionView(), 200L, true));

        mvc.perform(post("/api/v2/rewards/MUG/redeem").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "reward-key-0001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replayed").value(true));
    }

    @Test
    @DisplayName("缺 Idempotency-Key 头 400：扣分动作不许裸重试，且不进用例")
    void redeemRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/rewards/MUG/redeem").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(rewards);
    }

    @Test
    @DisplayName("幂等键形态非法（短于 8 位）400，不进用例")
    void malformedIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/rewards/MUG/redeem").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "abc"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(rewards);
    }

    @Test
    @DisplayName("积分不足按契约落 409 并点名错误码（页面据此显示「还差多少分」）")
    void insufficientPointsMapsToConflict() throws Exception {
        when(rewards.redeem(anyLong(), any(), eq("BICYCLE"), eq("reward-key-0001")))
                .thenThrow(ErrorCode.QUOTA_EXCEEDED.of("积分不足：需要 5000 分，当前 1200 分，还差 3800 分"));

        mvc.perform(post("/api/v2/rewards/BICYCLE/redeem").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "reward-key-0001"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QUOTA_EXCEEDED"));
    }

    @Test
    @DisplayName("不存在的奖励 404：别校有这一行也说「不存在」")
    void unknownRewardIsNotFound() throws Exception {
        when(rewards.redeem(anyLong(), any(), eq("GHOST"), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("奖励不存在"));

        mvc.perform(post("/api/v2/rewards/GHOST/redeem").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "reward-key-0002"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("视图不携带租户轴：响应里没有 schoolId/tenantId/accountId 之类的可伪造字段")
    void responseShapeHasNoTenantField() {
        List<String> fields = java.util.Arrays.stream(V2RewardController.RewardItemView.class
                        .getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName)
                .toList();
        assertThat(fields).doesNotContain("schoolId", "tenantId", "accountId");
    }

    private static RewardApplicationService.RedemptionView redemptionView() {
        return new RewardApplicationService.RedemptionView(REDEMPTION.toString(), ACCOUNT.toString(), "MUG",
                "马克杯", 400, "ABCDEFGH", RewardRedemption.REDEEMED, T0, null);
    }
}

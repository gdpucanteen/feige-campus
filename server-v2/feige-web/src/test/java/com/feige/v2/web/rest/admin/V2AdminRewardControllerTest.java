package com.feige.v2.web.rest.admin;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.identity.application.RewardApplicationService;
import com.feige.v2.identity.domain.GrowthReward;
import com.feige.v2.identity.domain.RewardRedemption;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 积分商城管理端交付面（V135）。
 *
 * <p>四条判据：① 只有管理员可达（学生 token 403，不是 401 也不是空页）；
 * ② 四条写路径都缺不了 {@code Idempotency-Key} 与审计理由（少一个就 400，绝不误落一行）；
 * ③ 每次成功写都有一行 {@code operation_audit}，动作码点名到位；
 * ④ 契约说不出来的状态值当场 500（库里多了契约没登记的一格，不能让页面静默渲染英文原文）。
 */
@DisplayName("积分商城管理端交付面（目录读写 + 兑换核销与撤销）")
class V2AdminRewardControllerTest {

    private static final PublicId REWARD = PublicId.random();
    private static final PublicId REDEMPTION = PublicId.random();
    private static final PublicId REDEEMER = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-10-31T08:00:00Z");
    private static final String KEY = "admin-reward-key-1";

    private RewardApplicationService rewards;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        rewards = mock(RewardApplicationService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminRewardController(rewards, V2AdminEndpointHarness.adminAudit(audit)),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("学生 token 403、匿名 401：六个口一律收窄，且不进用例")
    void onlyAdministratorsReachTheseRoutes() throws Exception {
        mvc.perform(get("/api/v2/admin/rewards").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v2/admin/rewards")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/admin/rewards/fulfillments")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimCode\":\"ABCDEFGH\",\"reason\":\"柜台发货\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(rewards);
    }

    @Test
    @DisplayName("GET /admin/rewards：目录含下架与不限量行；state 筛选原样进用例")
    void catalogKeepsClosedAndUnlimitedRows() throws Exception {
        when(rewards.adminCatalog(anyLong(), any())).thenReturn(List.of(
                entry(GrowthReward.ACTIVE, 5, 3),
                entry(GrowthReward.CLOSED, null, 0)));

        mvc.perform(get("/api/v2/admin/rewards").header("Authorization", "Bearer admin-token")
                        .param("state", GrowthReward.CLOSED))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rewards[0].code").value("MUG"))
                .andExpect(jsonPath("$.rewards[0].stockTotal").value(5))
                .andExpect(jsonPath("$.rewards[0].stockUsed").value(3))
                .andExpect(jsonPath("$.rewards[0].state").value(GrowthReward.ACTIVE))
                .andExpect(jsonPath("$.rewards[1].state").value(GrowthReward.CLOSED))
                .andExpect(jsonPath("$.rewards[1].stockTotal").doesNotExist())
                .andExpect(jsonPath("$.rewards[0].description").doesNotExist());

        verify(rewards).adminCatalog(101L, GrowthReward.CLOSED);
    }

    @Test
    @DisplayName("GET /admin/rewards：值域外的 state 当场 400，不进用例")
    void catalogStateFilterIsChecked() throws Exception {
        mvc.perform(get("/api/v2/admin/rewards").header("Authorization", "Bearer admin-token")
                        .param("state", "SOLD_OUT"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(rewards);
    }

    @Test
    @DisplayName("POST /admin/rewards：201 + 幂等键 + 审计理由，缺一律 400 且不落目录行")
    void createRequiresKeyAndReason() throws Exception {
        when(rewards.createReward(eq(101L), eq("COFFEE"), eq("咖啡券"), any(), eq(300), any(), any(),
                any(), any(), any())).thenReturn(entry(GrowthReward.ACTIVE, null, 0));

        mvc.perform(post("/api/v2/admin/rewards").header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"COFFEE\",\"name\":\"咖啡券\",\"costPoints\":300,"
                                + "\"reason\":\"秋季活动上架\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("MUG"));
        assertThat(audit.appended).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("REWARD_CREATE");
            assertThat(entry.targetType()).isEqualTo("growth_reward");
            assertThat(entry.reason()).isEqualTo("秋季活动上架");
        });

        audit.appended.clear();
        mvc.perform(post("/api/v2/admin/rewards").header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"COFFEE\",\"name\":\"咖啡券\",\"costPoints\":300,"
                                + "\"reason\":\"缺幂等键\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/admin/rewards").header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"COFFEE\",\"name\":\"咖啡券\",\"costPoints\":300}"))
                .andExpect(status().isBadRequest());
        assertThat(audit.appended).as("被拒的写不得留下审计行").isEmpty();
    }

    @Test
    @DisplayName("PATCH /admin/rewards/{id}：id 与改写字段进用例，并落 REWARD_UPDATE 审计")
    void updateForwardsPatch() throws Exception {
        when(rewards.updateReward(eq(101L), eq(REWARD), any(), any(), eq(280), any(), eq(Boolean.TRUE),
                any(), any(), any(), eq(GrowthReward.CLOSED))).thenReturn(entry(GrowthReward.CLOSED, null, 0));

        mvc.perform(patch("/api/v2/admin/rewards/" + REWARD).header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"costPoints\":280,\"stockUnlimited\":true,\"state\":\"CLOSED\","
                                + "\"reason\":\"改价并下架\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value(GrowthReward.CLOSED));

        verify(rewards).updateReward(101L, REWARD, null, null, 280, null, Boolean.TRUE, null, null, null,
                GrowthReward.CLOSED);
        assertThat(audit.appended).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("REWARD_UPDATE");
            assertThat(entry.targetId()).isEqualTo(REWARD);
            assertThat(entry.afterSummary()).contains("state=CLOSED");
        });
    }

    @Test
    @DisplayName("PATCH 坏 id 400；库存低于已兑数量按契约落 409")
    void updateRejectsBadIdAndConflict() throws Exception {
        mvc.perform(patch("/api/v2/admin/rewards/not-a-uuid").header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"改价\"}"))
                .andExpect(status().isBadRequest());

        when(rewards.updateReward(anyLong(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(ErrorCode.CONFLICT.of("库存不能改到已兑数量以下（已兑 1 件）"));
        mvc.perform(patch("/api/v2/admin/rewards/" + REWARD).header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stockTotal\":1,\"reason\":\"压库存\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("已兑 1 件")));
    }

    @Test
    @DisplayName("GET /admin/rewards/redemptions：状态筛选 + 游标分页进用例")
    void redemptionQueueIsScoped() throws Exception {
        PublicId cursor = PublicId.random();
        when(rewards.adminRedemptions(eq(101L), any(), anyInt(), eq(RewardRedemption.REDEEMED)))
                .thenReturn(new RewardApplicationService.RedemptionPage(List.of(redemptionView()),
                        cursor.toString(), true));

        mvc.perform(get("/api/v2/admin/rewards/redemptions").header("Authorization", "Bearer admin-token")
                        .param("state", RewardRedemption.REDEEMED).param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].claimCode").value("ABCDEFGH"))
                .andExpect(jsonPath("$.items[0].accountId").value(REDEEMER.toString()))
                .andExpect(jsonPath("$.nextCursor").value(cursor.toString()))
                .andExpect(jsonPath("$.hasMore").value(true));

        verify(rewards).adminRedemptions(101L, null, 20, RewardRedemption.REDEEMED);
    }

    @Test
    @DisplayName("POST /admin/rewards/fulfillments：核销码 + 理由进用例，落 REWARD_FULFILL 审计")
    void fulfillAuditsThePickup() throws Exception {
        // 控制器把请求里的原样码交给用例，归一化（大小写/易混字符）是用例内部的裁决，替身不许提前替它做。
        when(rewards.fulfill(eq(101L), any(PublicId.class), eq("abcdefgh"))).thenReturn(redemptionView());

        mvc.perform(post("/api/v2/admin/rewards/fulfillments").header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimCode\":\"abcdefgh\",\"reason\":\"本人到店自取\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value(RewardRedemption.REDEEMED));

        assertThat(audit.appended).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("REWARD_FULFILL");
            assertThat(entry.targetType()).isEqualTo("reward_redemption");
            assertThat(entry.afterSummary()).contains("claimCode=ABCDEFGH");
        });

        mvc.perform(post("/api/v2/admin/rewards/fulfillments").header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimCode\":\"ABCDEFGH\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /admin/rewards/redemptions/{id}/cancel：撤销落审计；缺理由 400")
    void cancelIsAudited() throws Exception {
        when(rewards.cancel(101L, REDEMPTION)).thenReturn(
                new RewardApplicationService.RedemptionView(REDEMPTION.toString(), REDEEMER.toString(), "MUG",
                        "马克杯", 400, "ABCDEFGH", RewardRedemption.CANCELLED, T0, null));

        mvc.perform(post("/api/v2/admin/rewards/redemptions/" + REDEMPTION + "/cancel")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"门店临时缺货，已电话告知\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value(RewardRedemption.CANCELLED));

        assertThat(audit.appended).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("REWARD_CANCEL");
            assertThat(entry.afterSummary()).contains("refundPoints=400");
        });

        mvc.perform(post("/api/v2/admin/rewards/redemptions/" + REDEMPTION + "/cancel")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("库里出现契约没登记的状态值：当场 500 并点名那一格，不静默下发英文原文")
    void unregisteredStateValueFailsLoud() throws Exception {
        when(rewards.adminCatalog(anyLong(), any())).thenReturn(List.of(
                new RewardApplicationService.RewardAdminView(REWARD.toString(), "MUG", "马克杯", null, 400,
                        5, 0, 1, null, null, "SOLD_OUT", T0, T0, 1L)));

        mvc.perform(get("/api/v2/admin/rewards").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("SOLD_OUT")));
    }

    private static RewardApplicationService.RewardAdminView entry(String state, Integer stockTotal,
                                                                  int stockUsed) {
        return new RewardApplicationService.RewardAdminView(REWARD.toString(), "MUG", "马克杯", null, 400,
                stockTotal, stockUsed, 1, null, null, state, T0, T0, 1L);
    }

    private static RewardApplicationService.RedemptionView redemptionView() {
        return new RewardApplicationService.RedemptionView(REDEMPTION.toString(), REDEEMER.toString(), "MUG",
                "马克杯", 400, "ABCDEFGH", RewardRedemption.REDEEMED, T0, null);
    }
}

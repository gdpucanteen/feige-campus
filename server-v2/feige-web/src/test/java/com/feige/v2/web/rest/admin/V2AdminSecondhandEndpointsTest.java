package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.feige.v2.commerce.application.SecondhandListingReviewApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.application.SecondhandSettingsApplicationService;
import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SecondhandNotificationTemplatePort;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;

/**
 * 二手管理端三控制器(审核队列/全局设置/360°档案)的交付面:守卫顺序 + 契约形状 + 审计落点。
 * 领域判定在应用服务(Mockito 替身,精确打桩——缺桩即 500 是交付面测试要暴露的),本类不复述规则。
 */
@DisplayName("二手管理端(审核/设置/档案)的 REST 交付面")
class V2AdminSecondhandEndpointsTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-30T08:00:00Z");

    private final SecondhandListingRepository listings = mock(SecondhandListingRepository.class);
    private final SecondhandListingReviewApplicationService reviewService =
            mock(SecondhandListingReviewApplicationService.class);
    private final com.feige.v2.content.port.AuthorQueryPort authors =
            mock(com.feige.v2.content.port.AuthorQueryPort.class);
    private final AdminAuditService adminAudit = mock(AdminAuditService.class);
    private final SecondhandPolicyApplicationService policy =
            mock(SecondhandPolicyApplicationService.class);
    private final SecondhandSettingsApplicationService settingsService =
            mock(SecondhandSettingsApplicationService.class);
    private final TimeProvider time = TimeProvider.fixed(T0);

    private org.springframework.test.web.servlet.MockMvc reviewMvc;
    private org.springframework.test.web.servlet.MockMvc settingsMvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(listings, reviewService, authors, adminAudit, policy, settingsService);
        // 作者快照桩:审核回执要过 AuthorSnapshotPublic.verification 出参闸,快照缺失=500
        when(authors.findAuthor(any())).thenReturn(java.util.Optional.of(new AuthorSnapshot(
                PublicId.random(), "卖家甲", TENANT,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, false)));
        TenantApplicationService tenants = V2AdminEndpointHarness.tenants();
        reviewMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandReviewController(reviewService, authors, adminAudit), tenants);
        settingsMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandSettingsController(policy, settingsService, adminAudit, time), tenants);
    }

    private SecondhandListing listing(SecondhandListing.State state) {
        return new SecondhandListing(PublicId.random(), TENANT, PublicId.random(), "审核队列商品", "描述",
                SecondhandListing.ConditionLevel.GOOD, Money.ofCnyMinor(2_500L), "教材", List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, state, 0L, T0, T0, 1L);
    }

    // ------------------------------------------------------------------ 审核队列

    @Test
    @DisplayName("GET 队列默认 REVIEWING:行形状含匿名标记与状态")
    void queueDefaultsToReviewing() throws Exception {
        when(reviewService.queue(TENANT, SecondhandListing.State.REVIEWING, null, 20))
                .thenReturn(new CursorPage<>(List.of(listing(SecondhandListing.State.REVIEWING)), null, false));

        reviewMvc.perform(get("/api/v2/admin/secondhand/listings")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("REVIEWING"))
                .andExpect(jsonPath("$.items[0].anonymous").value(false))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    @DisplayName("POST 审核:决策透传应用服务并落操作审计")
    void reviewDecisionPassthrough() throws Exception {
        PublicId listingId = PublicId.random();
        SecondhandListing approved = listing(SecondhandListing.State.ON_SALE);
        when(reviewService.review(any(), any())).thenReturn(approved);

        reviewMvc.perform(post("/api/v2/admin/secondhand/listings/" + listingId.value() + "/review")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-review-0001")
                        .contentType("application/json")
                        .content("{\"decision\":\"APPROVE\",\"reason\":\"成色与描述一致\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ON_SALE"));

        ArgumentCaptor<SecondhandListingReviewApplicationService.ReviewCommand> captor =
                ArgumentCaptor.forClass(SecondhandListingReviewApplicationService.ReviewCommand.class);
        Mockito.verify(reviewService).review(any(), captor.capture());
        org.assertj.core.api.Assertions.assertThat(captor.getValue().decision())
                .isEqualTo(SecondhandListingReviewRepository.ReviewRecord.Decision.APPROVE);
        org.assertj.core.api.Assertions.assertThat(captor.getValue().reason()).isEqualTo("成色与描述一致");
    }

    // ------------------------------------------------------------------ 全局设置

    @Test
    @DisplayName("GET settings:未配置租户返回 version=0 的文档默认口径")
    void settingsUnconfiguredReturnsDefaults() throws Exception {
        when(policy.settings(TENANT)).thenReturn(SecondhandGlobalSettings.defaults());
        when(settingsService.find(TENANT)).thenReturn(java.util.Optional.empty());

        settingsMvc.perform(get("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.quota.freeListingQuota").value(4))
                .andExpect(jsonPath("$.expiryHandling.overQuotaStrategy").value("KEEP_ALL"))
                .andExpect(jsonPath("$.moderation.reviewEnabled").value(false))
                .andExpect(jsonPath("$.notificationTemplates").isEmpty());
    }

    @Test
    @DisplayName("PUT settings:乐观锁冲突 409;成功后版本推进(冲突与成功同键)")
    void updateConflictThenSuccess() throws Exception {
        String body = "{\"expectedVersion\":1,\"reason\":\"调整毕业季额度配置\",\"quota\":"
                + "{\"freeListingQuota\":6,\"freeUnlimited\":false,\"membershipTriggerEnabled\":true},"
                + "\"membership\":{\"plans\":[]},"
                + "\"graduationSeason\":{\"enabled\":false,\"quota\":20,\"unlimited\":false,"
                + "\"title\":\"毕业季清仓\",\"announcement\":\"公告\"},"
                + "\"imRetention\":{\"retentionDays\":90,\"destroyEnabled\":true},"
                + "\"moderation\":{\"reviewEnabled\":false},"
                + "\"expiryHandling\":{\"overQuotaStrategy\":\"KEEP_ALL\",\"keepRecentN\":0},"
                + "\"notificationTemplates\":[]}";

        when(settingsService.save(eq(TENANT), any(), any(), eq(1), any())).thenReturn(java.util.Optional.empty());
        when(policy.settings(TENANT)).thenReturn(SecondhandGlobalSettings.defaults());
        when(settingsService.find(TENANT)).thenReturn(java.util.Optional.empty());

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-0001")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isConflict());

        // 成功路径:viewOf 走 policy.settings + settings.find(返回保存后版本)
        when(settingsService.save(eq(TENANT), any(), any(), eq(1), any())).thenReturn(
                java.util.Optional.of(new SecondhandSettingsApplicationService.Saved(2,
                        SecondhandGlobalSettings.defaults(), PublicId.random(), T0)));
        when(settingsService.find(TENANT)).thenReturn(java.util.Optional.of(
                new SecondhandSettingsApplicationService.Saved(2, SecondhandGlobalSettings.defaults(),
                        PublicId.random(), T0)));
        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-0001")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
    }

    // ------------------------------------------------------------------ 360° 档案

    @Test
    @DisplayName("GET 档案:reason 必填;返回聚合形状并写访问审计")
    void profileAggregatesAndAudits() throws Exception {
        PublicId subject = PublicId.random();
        SecondhandProfileAccessAuditRepository.AccessRecord[] captured = {null};
        SecondhandProfileAccessAuditRepository audit = new SecondhandProfileAccessAuditRepository() {
            @Override
            public void insert(AccessRecord record) {
                captured[0] = record;
            }
        };
        StudentVerificationSnapshotPort verifications = (accountId, schoolId) ->
                new StudentVerificationSnapshotPort.Snapshot(
                        com.feige.v2.contracts.access.VerificationStatus.VERIFIED, schoolId, true);
        SecondhandOrderRepository orders = mock(SecondhandOrderRepository.class);
        when(orders.orderStatsFor(eq(TENANT), any())).thenReturn(
                new SecondhandOrderRepository.OrderStats(1, 0, 2, 1));
        SecondhandCreditRepository credits = mock(SecondhandCreditRepository.class);
        when(credits.find(eq(TENANT), any())).thenReturn(java.util.Optional.empty());
        when(credits.countEvents(eq(TENANT), any())).thenReturn(2L);
        when(listings.listingStatsFor(eq(TENANT), any())).thenReturn(
                new SecondhandListingRepository.ListingStats(1, 1, 0, 0, 0));
        // 档案列表:第一页含 1 条在售
        when(listings.findPageBySeller(eq(TENANT), any(), any(), eq(5)))
                .thenReturn(new CursorPage<>(List.of(listing(SecondhandListing.State.ON_SALE)), null, false));

        SecondhandUserProfileApplicationService realProfiles =
                new SecondhandUserProfileApplicationService(listings, orders, credits, audit, verifications,
                        time, V2Metrics.noop());

        TenantApplicationService tenants = V2AdminEndpointHarness.tenants();
        org.springframework.test.web.servlet.MockMvc profileMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandProfileController(realProfiles, adminAudit), tenants);

        // reason 过短在交付层 400
        profileMvc.perform(get("/api/v2/admin/secondhand/users/" + subject.value() + "/profile")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "abc"))
                .andExpect(status().isBadRequest());

        profileMvc.perform(get("/api/v2/admin/secondhand/users/" + subject.value() + "/profile")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "投诉处置核查"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(subject.value()))
                .andExpect(jsonPath("$.listingStats.total").value(1))
                .andExpect(jsonPath("$.orderStats.sellerTotal").value(2))
                .andExpect(jsonPath("$.credit.sufficientData").value(true))
                .andExpect(jsonPath("$.recentListings").isNotEmpty());

        org.assertj.core.api.Assertions.assertThat(captured[0]).isNotNull();
        org.assertj.core.api.Assertions.assertThat(captured[0].subjectId()).isEqualTo(subject);
        org.assertj.core.api.Assertions.assertThat(captured[0].reason()).isEqualTo("投诉处置核查");
    }
}

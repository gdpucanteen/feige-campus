package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.feige.v2.commerce.application.SecondhandListingReviewApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.application.SecondhandSettingsApplicationService;
import com.feige.v2.commerce.application.SecondhandSellerCountPreviewService;
import com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService;
import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandSearchAliases;
import com.feige.v2.commerce.domain.policy.SecondhandHomeDisplay;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandAdminProfileReadPort;

// 2026-11-27 staging 冒烟回归锁：standalone MockMvc 不挂 validator，@Valid 从不执行——
// 排序请求体把 @NotBlank 标在 List<String> 上（HV000030 恒 500）的缺陷，27 个 HTTP 用例全绿。
// 回归锁直接对准请求体注解，让"注解用错类型"在单测层就爆炸。
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SecondhandNotificationTemplatePort;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository;
import com.feige.v2.commerce.port.SecondhandUserDirectoryPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.kernel.anon.AnonymousPersona;
import com.feige.v2.kernel.anon.AnonymousPersonaGenerator;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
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
    private final com.feige.v2.commerce.application.SecondhandListingCommentApplicationService commentService =
            mock(com.feige.v2.commerce.application.SecondhandListingCommentApplicationService.class);
    private final com.feige.v2.content.port.AuthorQueryPort authors =
            mock(com.feige.v2.content.port.AuthorQueryPort.class);
    private final AdminAuditService adminAudit = mock(AdminAuditService.class);
    private final SecondhandPolicyApplicationService policy =
            mock(SecondhandPolicyApplicationService.class);
    private final SecondhandSettingsApplicationService settingsService =
            mock(SecondhandSettingsApplicationService.class);
    private final com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository campaignBudgets =
            mock(com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.class);
    private final com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort campaignAccounting =
            mock(com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort.class);
    private final SecondhandSellerCountPreviewService sellerCountPreview =
            mock(SecondhandSellerCountPreviewService.class);
    private final SecondhandLegacyNoticePolicyService legacyNoticePolicies =
            mock(SecondhandLegacyNoticePolicyService.class);
    private final TimeProvider time = TimeProvider.fixed(T0);
    private final RecordingUnitOfWork unitOfWork = new RecordingUnitOfWork();

    private org.springframework.test.web.servlet.MockMvc reviewMvc;
    private org.springframework.test.web.servlet.MockMvc settingsMvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(listings, reviewService, commentService, authors, adminAudit, policy, settingsService,
                sellerCountPreview,
                legacyNoticePolicies, campaignBudgets, campaignAccounting);
        when(campaignAccounting.confirmedPlatformRevenueAvailable(anyLong())).thenReturn(Money.ZERO_CNY);
        // 作者快照桩:审核回执要过 AuthorSnapshotPublic.verification 出参闸。
        // 该格自 2026-10-12 起是**可选格**(契约 required 只剩 authorId),读不到时就整键缺席——
        // 不再像从前那样 fail-closed 成 500。这里始终桩一份 VERIFIED 快照,是为了固定住"有值"那半边。
        when(authors.findAuthor(any())).thenReturn(java.util.Optional.of(new AuthorSnapshot(
                PublicId.random(), "卖家甲", TENANT,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, false)));
        when(reviewService.lowPriceReview(any(), any())).thenReturn(java.util.Optional.empty());
        TenantApplicationService tenants = V2AdminEndpointHarness.tenants();
        reviewMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandReviewController(reviewService, commentService, authors, adminAudit, unitOfWork), tenants);
        settingsMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandSettingsController(policy, settingsService, sellerCountPreview, payoutHolds(),
                        tradeTimings(), tradeNodes(), legacyNoticePolicies, adminAudit, time, unitOfWork,
                        new com.feige.v2.commerce.application.SecondhandCampaignSubsidyService(
                                campaignBudgets, campaignAccounting, unitOfWork, time)), tenants);
    }

    @Test
    void feeSnapshotsExposeFrozenCampaignDiscountAndKeepLegacyRowsCompatible() throws Exception {
        var discounted = new SecondhandFeeSnapshot(TENANT, PublicId.random(), Money.ofCnyMinor(1000),
                Money.ofCnyMinor(200), Money.ofCnyMinor(100), Money.ofCnyMinor(700), Money.ofCnyMinor(900),
                Money.ofCnyMinor(300), Money.ZERO_CNY, T0, null, null, null, Money.ofCnyMinor(500), "move-out", 7);
        var legacy = new SecondhandFeeSnapshot(TENANT, PublicId.random(), Money.ofCnyMinor(1000),
                Money.ofCnyMinor(200), Money.ofCnyMinor(100), Money.ofCnyMinor(1200), Money.ofCnyMinor(900),
                Money.ofCnyMinor(300), T0);
        when(reviewService.feeSnapshotPage(eq(TENANT), isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(discounted, legacy), null, false));
        when(reviewService.feeSnapshotPlatformRevenueTotal(TENANT)).thenReturn(600L);

        reviewMvc.perform(get("/api/v2/admin/secondhand/fee-snapshots")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].buyerTotalMinor").value(700))
                .andExpect(jsonPath("$.items[0].subsidyDiscountMinor").value(500))
                .andExpect(jsonPath("$.items[0].subsidyCampaignKey").value("move-out"))
                .andExpect(jsonPath("$.items[0].subsidySettingsRevision").value(7))
                .andExpect(jsonPath("$.items[0].channelFeeEstimate").doesNotExist())
                .andExpect(jsonPath("$.items[1].subsidyDiscountMinor").value(0))
                .andExpect(jsonPath("$.items[1].subsidyCampaignKey").doesNotExist())
                .andExpect(jsonPath("$.items[1].subsidySettingsRevision").value(0))
                .andExpect(jsonPath("$.platformRevenueTotalMinor").value(600));
    }

    @Test
    void channelFeePreviewCalculatesUnsavedRuleWithoutWrites() throws Exception {
        settingsMvc.perform(post("/api/v2/admin/secondhand/settings/channel-fee-preview")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(channelFeePreviewBody(50, 10)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("CNY"))
                .andExpect(jsonPath("$.buyerServiceFeeMinor").value(0))
                .andExpect(jsonPath("$.sellerCommissionMinor").value(50))
                .andExpect(jsonPath("$.channelCostMinor").value(60))
                .andExpect(jsonPath("$.buyerShareMinor").value(12))
                .andExpect(jsonPath("$.sellerShareMinor").value(18))
                .andExpect(jsonPath("$.platformShareMinor").value(30))
                .andExpect(jsonPath("$.buyerChargeMinor").value(10_512))
                .andExpect(jsonPath("$.sellerReceivesMinor").value(9_932))
                .andExpect(jsonPath("$.platformMarginMinor").value(20));
        verifyNoInteractions(settingsService, adminAudit);
        org.junit.jupiter.api.Assertions.assertEquals(0, unitOfWork.calls);
    }

    @Test
    void campaignSubsidyPreviewUsesSchoolBalancesAndShowsBudgetAndMarginShortfalls() throws Exception {
        long tenant = V2AdminEndpointHarness.TENANT_A;
        when(campaignAccounting.confirmedPlatformRevenueAvailable(tenant)).thenReturn(Money.ofCnyMinor(100));
        when(campaignBudgets.summary(tenant, "move-out")).thenReturn(java.util.Optional.of(
                new com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.BudgetSummary(
                        tenant, "move-out", 1, Money.ofCnyMinor(150), Money.ofCnyMinor(50), Money.ZERO_CNY, 1)));
        String draft = channelFeePreviewBody(50, 10).strip().replaceFirst("}$", """
                ,"campaignSubsidy":{"campaignKey":"move-out","rule":{"currency":"CNY","enabled":true,
                  "totalBudgetMinor":300,"discountType":"FIXED","discountValue":12,
                  "perOrderCapMinor":12,"perBuyerCapMinor":24}}}
                """);

        settingsMvc.perform(post("/api/v2/admin/secondhand/settings/channel-fee-preview")
                        .header("Authorization", "Bearer admin-token").contentType("application/json").content(draft))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.campaignSubsidy.discountMinor").value(12))
                .andExpect(jsonPath("$.campaignSubsidy.buyerChargeMinor").value(10_500))
                .andExpect(jsonPath("$.campaignSubsidy.sellerReceivesMinor").value(9_932))
                .andExpect(jsonPath("$.campaignSubsidy.platformNetMinor").value(8))
                .andExpect(jsonPath("$.campaignSubsidy.minimumPlatformMarginMinor").value(10))
                .andExpect(jsonPath("$.campaignSubsidy.belowMinimumMargin").value(true))
                .andExpect(jsonPath("$.campaignSubsidy.confirmedRevenueShortfallMinor").value(50))
                .andExpect(jsonPath("$.campaignSubsidy.orderBudgetShortfallMinor").value(0))
                .andExpect(jsonPath("$.campaignSubsidy.remainingBudgetMinor").value(238));
        settingsMvc.perform(post("/api/v2/admin/secondhand/settings/channel-fee-preview")
                        .header("Authorization", "Bearer admin-token").contentType("application/json")
                        .content(draft.replace("\"totalBudgetMinor\":300", "\"totalBudgetMinor\":55")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.campaignSubsidy.orderBudgetShortfallMinor").value(7))
                .andExpect(jsonPath("$.campaignSubsidy.remainingBudgetMinor").value(0));
        settingsMvc.perform(post("/api/v2/admin/secondhand/settings/channel-fee-preview")
                        .header("Authorization", "Bearer student-token").contentType("application/json").content(draft))
                .andExpect(status().isForbidden());
        verifyNoInteractions(settingsService, adminAudit);
        org.junit.jupiter.api.Assertions.assertEquals(0, unitOfWork.calls);
    }

    @Test
    void channelFeePreviewRejectsBelowMarginAndInvalidShares() throws Exception {
        String path = "/api/v2/admin/secondhand/settings/channel-fee-preview";
        settingsMvc.perform(post(path).header("Authorization", "Bearer admin-token")
                        .contentType("application/json").content(channelFeePreviewBody(50, 21)))
                .andExpect(status().isConflict());
        settingsMvc.perform(post(path).header("Authorization", "Bearer admin-token")
                        .contentType("application/json").content(channelFeePreviewBody(49, 10)))
                .andExpect(status().isBadRequest());
        settingsMvc.perform(post(path).header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(channelFeePreviewBody(50, 10).replace("\"CNY\"", "\"USD\"")))
                .andExpect(status().isBadRequest());
        settingsMvc.perform(post(path).header("Authorization", "Bearer student-token")
                        .contentType("application/json").content(channelFeePreviewBody(50, 10)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(settingsService, adminAudit);
    }

    private static String channelFeePreviewBody(int platformPercent, int minimumMargin) {
        return """
                {"itemAmountMinor":10000,"errandFeeMinor":500,"currency":"CNY","member":true,"channel":"WECHAT",
                 "feePolicy":{"buyerServiceFeeBps":200,"sellerCommissionBps":100,
                   "memberServiceFeeDiscountBps":10000,"memberCommissionDiscountBps":5000,
                   "channelFeeRules":[{"channel":"WECHAT","enabled":false,"rateBps":0,
                     "feeBasis":"FINAL_BUYER_CHARGE","fixedCostMinor":60,"buyerShareBps":2000,
                     "sellerShareBps":3000,"platformShareBps":%d,"minimumPlatformMarginMinor":%d}]}}
                """.formatted(platformPercent * 100, minimumMargin);
    }

    @Test
    void settingsAuditRunsInsideSameTransactionAsWrite() throws Exception {
        org.mockito.Mockito.doAnswer(invocation -> {
            org.junit.jupiter.api.Assertions.assertTrue(unitOfWork.active,
                    "审计必须与配置保存共享事务边界");
            return null;
        }).when(adminAudit).record(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());

        settingsMvc.perform(put("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-payout-hold-atomicity")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"holdDays\":3,\"expectedVersion\":0,\"reason\":\"配置与审计同时提交\"}"))
                .andExpect(status().isOk());
        org.junit.jupiter.api.Assertions.assertEquals(1, unitOfWork.calls);
    }

    @Test
    void otherSettingsWritesShareTransactionWithAudit() throws Exception {
        org.mockito.Mockito.doAnswer(invocation -> {
            org.junit.jupiter.api.Assertions.assertTrue(unitOfWork.active,
                    "每种设置写入的审计都必须共享事务边界");
            return null;
        }).when(adminAudit).record(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        var defaults = SecondhandGlobalSettings.defaults();
        when(settingsService.save(eq(TENANT), any(), any(), eq(0), any()))
                .thenReturn(Optional.of(new SecondhandSettingsApplicationService.Saved(
                        1, defaults, PublicId.random(), T0)));
        when(settingsService.find(TENANT)).thenReturn(Optional.of(
                new SecondhandSettingsApplicationService.Saved(1, defaults, PublicId.random(), T0)));
        when(legacyNoticePolicies.versioned(TENANT)).thenReturn(
                new SecondhandLegacyNoticePolicyService.Versioned(
                        com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy.DEFAULTS, 0, false));
        when(legacyNoticePolicies.save(eq(TENANT), any(), any(), any(), eq(0L))).thenReturn(
                new SecondhandLegacyNoticePolicyService.Versioned(
                        com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy.DEFAULTS, 1, true));

        String[][] writes = {
                {"settings", settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")},
                {"trade-timing", "{\"offerTtlHours\":12,\"acceptedTtlHours\":2,\"expectedVersion\":0,\"reason\":\"调整议价时限\"}"},
                {"trade-nodes", "{\"autoReleaseGraceDays\":2,\"evidenceHours\":24,\"giftClaimHours\":24,\"expectedVersion\":0,\"reason\":\"调整交易时限\"}"},
                {"legacy-anonymous-notice-policy", "{\"enabled\":true,\"reminderIntervalHours\":168,\"maxReminderCount\":3,\"responseWindowDays\":30,\"overdueAction\":\"KEEP_PRIVATE\",\"expectedVersion\":0,\"reason\":\"调整提醒策略\"}"}
        };
        for (String[] write : writes) {
            settingsMvc.perform(put("/api/v2/admin/secondhand/" + write[0])
                            .header("Authorization", "Bearer admin-token")
                            .header("Idempotency-Key", "sh-atomicity-" + write[0])
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content(write[1]))
                    .andExpect(status().isOk());
        }
        org.junit.jupiter.api.Assertions.assertEquals(writes.length, unitOfWork.calls);
    }

    private static final class RecordingUnitOfWork implements UnitOfWork {
        private boolean active;
        private int calls;

        @Override
        public <T> T inTransaction(java.util.function.Supplier<T> action) {
            calls++;
            active = true;
            try {
                return action.get();
            } finally {
                active = false;
            }
        }
    }

    private SecondhandListing listing(SecondhandListing.State state) {
        return listing(state, false, PublicId.random());
    }

    private SecondhandListing listing(SecondhandListing.State state, boolean anonymous, PublicId seller) {
        return new SecondhandListing(PublicId.random(), TENANT, seller, "审核队列商品", "描述",
                SecondhandListing.ConditionLevel.GOOD, Money.ofCnyMinor(2_500L), "教材", List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, anonymous, state, 0L, T0, T0, 1L, null, null, null);
    }

    /** 管理端匿名 seller persona 的期望值：与公开侧同一枚 pseudonymId 的确定性派生。 */
    private static AnonymousPersona personaFor(PublicId pseudonymId) {
        UUID uuid = pseudonymId.uuid();
        ByteBuffer seed = ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits());
        return AnonymousPersonaGenerator.legacyDerive(seed.array());
    }

    // ------------------------------------------------------------------ 审核队列

    @Test
    void takedownPassesListingVersionAndAuditsReplayInsideTheTransaction() throws Exception {
        SecondhandListing before = listing(SecondhandListing.State.ON_SALE);
        SecondhandListing after = before.takeDown(T0);
        String reason = "核实为平台禁售物品";
        var command = new SecondhandListingReviewApplicationService.AdminDelistCommand(
                TENANT, before.listingId(), reason, before.version());
        var key = IdempotencyKey.of("sh-takedown-http");
        when(reviewService.adminDelist(any(), eq(command), eq(key))).thenAnswer(invocation -> {
            org.junit.jupiter.api.Assertions.assertTrue(unitOfWork.active);
            return new SecondhandListingReviewApplicationService.TakedownResult(
                    after, unitOfWork.calls == 1 ? before.state() : null);
        });
        Mockito.doAnswer(invocation -> {
            org.junit.jupiter.api.Assertions.assertTrue(unitOfWork.active);
            return null;
        }).when(adminAudit).record(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());

        String path = "/api/v2/admin/secondhand/listings/" + before.listingId().value() + "/takedown";
        String body = """
                {"reason":"  %s  ","expectedVersion":%d}
                """.formatted(reason, before.version());
        reviewMvc.perform(post(path).header("Authorization", "Bearer admin-token")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        for (int attempt = 0; attempt < 2; attempt++) {
            reviewMvc.perform(post(path).header("Authorization", "Bearer admin-token")
                            .header("Idempotency-Key", key.value())
                            .contentType("application/json").content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("REMOVED"))
                    .andExpect(jsonPath("$.version").value(after.version()))
                    .andExpect(jsonPath("$.takedownAt").value(T0.toString()));
        }
        verify(reviewService, Mockito.times(2)).adminDelist(any(), eq(command), eq(key));
        verify(adminAudit).record(any(), eq(AdminAuditService.SensitiveAction.SECONDHAND_LISTING_REVIEW),
                eq("secondhand_listing"), eq(before.listingId()), eq(reason), eq(before.listingId().value()),
                eq("state=ON_SALE"), eq("state=REMOVED,takedownAt=" + T0), any(), any());
        verify(adminAudit).record(any(), eq(AdminAuditService.SensitiveAction.SECONDHAND_LISTING_REVIEW),
                eq("secondhand_listing"), eq(before.listingId()), eq(reason), eq(before.listingId().value()),
                eq("state=REMOVED"), eq("state=REMOVED,takedownAt=" + T0 + ",outcome=REPLAYED"), any(), any());
    }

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
    @DisplayName("GET 队列:匿名商品下发与公开侧同源的 persona 三格")
    void queueAnonymousCarriesPersona() throws Exception {
        PublicId seller = PublicId.random();
        PublicId pseudonym = PublicId.random();
        AnonymousPersona persona = personaFor(pseudonym);
        when(authors.pseudonymFor(seller, TENANT)).thenReturn(pseudonym);
        when(reviewService.queue(TENANT, SecondhandListing.State.REVIEWING, null, 20))
                .thenReturn(new CursorPage<>(List.of(listing(SecondhandListing.State.REVIEWING, true, seller)),
                        null, false));

        reviewMvc.perform(get("/api/v2/admin/secondhand/listings")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].seller.authorId").value(seller.value()))
                .andExpect(jsonPath("$.items[0].seller.anonymous").value(true))
                .andExpect(jsonPath("$.items[0].seller.anonymousName").value(persona.alias()))
                .andExpect(jsonPath("$.items[0].seller.anonymousAvatar").value(persona.avatarKey()));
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

    // ------------------------------------------------------------------ 商品详情（2026-11-07）

    @Test
    @DisplayName("GET 商品详情:全字段 + 留言首屏（留言只回 PUBLISHED，匿名不掩码）")
    void listingDetailReturnsFieldsAndComments() throws Exception {
        PublicId listingId = PublicId.random();
        var disclosure = new SecondhandListing.CategoryDisclosure("BOOKS", 2, List.of(
                new SecondhandListing.DisclosureAnswer("PAGES", "缺第 31 页", List.of(0), "页码完整度", "缺第 31 页")));
        var target = new SecondhandListing(listingId, TENANT, PublicId.random(), "审核队列商品", "描述",
                SecondhandListing.ConditionLevel.GOOD, Money.ofCnyMinor(2_500L), "教材", List.of(PublicId.random()),
                SecondhandListing.ContactPolicy.DM_ONLY, false, SecondhandListing.State.REMOVED, 0, T0, T0, 1,
                null, null, SecondhandListing.TradeMode.F2F, 0, null, null, null, null, disclosure);
        when(reviewService.detail(any(), eq(listingId))).thenReturn(target);
        com.feige.v2.commerce.domain.trade.SecondhandListingComment comment =
                new com.feige.v2.commerce.domain.trade.SecondhandListingComment(PublicId.random(), TENANT, listingId,
                        PublicId.random(), "还在吗？", true,
                        new com.feige.v2.commerce.domain.trade.SecondhandListingComment.AuthorVerification(
                                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, TENANT),
                        com.feige.v2.commerce.domain.trade.SecondhandListingComment.State.PUBLISHED, T0);
        when(commentService.adminList(any(), eq(listingId), isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(comment), "next-comment", true));

        reviewMvc.perform(get("/api/v2/admin/secondhand/listings/" + listingId.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listing.id").value(target.listingId().value()))
                .andExpect(jsonPath("$.listing.state").value("REMOVED"))
                .andExpect(jsonPath("$.listing.title").value("审核队列商品"))
                .andExpect(jsonPath("$.listing.seller.authorId").value(target.sellerId().value()))
                .andExpect(jsonPath("$.listing.seller.verification").value("VERIFIED"))
                .andExpect(jsonPath("$.disclosure.fields[0].label").value("页码完整度"))
                .andExpect(jsonPath("$.disclosure.fields[0].displayValue").value("缺第 31 页"))
                .andExpect(jsonPath("$.disclosure.fields[0].photoPositions[0]").value(0))
                .andExpect(jsonPath("$.comments[0].id").value(comment.id().value()))
                .andExpect(jsonPath("$.comments[0].body").value("还在吗？"))
                .andExpect(jsonPath("$.comments[0].anonymous").value(true))
                .andExpect(jsonPath("$.comments[0].verification").value("VERIFIED"))
                .andExpect(jsonPath("$.comments[0].state").value("PUBLISHED"))
                .andExpect(jsonPath("$.commentsNextCursor").value("next-comment"))
                .andExpect(jsonPath("$.commentsHasMore").value(true));
    }

    @Test
    @DisplayName("GET 商品详情:应用服务报 404（跨校/不存在）原样下发 404")
    void listingDetailNotFound() throws Exception {
        PublicId missing = PublicId.random();
        when(reviewService.detail(any(), eq(missing)))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在: " + missing));

        reviewMvc.perform(get("/api/v2/admin/secondhand/listings/" + missing.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET 商品详情:留言分页尺寸越界 400（不把整表拉进内存）")
    void listingDetailRejectsBadLimit() throws Exception {
        reviewMvc.perform(get("/api/v2/admin/secondhand/listings/" + PublicId.random().value())
                        .param("limit", "101")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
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
                .andExpect(jsonPath("$.moderation.photoReview.defaults.enabled").value(true))
                .andExpect(jsonPath("$.moderation.photoReview.defaults.windowHours").value(24))
                .andExpect(jsonPath("$.moderation.photoReview.defaults.sampleLimit").value(100))
                .andExpect(jsonPath("$.moderation.photoReview.categoryOverrides").isEmpty())
                .andExpect(jsonPath("$.moderation.lowPriceReview.defaults.lowPriceEnabled").value(false))
                .andExpect(jsonPath("$.moderation.lowPriceReview.defaults.thresholdMinor").value(1000))
                .andExpect(jsonPath("$.moderation.lowPriceReview.defaults.fullSetPhrases").isEmpty())
                .andExpect(jsonPath("$.moderation.lowPriceReview.categoryOverrides").isEmpty())
                .andExpect(jsonPath("$.notificationTemplates").isEmpty())
                .andExpect(jsonPath("$.feePolicy.buyerServiceFeeBps").value(0))
                .andExpect(jsonPath("$.operational.sellerCountPolicy.includeFullyRefunded").value(false))
                .andExpect(jsonPath("$.operational.sellerCountPolicy.includeFreeGifts").value(true));
    }

    @Test
    void duplicatePhotoReviewRejectsInvalidWindowSampleAndRepeatedCategories() throws Exception {
        String validRule = "{\"enabled\":true,\"windowHours\":24,\"sampleLimit\":30}";
        String category = "{\"categoryCode\":\"BOOKS\",\"rule\":" + validRule + "}";
        List<String> invalidPolicies = List.of(
                "{\"defaults\":" + validRule.replace("\"windowHours\":24", "\"windowHours\":169")
                        + ",\"categoryOverrides\":[]}",
                "{\"defaults\":" + validRule.replace("\"sampleLimit\":30", "\"sampleLimit\":101")
                        + ",\"categoryOverrides\":[]}",
                "{\"defaults\":" + validRule + ",\"categoryOverrides\":[" + category + "," + category + "]}"
        );
        for (int index = 0; index < invalidPolicies.size(); index++) {
            String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                    .replace("\"moderation\":{\"reviewEnabled\":false}",
                            "\"moderation\":{\"reviewEnabled\":false,\"photoReview\":" + invalidPolicies.get(index) + "}");
            settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                            .header("Authorization", "Bearer admin-token")
                            .header("Idempotency-Key", "invalid-photo-review-" + index)
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        Mockito.verify(settingsService, Mockito.never()).save(anyLong(), any(), any(), Mockito.anyInt(), any());
    }

    @Test
    void sellerCountPreviewUsesAuthenticatedSchoolAndDoesNotSave() throws Exception {
        var proposed = new SecondhandGlobalSettings.SellerCountPolicy(true, false, false);
        when(sellerCountPreview.preview(TENANT, 2, proposed)).thenReturn(
                new SecondhandSellerCountPreviewService.Preview(2,
                        new com.feige.v2.commerce.port.SecondhandSellerSummaryRepository.SoldCountPreview(3, 2, 3)));

        settingsMvc.perform(get("/api/v2/admin/secondhand/settings/seller-count-preview")
                        .header("Authorization", "Bearer admin-token")
                        .param("expectedVersion", "2")
                        .param("includeFullyRefunded", "true")
                        .param("includePartiallyRefunded", "false")
                        .param("includeFreeGifts", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.currentCount").value(3))
                .andExpect(jsonPath("$.proposedCount").value(2))
                .andExpect(jsonPath("$.affectedOrders").value(3));
        verifyNoInteractions(settingsService);
    }

    @Test
    void sellerCountPolicyIsSavedAndReturned() throws Exception {
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"operational\":{", "\"operational\":{\"sellerCountPolicy\":{"
                        + "\"includeFullyRefunded\":true,\"includePartiallyRefunded\":false,"
                        + "\"includeFreeGifts\":false},");
        var expected = new SecondhandGlobalSettings.SellerCountPolicy(true, false, false);
        when(settingsService.save(eq(TENANT), any(), any(), eq(0), any())).thenAnswer(invocation -> {
            SecondhandGlobalSettings saved = invocation.getArgument(1);
            org.assertj.core.api.Assertions.assertThat(saved.operational().sellerCountPolicy()).isEqualTo(expected);
            return Optional.of(new SecondhandSettingsApplicationService.Saved(1, saved, PublicId.random(), T0));
        });

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-count-policy-0001")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operational.sellerCountPolicy.includeFullyRefunded").value(true))
                .andExpect(jsonPath("$.operational.sellerCountPolicy.includePartiallyRefunded").value(false))
                .andExpect(jsonPath("$.operational.sellerCountPolicy.includeFreeGifts").value(false));
    }

    @Test
    void saleReminderPolicyIsSavedAndReturned() throws Exception {
        var expected = new SecondhandGlobalSettings.SaleReminder(true, 14, 4, 2);
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"operational\":{", "\"operational\":{\"saleReminder\":{"
                        + "\"enabled\":true,\"firstAfterDays\":14,\"repeatEveryDays\":4,\"maxReminders\":2},");
        when(settingsService.save(eq(TENANT), any(), any(), eq(0), any())).thenAnswer(invocation -> {
            SecondhandGlobalSettings saved = invocation.getArgument(1);
            org.assertj.core.api.Assertions.assertThat(saved.operational().saleReminder()).isEqualTo(expected);
            return Optional.of(new SecondhandSettingsApplicationService.Saved(1, saved, PublicId.random(), T0));
        });
        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-sale-reminder-policy-0001")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operational.saleReminder.enabled").value(true))
                .andExpect(jsonPath("$.operational.saleReminder.firstAfterDays").value(14))
                .andExpect(jsonPath("$.operational.saleReminder.repeatEveryDays").value(4))
                .andExpect(jsonPath("$.operational.saleReminder.maxReminders").value(2));
    }

    @Test
    void oldSettingsRequestPreservesExistingOperationalPolicies() throws Exception {
        var defaults = SecondhandGlobalSettings.defaults();
        var ops = defaults.operational();
        var expected = new SecondhandGlobalSettings.SellerCountPolicy(true, false, false);
        var hide = SecondhandGlobalSettings.SaleExpiryAction.HIDE;
        var books = new SecondhandGlobalSettings.CategorySaleReminder("BOOKS",
                new SecondhandGlobalSettings.SaleReminderRule(true, 7, 3, 2, 4, hide));
        var reminder = new SecondhandGlobalSettings.SaleReminder(true, 14, 4, 2, 5, hide, List.of(books));
        var giftPolicy = new SecondhandGlobalSettings.FreeGiftPolicy(false, List.of("BOOKS"));
        var aliases = new SecondhandSearchAliases(true, List.of(
                new SecondhandSearchAliases.Rule("线代", SecondhandSearchAliases.Kind.TITLE, "线性代数", null)));
        var home = new SecondhandHomeDisplay(4, 12, 2, true);
        var quietHours = new com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours(true, "23:00", "07:00");
        var existing = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                new SecondhandGlobalSettings.OperationalSettings(ops.creditRewards(), ops.wantControls(),
                        ops.reviewSla(), ops.publishBounds(), expected, reminder, giftPolicy, 3, 15, true, true, aliases, home,
                        ops.priceDropNoticeEnabled(), ops.supportResponseHours(), ops.supportResolutionHours(), quietHours));
        when(settingsService.find(TENANT)).thenReturn(Optional.of(
                new SecondhandSettingsApplicationService.Saved(1, existing, PublicId.random(), T0)));
        when(settingsService.save(eq(TENANT), any(), any(), eq(1), any())).thenAnswer(invocation -> {
            SecondhandGlobalSettings saved = invocation.getArgument(1);
            org.assertj.core.api.Assertions.assertThat(saved.operational().sellerCountPolicy()).isEqualTo(expected);
            org.assertj.core.api.Assertions.assertThat(saved.operational().saleReminder()).isEqualTo(reminder);
            org.assertj.core.api.Assertions.assertThat(saved.operational().freeGiftPolicy()).isEqualTo(giftPolicy);
            org.assertj.core.api.Assertions.assertThat(saved.operational().buyerReservationLimit()).isEqualTo(3);
            org.assertj.core.api.Assertions.assertThat(saved.operational().buyerCancellationCooldownMinutes()).isEqualTo(15);
            org.assertj.core.api.Assertions.assertThat(saved.operational().exclusiveOffersEnabled()).isTrue();
            org.assertj.core.api.Assertions.assertThat(saved.operational().searchAliases()).isEqualTo(aliases);
            org.assertj.core.api.Assertions.assertThat(saved.operational().homeDisplay()).isEqualTo(home);
            org.assertj.core.api.Assertions.assertThat(saved.operational().marketingQuietHours()).isEqualTo(quietHours);
            return Optional.of(new SecondhandSettingsApplicationService.Saved(2, saved, PublicId.random(), T0));
        });
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"expectedVersion\":0", "\"expectedVersion\":1");
        String oldReminderBody = body.replace("\"operational\":{", "\"operational\":{\"saleReminder\":{"
                + "\"enabled\":true,\"firstAfterDays\":14,\"repeatEveryDays\":4,\"maxReminders\":2},");
        for (String request : List.of(body, oldReminderBody)) {
            settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                            .header("Authorization", "Bearer admin-token")
                            .header("Idempotency-Key", request.equals(body) ? "sh-count-policy-legacy-0001"
                                    : "sh-sale-reminder-legacy-0001")
                            .contentType("application/json").content(request))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.operational.sellerCountPolicy.includeFullyRefunded").value(true))
                    .andExpect(jsonPath("$.operational.saleReminder.expiryAction").value("HIDE"))
                    .andExpect(jsonPath("$.operational.saleReminder.graceDays").value(5))
                    .andExpect(jsonPath("$.operational.saleReminder.categories[0].category").value("BOOKS"))
                    .andExpect(jsonPath("$.operational.freeGiftPolicy.enabled").value(false))
                    .andExpect(jsonPath("$.operational.freeGiftPolicy.disabledCategories[0]").value("BOOKS"))
                    .andExpect(jsonPath("$.operational.buyerReservationLimit").value(3))
                    .andExpect(jsonPath("$.operational.buyerCancellationCooldownMinutes").value(15))
                    .andExpect(jsonPath("$.operational.exclusiveOffersEnabled").value(true))
                    .andExpect(jsonPath("$.operational.searchAliases.rules[0].alias").value("线代"))
                    .andExpect(jsonPath("$.operational.homeDisplay.sellerCap").value(2));
        }
    }

    @Test
    void rejectsHomeSellerCapAboveItsWindowBeforeSettingsAccess() throws Exception {
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"operational\":{", """
                        "operational":{"homeDisplay":{"featuredCount":4,"sellerWindow":2,"sellerCap":3,"fillFeatured":true},
                        """);

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-home-display-invalid-0001")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(settingsService);
    }

    @Test
    void savesNormalizedSearchAliasAndReturnsTheConfiguredDeadline() throws Exception {
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"operational\":{", """
                        "operational":{"searchAliases":{"enabled":true,"rules":[
                          {"alias":" ＡＢ ","kind":"TITLE","value":"教材","expiresAt":"2099-01-01T00:00:00Z"}
                        ]},
                        """);
        when(settingsService.save(eq(TENANT), any(), any(), eq(0), any())).thenAnswer(invocation -> {
            SecondhandGlobalSettings saved = invocation.getArgument(1);
            org.assertj.core.api.Assertions.assertThat(saved.operational().searchAliases().rules())
                    .containsExactly(new SecondhandSearchAliases.Rule("ab", SecondhandSearchAliases.Kind.TITLE,
                            "教材", Instant.parse("2099-01-01T00:00:00Z")));
            return Optional.of(new SecondhandSettingsApplicationService.Saved(1, saved, PublicId.random(), T0));
        });

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-search-alias-save-0001")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operational.searchAliases.enabled").value(true))
                .andExpect(jsonPath("$.operational.searchAliases.rules[0].alias").value("ab"))
                .andExpect(jsonPath("$.operational.searchAliases.rules[0].expiresAt").value("2099-01-01T00:00:00Z"));
    }

    @Test
    void rejectsDuplicateSearchAliasAfterNormalizationBeforeStorage() throws Exception {
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"operational\":{", """
                        "operational":{"searchAliases":{"enabled":true,"rules":[
                          {"alias":" ＡＢ ","kind":"TITLE","value":"教材"},
                          {"alias":"ab","kind":"CATEGORY","value":"BOOKS"}
                        ]},
                        """);

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-search-alias-invalid-0001")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(settingsService);
    }

    @Test
    void sellerCountPolicyRejectsNullOptionBeforeSettingsAccess() throws Exception {
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"operational\":{", "\"operational\":{\"sellerCountPolicy\":{"
                        + "\"includeFullyRefunded\":true,\"includePartiallyRefunded\":false,"
                        + "\"includeFreeGifts\":null},");
        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-count-policy-invalid-0001")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(settingsService);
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
                + "\"feePolicy\":{\"buyerServiceFeeBps\":500,\"sellerCommissionBps\":300,\"memberServiceFeeDiscountBps\":2000,\"memberCommissionDiscountBps\":1500,\"channelFeeRules\":[]},"
                + "\"operational\":{\"creditRewards\":{\"completedDelta\":2,\"arbitrationLossDelta\":-10,\"ruleVersion\":1},"
                + "\"wantControls\":{\"enabled\":true,\"unlimited\":true,\"dailyLimit\":null,\"cooldownSeconds\":0},"
                + "\"reviewSla\":{\"reviewSlaHours\":null},\"publishBounds\":{\"priceMinAmountMinor\":0,"
                + "\"priceMaxAmountMinor\":null,\"maxMedia\":9,\"maxWeightGrams\":1000000,"
                + "\"maxCommentCodePoints\":500,\"maxRatingChars\":500,\"maxOfferMessageChars\":200}},"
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

    @Test
    @DisplayName("PUT settings:渠道合同费率规则校验后按租户设置保存并回显")
    void channelFeeRulesArePersistedAndReturned() throws Exception {
        String rules = "[ {\"channel\":\"WECHAT\",\"enabled\":false,\"rateBps\":60,"
                + "\"fixedCostMinor\":3,\"feeBasis\":\"FINAL_BUYER_CHARGE\","
                + "\"buyerShareBps\":5000,\"sellerShareBps\":3000,\"platformShareBps\":2000,"
                + "\"minimumPlatformMarginMinor\":100} ]";
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"channelFeeRules\":[]}", "\"channelFeeRules\":" + rules + "}")
                .replace("\"expectedVersion\":0", "\"expectedVersion\":1");
        when(settingsService.save(eq(TENANT), any(), any(), eq(1), any())).thenAnswer(invocation -> {
            SecondhandGlobalSettings saved = invocation.getArgument(1);
            org.assertj.core.api.Assertions.assertThat(saved.feePolicy().channelFeeRules()).hasSize(1);
            org.assertj.core.api.Assertions.assertThat(
                    saved.feePolicy().channelFeeRules().getFirst().contract().rateBps()).isEqualTo(60);
            org.assertj.core.api.Assertions.assertThat(
                    saved.feePolicy().channelFeeRules().getFirst().buyerShareBps()).isEqualTo(5000);
            return Optional.of(new SecondhandSettingsApplicationService.Saved(2, saved, PublicId.random(), T0));
        });
        when(settingsService.find(TENANT)).thenAnswer(invocation -> Optional.of(
                new SecondhandSettingsApplicationService.Saved(2,
                        SecondhandGlobalSettings.defaults(), PublicId.random(), T0)));

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-channel-fee-0001")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feePolicy.channelFeeRules[0].channel").value("WECHAT"))
                .andExpect(jsonPath("$.feePolicy.channelFeeRules[0].rateBps").value(60))
                .andExpect(jsonPath("$.feePolicy.channelFeeRules[0].buyerShareBps").value(5000));
    }

    @Test
    @DisplayName("PUT settings：忽略旧客户端传入的信用奖励规则并固定为停用默认值")
    void legacyCreditRewardValuesAreIgnoredAndNotReturned() throws Exception {
        String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                .replace("\"expectedVersion\":0", "\"expectedVersion\":1")
                .replace("\"creditRewards\":{\"completedDelta\":2,\"arbitrationLossDelta\":-10,"
                                + "\"ruleVersion\":1}",
                        "\"creditRewards\":{\"completedDelta\":999,\"arbitrationLossDelta\":-999,"
                                + "\"ruleVersion\":88}");
        when(settingsService.save(eq(TENANT), any(), any(), eq(1), any())).thenAnswer(invocation -> {
            SecondhandGlobalSettings saved = invocation.getArgument(1);
            org.assertj.core.api.Assertions.assertThat(saved.operational().creditRewards())
                    .isEqualTo(SecondhandGlobalSettings.CreditRewards.defaults());
            return Optional.of(new SecondhandSettingsApplicationService.Saved(2, saved, PublicId.random(), T0));
        });
        when(settingsService.find(TENANT)).thenAnswer(invocation -> Optional.of(
                new SecondhandSettingsApplicationService.Saved(2,
                        SecondhandGlobalSettings.defaults(), PublicId.random(), T0)));

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-credit-compat-0001")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operational.creditRewards.completedDelta").value(2))
                .andExpect(jsonPath("$.operational.creditRewards.arbitrationLossDelta").value(-10))
                .andExpect(jsonPath("$.operational.creditRewards.ruleVersion").value(1));
    }

    @Test
    @DisplayName("PUT settings：所有数值/布尔键缺失或 null ⇒ 400，不得解释成 0/无限额度")
    void missingOrNullPrimitiveSettingsAreRejected() throws Exception {
        for (String literal : List.of(
                "\"freeListingQuota\":4", "\"freeUnlimited\":false", "\"membershipTriggerEnabled\":true",
                "\"quota\":20", "\"retentionDays\":90", "\"destroyEnabled\":true", "\"reviewEnabled\":false",
                "\"keepRecentN\":0", "\"overQuotaStrategy\":\"KEEP_ALL\"")) {
            String body = settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")
                    .replace(literal, literal.substring(0, literal.indexOf(':') + 1) + "null");
            settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                            .header("Authorization", "Bearer admin-token")
                            .header("Idempotency-Key", "sh-settings-null-0001")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        for (String field : List.of("freeListingQuota", "freeUnlimited", "membershipTriggerEnabled")) {
            String body = settingsBody("{}").replace("\"" + field + "\":" + switch (field) {
                case "freeListingQuota" -> "4";
                case "freeUnlimited" -> "false";
                default -> "true";
            }, "");
            settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                            .header("Authorization", "Bearer admin-token")
                            .header("Idempotency-Key", "sh-settings-missing-0001")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-wrong-type-0001")
                        .contentType("application/json")
                        .content(settingsBody("{}").replace("\"freeListingQuota\":4", "\"freeListingQuota\":\"4\"")))
                .andExpect(status().isBadRequest());
        Mockito.verifyNoInteractions(settingsService);
    }

    @Test
    @DisplayName("GET settings：已保存时只读一次仓储快照，版本和 policy.settings 不双读")
    void settingsViewUsesSingleSavedSnapshot() throws Exception {
        SecondhandGlobalSettings savedSettings = SecondhandGlobalSettings.defaults();
        when(settingsService.find(TENANT)).thenReturn(Optional.of(
                new SecondhandSettingsApplicationService.Saved(7, savedSettings, PublicId.random(), T0)));
        settingsMvc.perform(get("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(7));
        Mockito.verify(settingsService).find(TENANT);
        Mockito.verifyNoInteractions(policy);
    }

    @Test
    @DisplayName("毕业季额度超过 999：400 且写之前拒绝")
    void graduationQuotaAboveContractMaximumIsRejected() throws Exception {
        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-quota-1000")
                        .contentType("application/json")
                        .content(settingsBody("{}").replace("\"quota\":20", "\"quota\":1000")))
                .andExpect(status().isBadRequest());
        Mockito.verifyNoInteractions(settingsService);
    }

    // ------------------------------------------------------- 售后冻结天数（V173）

    @Test
    @DisplayName("GET payout-hold：从未配置 → 默认 1 天且 configured=false（运营能看出这是系统默认）")
    void payoutHoldDefaultsToOneDayAndIsMarkedUnconfigured() throws Exception {
        settingsMvc.perform(get("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.holdDays").value(1))
                .andExpect(jsonPath("$.configured").value(false));
    }

    @Test
    @DisplayName("PUT payout-hold：改成 3 天 → 生效并标 configured=true；31 天与过短理由都 400")
    void payoutHoldCanBeConfiguredWithReasonAndIsValidated() throws Exception {
        settingsMvc.perform(put("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-payout-hold-0001")
                        .contentType("application/json")
                        .content("{\"holdDays\":3,\"expectedVersion\":0,\"reason\":\"售后争议按下单后三天结案\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.holdDays").value(3))
                .andExpect(jsonPath("$.configured").value(true));

        // 读回来仍是 3 天：说明真的落到了配置里，不是只在响应里回显
        settingsMvc.perform(get("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.holdDays").value(3));

        settingsMvc.perform(put("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-payout-hold-0002")
                        .contentType("application/json")
                        .content("{\"holdDays\":31,\"expectedVersion\":1,\"reason\":\"想冻结一个月\"}"))
                .andExpect(status().isBadRequest());

        settingsMvc.perform(put("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-payout-hold-0003")
                        .contentType("application/json")
                        .content("{\"holdDays\":2,\"expectedVersion\":1,\"reason\":\"改\"}"))
                .andExpect(status().isBadRequest());

        // 缺 Idempotency-Key：写操作在参数校验前就被拦（契约 3），不是静默接受
        settingsMvc.perform(put("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"holdDays\":2,\"expectedVersion\":1,\"reason\":\"没带幂等键\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("独立二手设置：过期 expectedVersion 一律 409，不覆盖当前配置")
    void independentSettingsRejectStaleVersions() throws Exception {
        for (String path : List.of("payout-hold", "trade-timing", "trade-nodes")) {
            String body = switch (path) {
                case "payout-hold" -> "{\"holdDays\":2,\"expectedVersion\":99,\"reason\":\"过期版本不得覆盖\"}";
                case "trade-timing" -> "{\"offerTtlHours\":12,\"acceptedTtlHours\":2,\"expectedVersion\":99,\"reason\":\"过期版本不得覆盖\"}";
                default -> "{\"autoReleaseGraceDays\":2,\"evidenceHours\":24,\"giftClaimHours\":24,\"expectedVersion\":99,\"reason\":\"过期版本不得覆盖\"}";
            };
            settingsMvc.perform(put("/api/v2/admin/secondhand/" + path)
                            .header("Authorization", "Bearer admin-token")
                            .header("Idempotency-Key", "sh-stale-" + path)
                            .contentType("application/json").content(body))
                    .andExpect(status().isConflict());
        }
    }

    // ------------------------------------------------------------------ 360° 档案

    @Test
    @DisplayName("PUT settings：自定义保留 30 天 + 关闭销毁原样下传，不被覆盖成 90 天/true")
    void configurableImRetentionIsPassedThroughNotOverwritten() throws Exception {
        SecondhandGlobalSettings defaults = SecondhandGlobalSettings.defaults();
        SecondhandGlobalSettings custom = new SecondhandGlobalSettings(
                defaults.quota(), defaults.membership(), defaults.graduationSeason(),
                new SecondhandGlobalSettings.ImRetention(30, false), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy());
        when(settingsService.save(eq(TENANT), any(), any(), eq(0), any()))
                .thenReturn(Optional.of(new SecondhandSettingsApplicationService.Saved(
                        1, custom, PublicId.random(), T0)));
        when(policy.settings(TENANT)).thenReturn(custom);
        when(settingsService.find(TENANT)).thenReturn(Optional.of(
                new SecondhandSettingsApplicationService.Saved(1, custom, PublicId.random(), T0)));

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-custom-im-0001")
                        .contentType("application/json")
                        .content(settingsBody("{\"retentionDays\":30,\"destroyEnabled\":false}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imRetention.retentionDays").value(30))
                .andExpect(jsonPath("$.imRetention.destroyEnabled").value(false));

        ArgumentCaptor<SecondhandGlobalSettings> captured = ArgumentCaptor.forClass(SecondhandGlobalSettings.class);
        Mockito.verify(settingsService).save(eq(TENANT), captured.capture(), any(), eq(0), any());
        org.assertj.core.api.Assertions.assertThat(captured.getValue().imRetention().retentionDays()).isEqualTo(30);
        org.assertj.core.api.Assertions.assertThat(captured.getValue().imRetention().destroyEnabled()).isFalse();
    }

    @Test
    @DisplayName("PUT settings：保留天数为 0 ⇒ 400 且写之前就拒绝")
    void imRetentionOutOfRangeIsRefusedBeforeWrite() throws Exception {
        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-fixed-im-0001")
                        .contentType("application/json")
                        .content(settingsBody("{\"retentionDays\":0,\"destroyEnabled\":true}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 拒绝必须发生在写之前：先落库再报错就是把伪装的拒绝换成伪装的覆盖
        Mockito.verifyNoInteractions(settingsService);
    }

    @Test
    @DisplayName("PUT settings：90 天/自动销毁原样下传并回显")
    void compliantImRetentionIsPassedThroughAndEchoed() throws Exception {
        SecondhandGlobalSettings fixed = SecondhandGlobalSettings.defaults();
        when(settingsService.save(eq(TENANT), any(), any(), eq(0), any()))
                .thenReturn(Optional.of(new SecondhandSettingsApplicationService.Saved(
                        1, fixed, PublicId.random(), T0)));
        when(policy.settings(TENANT)).thenReturn(fixed);
        when(settingsService.find(TENANT)).thenReturn(Optional.of(
                new SecondhandSettingsApplicationService.Saved(1, fixed, PublicId.random(), T0)));

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-fixed-im-0002")
                        .contentType("application/json")
                        .content(settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imRetention.retentionDays").value(90))
                .andExpect(jsonPath("$.imRetention.destroyEnabled").value(true));

        ArgumentCaptor<SecondhandGlobalSettings> captured = ArgumentCaptor.forClass(SecondhandGlobalSettings.class);
        Mockito.verify(settingsService).save(eq(TENANT), captured.capture(), any(), eq(0), any());
        org.assertj.core.api.Assertions.assertThat(captured.getValue().imRetention().retentionDays()).isEqualTo(90);
        org.assertj.core.api.Assertions.assertThat(captured.getValue().imRetention().destroyEnabled()).isTrue();
    }

    @Test
    @DisplayName("PUT settings：未知模板键 ⇒ 400 且写之前就拒绝（否则保存成功但永远不生效）")
    void unknownNotificationTemplateKeyIsRefusedBeforeWrite() throws Exception {
        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-unknown-template-0001")
                        .contentType("application/json")
                        .content(settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}",
                                "[{\"templateKey\":\"secondhand.order.paid2\",\"title\":\"买家已付款\",\"body\":null}]")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        Mockito.verifyNoInteractions(settingsService);
    }

    @Test
    @DisplayName("PUT settings：真实模板键的覆盖原样下传并回显")
    void knownNotificationTemplateOverrideIsPassedThrough() throws Exception {
        SecondhandGlobalSettings defaults = SecondhandGlobalSettings.defaults();
        SecondhandGlobalSettings withTemplate = new SecondhandGlobalSettings(
                defaults.quota(), defaults.membership(), defaults.graduationSeason(), defaults.imRetention(),
                defaults.moderation(), defaults.expiryHandling(),
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of(
                        new SecondhandGlobalSettings.TemplateOverride(
                                "secondhand.order.paid", "买家已付款", "订单 {orderNo} 已付款，请尽快发货"))),
                defaults.feePolicy());
        when(settingsService.save(eq(TENANT), any(), any(), eq(0), any()))
                .thenReturn(Optional.of(new SecondhandSettingsApplicationService.Saved(
                        1, withTemplate, PublicId.random(), T0)));
        when(policy.settings(TENANT)).thenReturn(withTemplate);
        when(settingsService.find(TENANT)).thenReturn(Optional.of(
                new SecondhandSettingsApplicationService.Saved(1, withTemplate, PublicId.random(), T0)));

        settingsMvc.perform(put("/api/v2/admin/secondhand/settings")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-settings-known-template-0001")
                        .contentType("application/json")
                        .content(settingsBody("{\"retentionDays\":90,\"destroyEnabled\":true}",
                                "[{\"templateKey\":\"secondhand.order.paid\",\"title\":\"买家已付款\","
                                        + "\"body\":\"订单 {orderNo} 已付款，请尽快发货\"}]")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notificationTemplates[0].templateKey").value("secondhand.order.paid"))
                .andExpect(jsonPath("$.notificationTemplates[0].title").value("买家已付款"));

        ArgumentCaptor<SecondhandGlobalSettings> captured = ArgumentCaptor.forClass(SecondhandGlobalSettings.class);
        Mockito.verify(settingsService).save(eq(TENANT), captured.capture(), any(), eq(0), any());
        org.assertj.core.api.Assertions.assertThat(captured.getValue().notificationTemplates().overrides())
                .extracting(SecondhandGlobalSettings.TemplateOverride::templateKey)
                .containsExactly("secondhand.order.paid");
    }

    /** 管理端设置全量请求体，只有 imRetention 一格由用例给出（其余组保持默认口径）。 */
    private static String settingsBody(String imRetentionJson) {
        return settingsBody(imRetentionJson, "[]");
    }

    /** 同上，但可指定 notificationTemplates 数组原文，用来验证模板键闸门。 */
    private static String settingsBody(String imRetentionJson, String templatesJson) {
        return "{\"expectedVersion\":0,\"reason\":\"验证 IM 固定安全策略\",\"quota\":"
                + "{\"freeListingQuota\":4,\"freeUnlimited\":false,\"membershipTriggerEnabled\":true},"
                + "\"membership\":{\"plans\":[]},"
                + "\"graduationSeason\":{\"enabled\":false,\"quota\":20,\"unlimited\":false,"
                + "\"title\":\"毕业季\",\"announcement\":\"公告\"},"
                + "\"imRetention\":" + imRetentionJson + ","
                + "\"moderation\":{\"reviewEnabled\":false},"
                + "\"expiryHandling\":{\"overQuotaStrategy\":\"KEEP_ALL\",\"keepRecentN\":0},"
                + "\"feePolicy\":{\"buyerServiceFeeBps\":0,\"sellerCommissionBps\":0,"
                + "\"memberServiceFeeDiscountBps\":0,\"memberCommissionDiscountBps\":0,\"channelFeeRules\":[]},"
                + "\"operational\":{\"creditRewards\":{\"completedDelta\":2,\"arbitrationLossDelta\":-10,\"ruleVersion\":1},"
                + "\"wantControls\":{\"enabled\":true,\"unlimited\":true,\"dailyLimit\":null,\"cooldownSeconds\":0},"
                + "\"reviewSla\":{\"reviewSlaHours\":null},"
                + "\"publishBounds\":{\"priceMinAmountMinor\":0,\"priceMaxAmountMinor\":null,\"maxMedia\":9,"
                + "\"maxWeightGrams\":1000000,\"maxCommentCodePoints\":500,\"maxRatingChars\":500,\"maxOfferMessageChars\":200}},"
                + "\"notificationTemplates\":" + templatesJson + "}";
    }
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
        when(listings.listingStatsFor(eq(TENANT), any())).thenReturn(
                new SecondhandListingRepository.ListingStats(1, 1, 0, 0, 0));
        // 档案列表:第一页含 1 条在售
        when(listings.findPageBySeller(eq(TENANT), any(), any(), eq(5)))
                .thenReturn(new CursorPage<>(List.of(listing(SecondhandListing.State.ON_SALE)), null, false));

        SecondhandUserDirectoryPort directory = mock(SecondhandUserDirectoryPort.class);
        when(directory.findByUserId(eq(TENANT), eq(subject))).thenReturn(Optional.of(
                new SecondhandUserDirectoryPort.Identity(subject, "student", "13800138000")));
        SecondhandUserProfileApplicationService realProfiles =
                new SecondhandUserProfileApplicationService(listings, orders, audit, verifications,
                        time, V2Metrics.noop(), directory);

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
                .andExpect(jsonPath("$.credit").doesNotExist())
                .andExpect(jsonPath("$.recentListings").isNotEmpty());

        org.assertj.core.api.Assertions.assertThat(captured[0]).isNotNull();
        org.assertj.core.api.Assertions.assertThat(captured[0].subjectId()).isEqualTo(subject);
        org.assertj.core.api.Assertions.assertThat(captured[0].reason()).isEqualTo("投诉处置核查");
    }

    @Test
    @DisplayName("GET 档案：订单行透出最近仲裁案号（P3-26：裁决/执行在页面内唯一可发现的寻址键）")
    void profileOrderRowCarriesArbitrationCaseId() throws Exception {
        PublicId subject = PublicId.random();
        PublicId caseId = PublicId.random();
        PublicId messageId = PublicId.random();
        SecondhandProfileAccessAuditRepository audit = mock(SecondhandProfileAccessAuditRepository.class);
        StudentVerificationSnapshotPort verifications = (accountId, schoolId) ->
                new StudentVerificationSnapshotPort.Snapshot(
                        com.feige.v2.contracts.access.VerificationStatus.VERIFIED, schoolId, true);
        SecondhandOrderRepository orders = mock(SecondhandOrderRepository.class);
        when(orders.orderStatsFor(eq(TENANT), any())).thenReturn(
                new SecondhandOrderRepository.OrderStats(2, 0, 0, 0));
        when(listings.listingStatsFor(eq(TENANT), any())).thenReturn(
                new SecondhandListingRepository.ListingStats(0, 0, 0, 0, 0));
        when(listings.findPageBySeller(eq(TENANT), any(), any(), eq(5))).thenReturn(CursorPage.empty());
        // 第一行有争议（带案号），第二行是历史无争议单（案号为 null，交付层必须如实留空而不是造一个）。
        SecondhandAdminProfileReadPort profileRead = mock(SecondhandAdminProfileReadPort.class);
        when(profileRead.read(eq(TENANT), eq(subject))).thenReturn(new SecondhandAdminProfileReadPort.Snapshot(
                List.of(), List.of(
                        new SecondhandAdminProfileReadPort.Order(PublicId.random(), "SH-D1", "BUYER", "SHIPPED",
                                9_900L, T0, "三号楼自提", "SF", "SF-123", caseId.value()),
                        new SecondhandAdminProfileReadPort.Order(PublicId.random(), "SH-D2", "SELLER", "COMPLETED",
                                5_000L, T0, null, null, null, null)),
                List.of(),
                // 会话只带元数据：正文不在档案里（见端口注释），这里钉住"发得出去但不含 body"
                List.of(new SecondhandAdminProfileReadPort.Conversation(PublicId.random(), PublicId.random(),
                        List.of(new SecondhandAdminProfileReadPort.Message(messageId, T0, "READ", T0,
                                "AVAILABLE", true, null)))),
                List.of(), List.of()));
        SecondhandUserDirectoryPort directory = mock(SecondhandUserDirectoryPort.class);
        when(directory.findByUserId(eq(TENANT), eq(subject))).thenReturn(Optional.of(
                new SecondhandUserDirectoryPort.Identity(subject, "student", "13800138000")));
        SecondhandUserProfileApplicationService realProfiles =
                new SecondhandUserProfileApplicationService(listings, orders, audit, verifications,
                        time, V2Metrics.noop(), directory, profileRead);

        org.springframework.test.web.servlet.MockMvc profileMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandProfileController(realProfiles, adminAudit),
                V2AdminEndpointHarness.tenants());

        profileMvc.perform(get("/api/v2/admin/secondhand/users/" + subject.value() + "/profile")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "投诉处置核查"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders[0].orderNo").value("SH-D1"))
                .andExpect(jsonPath("$.orders[0].arbitrationCaseId").value(caseId.value()))
                .andExpect(jsonPath("$.orders[1].orderNo").value("SH-D2"))
                .andExpect(jsonPath("$.conversations[0].messages[0].id").value(messageId.value()))
                .andExpect(jsonPath("$.conversations[0].messages[0].attachmentPresent").value(true))
                .andExpect(jsonPath("$.conversations[0].messages[0].body").doesNotExist());

        Mockito.verify(profileRead).read(TENANT, subject);
    }

    @Test
    @DisplayName("P3-26：档案订单行的案号是原样透传——无争议时落 null，绝不替客户端编一个案号")
    void orderViewPassesArbitrationCaseIdThroughWithoutFabrication() {
        PublicId caseId = PublicId.random();
        SecondhandAdminProfileReadPort.Order withCase = new SecondhandAdminProfileReadPort.Order(
                PublicId.random(), "SH-1", "BUYER", "SHIPPED", 9_900L, T0, null, null, null, caseId.value());
        SecondhandAdminProfileReadPort.Order withoutCase = new SecondhandAdminProfileReadPort.Order(
                PublicId.random(), "SH-2", "SELLER", "COMPLETED", 5_000L, T0, null, null, null, null);

        org.assertj.core.api.Assertions
                .assertThat(V2AdminSecondhandProfileController.OrderView.of(withCase).arbitrationCaseId())
                .isEqualTo(caseId.value());
        org.assertj.core.api.Assertions
                .assertThat(V2AdminSecondhandProfileController.OrderView.of(withoutCase).arbitrationCaseId())
                .as("无争议时必须是 null（non_null 序列化下整键缺席），编造案号会把裁决打到错误的案子上")
                .isNull();
    }

    @Test
    @DisplayName("GET 手机号定位：仅接受本校精确匹配并写入访问审计")
    void lookupByPhoneIsTenantScopedAndAudited() throws Exception {
        PublicId subject = PublicId.random();
        SecondhandUserDirectoryPort directory = mock(SecondhandUserDirectoryPort.class);
        SecondhandProfileAccessAuditRepository accessAudit = mock(SecondhandProfileAccessAuditRepository.class);
        when(directory.findByExactPhone(TENANT, "13800138000"))
                .thenReturn(List.of(new SecondhandUserDirectoryPort.Identity(subject, "张三", "13800138000")));

        SecondhandUserProfileApplicationService realProfiles =
                new SecondhandUserProfileApplicationService(listings, mock(SecondhandOrderRepository.class),
                        accessAudit,
                        (accountId, schoolId) -> new StudentVerificationSnapshotPort.Snapshot(
                                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, schoolId, true),
                        time, V2Metrics.noop(), directory);
        org.springframework.test.web.servlet.MockMvc profileMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandProfileController(realProfiles, adminAudit),
                V2AdminEndpointHarness.tenants());

        profileMvc.perform(get("/api/v2/admin/secondhand/users/lookup")
                        .header("Authorization", "Bearer admin-token")
                        .param("phone", "13800138000")
                        .param("reason", "投诉处置核查"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(subject.value()))
                .andExpect(jsonPath("$.displayName").value("张三"))
                .andExpect(jsonPath("$.phone").value("13800138000"));

        profileMvc.perform(get("/api/v2/admin/secondhand/users/lookup")
                        .header("Authorization", "Bearer admin-token")
                        .param("phone", "13800138000")
                        .param("reason", "短"))
                .andExpect(status().isBadRequest());

        Mockito.verify(accessAudit).insert(any(SecondhandProfileAccessAuditRepository.AccessRecord.class));
        Mockito.verify(directory).findByExactPhone(TENANT, "13800138000");
    }

    /**
     * 售后冻结服务（V173）的内存实现：后台设置接口只读写"当前天数"，用真服务 + 两个内存仓储即可覆盖，
     * 不引数据库也不 mock 具体类（避免把"读不到就回默认"的 fail-closed 语义 mock 掉）。
     */
    @Test
    @DisplayName("GET trade-timing：从未配置 → 默认 24/2 小时且 configured=false（运营能看出这是系统默认）")
    void tradeTimingDefaultsAndIsMarkedUnconfigured() throws Exception {
        settingsMvc.perform(get("/api/v2/admin/secondhand/trade-timing")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offerTtlHours").value(24))
                .andExpect(jsonPath("$.acceptedTtlHours").value(2))
                .andExpect(jsonPath("$.configured").value(false));
    }

    @Test
    @DisplayName("PUT trade-timing：改成 48/6 小时 → 生效并标 configured=true；超上限与过短理由都 400")
    void tradeTimingCanBeConfiguredWithReasonAndIsValidated() throws Exception {
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-timing")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-timing-0001")
                        .contentType("application/json")
                        .content("{\"offerTtlHours\":48,\"acceptedTtlHours\":6,\"expectedVersion\":0,\"reason\":\"毕业季议价节奏放慢\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offerTtlHours").value(48))
                .andExpect(jsonPath("$.acceptedTtlHours").value(6))
                .andExpect(jsonPath("$.configured").value(true));

        // 读回来仍是 48/6：说明真的落到了配置里，不是只在响应里回显
        settingsMvc.perform(get("/api/v2/admin/secondhand/trade-timing")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offerTtlHours").value(48))
                .andExpect(jsonPath("$.acceptedTtlHours").value(6))
                .andExpect(jsonPath("$.configured").value(true));

        // 越界：还价有效期 73 小时、接受后 25 小时都必须是 400，不能静默截断
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-timing")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-timing-0002")
                        .contentType("application/json")
                        .content("{\"offerTtlHours\":73,\"acceptedTtlHours\":2,\"expectedVersion\":1,\"reason\":\"越界校验\"}"))
                .andExpect(status().isBadRequest());
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-timing")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-timing-0003")
                        .contentType("application/json")
                        .content("{\"offerTtlHours\":24,\"acceptedTtlHours\":25,\"expectedVersion\":1,\"reason\":\"越界校验\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET trade-nodes：从未配置 → 默认兜底 7 天 / 举证 48 小时且 configured=false")
    void tradeNodesDefaultsAndAreMarkedUnconfigured() throws Exception {
        settingsMvc.perform(get("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoReleaseGraceDays").value(7))
                .andExpect(jsonPath("$.evidenceHours").value(48))
                .andExpect(jsonPath("$.giftClaimHours").value(48))
                .andExpect(jsonPath("$.checkoutQuoteMinutes").value(10))
                .andExpect(jsonPath("$.configured").value(false));
    }

    @Test
    @DisplayName("PUT trade-nodes：改成 15 天 / 72 小时 → 生效并标 configured=true；越界与无幂等键都拒绝")
    void tradeNodesCanBeConfiguredWithReasonAndAreValidated() throws Exception {
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-0001")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":15,\"evidenceHours\":72,\"giftClaimHours\":36,\"checkoutQuoteMinutes\":25,\"expectedVersion\":0,\"reason\":\"结算故障兜底期延长\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoReleaseGraceDays").value(15))
                .andExpect(jsonPath("$.evidenceHours").value(72))
                .andExpect(jsonPath("$.giftClaimHours").value(36))
                .andExpect(jsonPath("$.checkoutQuoteMinutes").value(25))
                .andExpect(jsonPath("$.configured").value(true));

        settingsMvc.perform(get("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoReleaseGraceDays").value(15))
                .andExpect(jsonPath("$.evidenceHours").value(72))
                .andExpect(jsonPath("$.giftClaimHours").value(36))
                .andExpect(jsonPath("$.checkoutQuoteMinutes").value(25));

        // 越界：兜底 31 天、举证 169 小时都必须是 400，不能静默截断
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-0002")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":31,\"evidenceHours\":48,\"giftClaimHours\":48,\"expectedVersion\":1,\"reason\":\"越界校验\"}"))
                .andExpect(status().isBadRequest());
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-0003")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":7,\"evidenceHours\":169,\"giftClaimHours\":48,\"expectedVersion\":1,\"reason\":\"越界校验\"}"))
                .andExpect(status().isBadRequest());
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-0004")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":7,\"evidenceHours\":48,\"giftClaimHours\":169,\"expectedVersion\":1,\"reason\":\"越界校验\"}"))
                .andExpect(status().isBadRequest());

        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-invalid-quote")
                        .contentType("application/json")
                        .content("""
                                {"autoReleaseGraceDays":7,"evidenceHours":48,"giftClaimHours":48,
                                 "checkoutQuoteMinutes":61,"expectedVersion":1,"reason":"越界校验"}
                                """))
                .andExpect(status().isBadRequest());

        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-legacy-client")
                        .contentType("application/json")
                        .content("""
                                {"autoReleaseGraceDays":8,"evidenceHours":72,"giftClaimHours":36,
                                 "expectedVersion":1,"reason":"旧客户端更新"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoReleaseGraceDays").value(8))
                .andExpect(jsonPath("$.checkoutQuoteMinutes").value(25))
                .andExpect(jsonPath("$.revision").value(2));

        // 写操作必须带 Idempotency-Key（契约 3）
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":7,\"evidenceHours\":48,\"giftClaimHours\":48,\"expectedVersion\":1,\"reason\":\"无幂等键\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("历史匿名内容提醒策略可按学校读取及保存，要求理由、幂等键并使用乐观锁版本")
    void legacyAnonymousNoticePolicyIsTenantScopedAndVersioned() throws Exception {
        var defaults = com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy.DEFAULTS;
        when(legacyNoticePolicies.versioned(TENANT)).thenReturn(
                new SecondhandLegacyNoticePolicyService.Versioned(defaults, 0, false));
        when(legacyNoticePolicies.save(eq(TENANT), any(), any(), any(), eq(0L))).thenReturn(
                new SecondhandLegacyNoticePolicyService.Versioned(defaults, 1, true));

        settingsMvc.perform(get("/api/v2/admin/secondhand/legacy-anonymous-notice-policy")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reminderIntervalHours").value(168))
                .andExpect(jsonPath("$.maxReminderCount").value(3))
                .andExpect(jsonPath("$.configured").value(false))
                .andExpect(jsonPath("$.revision").value(0));

        settingsMvc.perform(put("/api/v2/admin/secondhand/legacy-anonymous-notice-policy")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-legacy-notice-0001")
                        .contentType("application/json")
                        .content("{\"enabled\":true,\"reminderIntervalHours\":72,\"maxReminderCount\":5,"
                                + "\"responseWindowDays\":45,\"overdueAction\":\"KEEP_PRIVATE\","
                                + "\"expectedVersion\":0,\"reason\":\"調整歷史匿名提醒週期\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.revision").value(1));
        Mockito.verify(legacyNoticePolicies).save(eq(TENANT), any(), any(), eq(T0), eq(0L));

        settingsMvc.perform(put("/api/v2/admin/secondhand/legacy-anonymous-notice-policy")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"enabled\":true,\"reminderIntervalHours\":72,\"maxReminderCount\":5,"
                                + "\"responseWindowDays\":45,\"overdueAction\":\"KEEP_PRIVATE\","
                                + "\"expectedVersion\":0,\"reason\":\"調整歷史匿名提醒週期\"}"))
                .andExpect(status().isBadRequest());
    }

    /** 交易节点时限的内存替身：与生产同一份服务代码，只把仓储换成 Map。 */
    private static com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService tradeNodes() {
        java.util.Map<Long, com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings> rows =
                new java.util.concurrent.ConcurrentHashMap<>();
        java.util.Map<Long, Long> versions = new java.util.concurrent.ConcurrentHashMap<>();
        com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository settingsRepo =
                new com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository() {
                    @Override
                    public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings> find(
                            long tenantId) {
                        return java.util.Optional.ofNullable(rows.get(tenantId));
                    }

                    @Override
                    public java.util.Optional<com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository.Snapshot>
                            findVersioned(long tenantId) {
                        return rows.containsKey(tenantId) ? java.util.Optional.of(
                                new com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository.Snapshot(
                                        rows.get(tenantId), versions.get(tenantId))) : java.util.Optional.empty();
                    }

                    @Override
                    public boolean saveVersioned(long tenantId,
                                     com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings settings,
                                     PublicId updatedBy, java.time.Instant at, long expectedVersion) {
                        if (versions.getOrDefault(tenantId, 0L) != expectedVersion) { return false; }
                        rows.put(tenantId, settings); versions.put(tenantId, expectedVersion + 1); return true;
                    }

                    @Override
                    public void save(long tenantId,
                                     com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings settings,
                                     PublicId updatedBy, java.time.Instant at) {
                        rows.put(tenantId, settings);
                    }
                };
        return new com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService(settingsRepo);
    }

    /** 议价时限的内存替身：与生产同一份服务代码，只把仓储换成 Map。 */
    private static com.feige.v2.commerce.application.SecondhandTradeTimingService tradeTimings() {
        java.util.Map<Long, com.feige.v2.commerce.domain.policy.SecondhandTradeTiming> rows =
                new java.util.concurrent.ConcurrentHashMap<>();
        java.util.Map<Long, Long> versions = new java.util.concurrent.ConcurrentHashMap<>();
        com.feige.v2.commerce.port.SecondhandTradeTimingRepository settingsRepo =
                new com.feige.v2.commerce.port.SecondhandTradeTimingRepository() {
                    @Override
                    public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandTradeTiming> find(
                            long tenantId) {
                        return java.util.Optional.ofNullable(rows.get(tenantId));
                    }

                    @Override
                    public java.util.Optional<com.feige.v2.commerce.port.SecondhandTradeTimingRepository.Snapshot>
                            findVersioned(long tenantId) {
                        return rows.containsKey(tenantId) ? java.util.Optional.of(
                                new com.feige.v2.commerce.port.SecondhandTradeTimingRepository.Snapshot(
                                        rows.get(tenantId), versions.get(tenantId))) : java.util.Optional.empty();
                    }

                    @Override
                    public boolean saveVersioned(long tenantId,
                                     com.feige.v2.commerce.domain.policy.SecondhandTradeTiming timing,
                                     PublicId updatedBy, java.time.Instant at, long expectedVersion) {
                        if (versions.getOrDefault(tenantId, 0L) != expectedVersion) { return false; }
                        rows.put(tenantId, timing); versions.put(tenantId, expectedVersion + 1); return true;
                    }

                    @Override
                    public void save(long tenantId,
                                     com.feige.v2.commerce.domain.policy.SecondhandTradeTiming timing,
                                     PublicId updatedBy, java.time.Instant at) {
                        rows.put(tenantId, timing);
                    }
                };
        return new com.feige.v2.commerce.application.SecondhandTradeTimingService(settingsRepo);
    }

    private static com.feige.v2.commerce.application.SecondhandPayoutHoldService payoutHolds() {
        java.util.Map<Long, com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings> rows =
                new java.util.concurrent.ConcurrentHashMap<>();
        java.util.Map<Long, Long> versions = new java.util.concurrent.ConcurrentHashMap<>();
        com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository settingsRepo =
                new com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository() {
                    @Override
                    public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings> find(
                            long tenantId) {
                        return java.util.Optional.ofNullable(rows.get(tenantId));
                    }

                    @Override
                    public java.util.Optional<com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository.Snapshot>
                            findVersioned(long tenantId) {
                        return rows.containsKey(tenantId) ? java.util.Optional.of(
                                new com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository.Snapshot(
                                        rows.get(tenantId), versions.get(tenantId))) : java.util.Optional.empty();
                    }

                    @Override
                    public boolean saveVersioned(long tenantId,
                                     com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings settings,
                                     PublicId updatedBy, java.time.Instant at, long expectedVersion) {
                        if (versions.getOrDefault(tenantId, 0L) != expectedVersion) { return false; }
                        rows.put(tenantId, settings); versions.put(tenantId, expectedVersion + 1); return true;
                    }

                    @Override
                    public void save(long tenantId,
                                     com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings settings,
                                     PublicId updatedBy, java.time.Instant at) {
                        rows.put(tenantId, settings);
                    }
                };
        com.feige.v2.commerce.port.SecondhandPayoutHoldRepository holds =
                new com.feige.v2.commerce.port.SecondhandPayoutHoldRepository() {
                    @Override
                    public void record(com.feige.v2.commerce.port.SecondhandPayoutHoldRepository.HoldRecord record) {
                    }

                    @Override
                    public com.feige.v2.kernel.money.Money heldFor(long tenantId, PublicId walletAccountId) {
                        return com.feige.v2.kernel.money.Money.ZERO_CNY;
                    }

                    @Override
                    public java.util.List<com.feige.v2.commerce.port.SecondhandPayoutHoldRepository.HoldRecord>
                            dueOrders(java.time.Instant now) {
                        return java.util.List.of();
                    }

                    @Override
                    public int releaseOne(long tenantId, PublicId orderId, java.time.Instant now) {
                        return 0;
                    }

                    @Override
                    public java.util.Optional<com.feige.v2.commerce.port.SecondhandPayoutHoldRepository.HoldRecord>
                            find(long tenantId, PublicId orderId) {
                        return java.util.Optional.empty();
                    }

                    @Override
                    public java.util.Map<PublicId, java.time.Instant> holdUntilOf(long tenantId,
                                                                                 java.util.Collection<PublicId> orderIds) {
                        return java.util.Map.of();
                    }
                };
        return new com.feige.v2.commerce.application.SecondhandPayoutHoldService(settingsRepo, holds,
                (tenantId, orderId) -> false);
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("排序请求体注解回归锁：@NotBlank 标在 List 上会 HV000030 恒 500（2026-11-27 staging 冒烟抓到的真实缺陷）")
    void listingOrderRequestAnnotationsAreValidatorCompatible() {
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var request = new com.feige.v2.web.rest.admin.V2AdminSecondhandReviewController.ListingOrderRequest(
                    java.util.List.of("01a108fc-b171-778c-9fef-0501af3c0081"), "理由充分，冒烟回归");
            // 旧写法（@NotBlank + List<String>）在这一行直接抛 UnexpectedTypeException(HV000030)；
            // 修复后（@NotEmpty）合法请求必须 0 违规、非法请求（空清单）必须恰好命中 NotEmpty。
            org.assertj.core.api.Assertions.assertThat(validator.validate(request)).isEmpty();

            var empty = new com.feige.v2.web.rest.admin.V2AdminSecondhandReviewController.ListingOrderRequest(
                    java.util.List.of(), "理由充分，冒烟回归");
            // 空清单触发 @NotEmpty + @Size(min=1) 两条违规——校验器正常工作即可，条数不钉死
            org.assertj.core.api.Assertions.assertThat(validator.validate(empty)).isNotEmpty();
        }
    }

}

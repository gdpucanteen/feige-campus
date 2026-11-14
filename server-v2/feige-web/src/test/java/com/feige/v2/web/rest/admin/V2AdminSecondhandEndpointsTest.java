package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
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
import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandAdminProfileReadPort;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SecondhandNotificationTemplatePort;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository;
import com.feige.v2.commerce.port.SecondhandUserDirectoryPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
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
    private final TimeProvider time = TimeProvider.fixed(T0);

    private org.springframework.test.web.servlet.MockMvc reviewMvc;
    private org.springframework.test.web.servlet.MockMvc settingsMvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(listings, reviewService, commentService, authors, adminAudit, policy, settingsService);
        // 作者快照桩:审核回执要过 AuthorSnapshotPublic.verification 出参闸。
        // 该格自 2026-10-12 起是**可选格**(契约 required 只剩 authorId),读不到时就整键缺席——
        // 不再像从前那样 fail-closed 成 500。这里始终桩一份 VERIFIED 快照,是为了固定住"有值"那半边。
        when(authors.findAuthor(any())).thenReturn(java.util.Optional.of(new AuthorSnapshot(
                PublicId.random(), "卖家甲", TENANT,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, false)));
        TenantApplicationService tenants = V2AdminEndpointHarness.tenants();
        reviewMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandReviewController(reviewService, commentService, authors, adminAudit), tenants);
        settingsMvc = V2AdminEndpointHarness.mvc(
                new V2AdminSecondhandSettingsController(policy, settingsService, payoutHolds(),
                        tradeTimings(), tradeNodes(), adminAudit, time), tenants);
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
        SecondhandListing target = listing(SecondhandListing.State.REMOVED);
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
                .andExpect(jsonPath("$.notificationTemplates").isEmpty())
                .andExpect(jsonPath("$.feePolicy.buyerServiceFeeBps").value(0));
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
                + "\"feePolicy\":{\"buyerServiceFeeBps\":500,\"sellerCommissionBps\":300,\"memberServiceFeeDiscountBps\":2000,\"memberCommissionDiscountBps\":1500},"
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
                        .content("{\"holdDays\":3,\"reason\":\"售后争议按下单后三天结案\"}"))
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
                        .content("{\"holdDays\":31,\"reason\":\"想冻结一个月\"}"))
                .andExpect(status().isBadRequest());

        settingsMvc.perform(put("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-payout-hold-0003")
                        .contentType("application/json")
                        .content("{\"holdDays\":2,\"reason\":\"改\"}"))
                .andExpect(status().isBadRequest());

        // 缺 Idempotency-Key：写操作在参数校验前就被拦（契约 3），不是静默接受
        settingsMvc.perform(put("/api/v2/admin/secondhand/payout-hold")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"holdDays\":2,\"reason\":\"没带幂等键\"}"))
                .andExpect(status().isBadRequest());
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
                + "\"memberServiceFeeDiscountBps\":0,\"memberCommissionDiscountBps\":0},"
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
        SecondhandCreditRepository credits = mock(SecondhandCreditRepository.class);
        when(credits.find(eq(TENANT), any())).thenReturn(java.util.Optional.empty());
        when(credits.countEvents(eq(TENANT), any())).thenReturn(2L);
        when(listings.listingStatsFor(eq(TENANT), any())).thenReturn(
                new SecondhandListingRepository.ListingStats(1, 1, 0, 0, 0));
        // 档案列表:第一页含 1 条在售
        when(listings.findPageBySeller(eq(TENANT), any(), any(), eq(5)))
                .thenReturn(new CursorPage<>(List.of(listing(SecondhandListing.State.ON_SALE)), null, false));

        SecondhandUserDirectoryPort directory = mock(SecondhandUserDirectoryPort.class);
        when(directory.findByUserId(eq(TENANT), eq(subject))).thenReturn(Optional.of(
                new SecondhandUserDirectoryPort.Identity(subject, "student", "13800138000")));
        SecondhandUserProfileApplicationService realProfiles =
                new SecondhandUserProfileApplicationService(listings, orders, credits, audit, verifications,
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
                .andExpect(jsonPath("$.credit.sufficientData").value(true))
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
        SecondhandCreditRepository credits = mock(SecondhandCreditRepository.class);
        when(credits.find(eq(TENANT), any())).thenReturn(Optional.empty());
        when(credits.countEvents(eq(TENANT), any())).thenReturn(0L);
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
                new SecondhandUserProfileApplicationService(listings, orders, credits, audit, verifications,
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
                        mock(SecondhandCreditRepository.class), accessAudit,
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
                        .content("{\"offerTtlHours\":48,\"acceptedTtlHours\":6,\"reason\":\"毕业季议价节奏放慢\"}"))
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
                        .content("{\"offerTtlHours\":73,\"acceptedTtlHours\":2,\"reason\":\"越界校验\"}"))
                .andExpect(status().isBadRequest());
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-timing")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-timing-0003")
                        .contentType("application/json")
                        .content("{\"offerTtlHours\":24,\"acceptedTtlHours\":25,\"reason\":\"越界校验\"}"))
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
                .andExpect(jsonPath("$.configured").value(false));
    }

    @Test
    @DisplayName("PUT trade-nodes：改成 15 天 / 72 小时 → 生效并标 configured=true；越界与无幂等键都拒绝")
    void tradeNodesCanBeConfiguredWithReasonAndAreValidated() throws Exception {
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-0001")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":15,\"evidenceHours\":72,\"reason\":\"结算故障兜底期延长\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoReleaseGraceDays").value(15))
                .andExpect(jsonPath("$.evidenceHours").value(72))
                .andExpect(jsonPath("$.configured").value(true));

        settingsMvc.perform(get("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoReleaseGraceDays").value(15))
                .andExpect(jsonPath("$.evidenceHours").value(72));

        // 越界：兜底 31 天、举证 169 小时都必须是 400，不能静默截断
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-0002")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":31,\"evidenceHours\":48,\"reason\":\"越界校验\"}"))
                .andExpect(status().isBadRequest());
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "sh-trade-nodes-0003")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":7,\"evidenceHours\":169,\"reason\":\"越界校验\"}"))
                .andExpect(status().isBadRequest());

        // 写操作必须带 Idempotency-Key（契约 3）
        settingsMvc.perform(put("/api/v2/admin/secondhand/trade-nodes")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"autoReleaseGraceDays\":7,\"evidenceHours\":48,\"reason\":\"无幂等键\"}"))
                .andExpect(status().isBadRequest());
    }

    /** 交易节点时限的内存替身：与生产同一份服务代码，只把仓储换成 Map。 */
    private static com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService tradeNodes() {
        java.util.Map<Long, com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings> rows =
                new java.util.concurrent.ConcurrentHashMap<>();
        com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository settingsRepo =
                new com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository() {
                    @Override
                    public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings> find(
                            long tenantId) {
                        return java.util.Optional.ofNullable(rows.get(tenantId));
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
        com.feige.v2.commerce.port.SecondhandTradeTimingRepository settingsRepo =
                new com.feige.v2.commerce.port.SecondhandTradeTimingRepository() {
                    @Override
                    public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandTradeTiming> find(
                            long tenantId) {
                        return java.util.Optional.ofNullable(rows.get(tenantId));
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
        com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository settingsRepo =
                new com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository() {
                    @Override
                    public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings> find(
                            long tenantId) {
                        return java.util.Optional.ofNullable(rows.get(tenantId));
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

}

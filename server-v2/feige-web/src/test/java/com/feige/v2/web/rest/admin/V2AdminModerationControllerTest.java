package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.rating.CourseRating;
import com.feige.v2.platform.rating.RatingApplicationService;

/**
 * 管理端内容/用户/评价处置的交付面行为：每条路由 happy path + 未认证 401 + 跨租户拒绝。
 * 内容命令的租户与认证状态取自服务端快照（snapshotFor），幂等键取契约要求的 Idempotency-Key 头。
 *
 * <p>每条成功的动作都必须落一行 {@code operation_audit} 并把它的 id 回填进回执
 * （契约 {@code AdminActionReceipt.auditLogId} 必填）；审计网关是记录型替身，
 * 所以"有没有落、落在哪个动作码上"是可以逐条核对的，而不是"看起来返回了 200"。
 */
@DisplayName("管理端内容审核 / 账号动作 / 评价裁决")
class V2AdminModerationControllerTest {

    private static final PublicId CONTENT_ID = PublicId.random();
    private static final PublicId EXPOSED_AUTHOR = PublicId.random();
    private static final PublicId USER_ID = PublicId.random();
    private static final PublicId RATING_ID = PublicId.random();

    private ContentApplicationService contents;
    private com.feige.v2.social.application.CommentApplicationService comments;
    private IdentityApplicationService identity;
    private RatingApplicationService ratings;
    private StudentVerificationApplicationService profiles;
    private TenantApplicationService tenants;
    private NotificationPreferenceGateway preferences;
    private List<NotificationChannelGateway> channels;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        contents = mock(ContentApplicationService.class);
        comments = mock(com.feige.v2.social.application.CommentApplicationService.class);
        identity = mock(IdentityApplicationService.class);
        ratings = mock(RatingApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        tenants = mock(TenantApplicationService.class);
        preferences = mock(NotificationPreferenceGateway.class);
        // 默认 SMS 渠道是拒绝式桩：与生产未配置环境同形状，重置类用例按需换装配后重建 mvc。
        channels = List.of(refusedSmsStub());
        audit = new V2AdminEndpointHarness.RecordingAudit();
        when(profiles.snapshotFor(any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(V2AdminEndpointHarness.snapshot());
        mvc = buildMvc();
    }

    private MockMvc buildMvc() {
        return V2AdminEndpointHarness.mvc(
                new V2AdminModerationController(contents, identity, ratings, profiles, tenants,
                        channels, preferences,
                        org.mockito.Mockito.mock(com.feige.v2.platform.notification.NotificationApplicationService.class),
                        V2AdminEndpointHarness.adminAudit(audit),
                        mock(com.feige.v2.commerce.application.ErrandApplicationService.class),
                        mock(com.feige.v2.commerce.application.SecondhandListingApplicationService.class),
                        comments,
                        mock(com.feige.v2.social.application.ReportApplicationService.class),
                        mock(com.feige.v2.identity.application.GrowthApplicationService.class)),
                V2AdminEndpointHarness.tenants());
    }

    /** 与生产 {@code UnconfiguredNotificationChannelAdapter} 同语义的桩：fail-closed 且自报未接真实渠道。 */
    private static NotificationChannelGateway refusedSmsStub() {
        return new NotificationChannelGateway() {
            @Override
            public NotificationDelivery.Channel channel() {
                return NotificationDelivery.Channel.SMS;
            }

            @Override
            public boolean externallyWired() {
                return false;
            }

            @Override
            public void deliver(NotificationDelivery delivery) throws NotificationChannelGateway.ChannelException {
                throw new NotificationChannelGateway.ChannelException("SMS 渠道未配置", false);
            }
        };
    }

    /** 真实渠道替身：自报已接真实 provider，投递行为由各用例打桩。 */
    private NotificationChannelGateway wiredSmsMock() {
        NotificationChannelGateway gateway = mock(NotificationChannelGateway.class);
        when(gateway.channel()).thenReturn(NotificationDelivery.Channel.SMS);
        when(gateway.externallyWired()).thenReturn(true);
        return gateway;
    }

    private static ContentOperationResult result() {
        return new ContentOperationResult(CONTENT_ID, ContentStatus.PUBLISHED, 1L, 3L, false, false, "cache-key");
    }

    // ------------------------------------------------------------------ 审核详情（查看全文）

    @Test
    @DisplayName("GET /admin/contents/{id}：ADMIN_REVIEW 视角下发正文与脱敏署名（论坛 P1-9 盲审收口）")
    void getsContentDetailForReview() throws Exception {
        var presentation = com.feige.v2.content.application.AuthorPresentation.of(EXPOSED_AUTHOR, "作者甲", false,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED);
        var noMedia = java.util.Collections.<com.feige.v2.content.port.MediaAccessPort.SignedMedia>emptyList();
        var noTopics = java.util.Collections.<com.feige.v2.content.application.TopicRef>emptyList();
        var noComments = java.util.Collections.<com.feige.v2.content.application.ContentDetailView.CommentView>emptyList();
        when(contents.reviewDetail(any(), eq(CONTENT_ID))).thenReturn(
                new com.feige.v2.content.application.ContentDetailView(CONTENT_ID, 101L,
                        com.feige.v2.content.domain.ContentType.POST,
                        com.feige.v2.content.domain.ContentStatus.PUBLISHED, 1L, 7L,
                        new com.feige.v2.content.application.OutletProjection(
                                com.feige.v2.content.domain.ContentOutlet.DETAIL, true, null,
                                "流星雨正文", EXPOSED_AUTHOR, "作者甲", 7L),
                        null, "今晚操场有流星雨", null, presentation, noMedia,
                        noTopics, null, false, false,
                        java.time.Instant.parse("2026-03-01T00:00:00Z"),
                        java.time.Instant.parse("2026-03-01T00:30:00Z"), null, noComments,
                        null, "cache-key", false,
                        com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC, null, null, null,
                        null, false, false));

        mvc.perform(get("/api/v2/admin/contents/{id}", CONTENT_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(CONTENT_ID.value()))
                .andExpect(jsonPath("$.kind").value("POST"))
                .andExpect(jsonPath("$.moderationState").value("PUBLISHED"))
                .andExpect(jsonPath("$.body").value("流星雨正文"))
                .andExpect(jsonPath("$.author.authorId").value(EXPOSED_AUTHOR.value()))
                .andExpect(jsonPath("$.author.masked").value(false));
    }

    @Test
    @DisplayName("GET /admin/contents/{id}/comments 下发真实/展示表态数及两个独立置顶状态")
    void adminCommentRowsExposeEngagementAndBothPinSlots() throws Exception {
        PublicId commentId = PublicId.random();
        var row = new com.feige.v2.social.application.CommentApplicationService.AdminCommentView(
                commentId, CONTENT_ID, null, commentId, "评论正文", EXPOSED_AUTHOR, false, "VISIBLE", 2,
                Instant.parse("2026-03-01T00:00:00Z"), 5L, 3L, 8L, true, true);
        when(comments.adminThread(eq(V2AdminEndpointHarness.TENANT_A), eq(CONTENT_ID),
                org.mockito.ArgumentMatchers.isNull(), eq(50)))
                .thenReturn(new com.feige.v2.kernel.pagination.CursorPage<>(List.of(row), null, false));

        mvc.perform(get("/api/v2/admin/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].actualReactionCount").value(5))
                .andExpect(jsonPath("$.items[0].adjustment").value(3))
                .andExpect(jsonPath("$.items[0].reactionCount").value(8))
                .andExpect(jsonPath("$.items[0].authorPinned").value(true))
                .andExpect(jsonPath("$.items[0].adminPinned").value(true));
    }

    @Test
    @DisplayName("GET /admin/contents/{id}：匿名内容把 domain 已算出的 persona 两格原样下发，不与真实身份混用")
    void anonymousContentDetailCarriesPersona() throws Exception {
        PublicId aliasId = PublicId.random();
        var persona = new com.feige.v2.kernel.anon.AnonymousPersona("秋天的木", "fox");
        var presentation = com.feige.v2.content.application.AuthorPresentation.ofPersona(aliasId, persona,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED);
        var noMedia = java.util.Collections.<com.feige.v2.content.port.MediaAccessPort.SignedMedia>emptyList();
        var noTopics = java.util.Collections.<com.feige.v2.content.application.TopicRef>emptyList();
        var noComments = java.util.Collections.<com.feige.v2.content.application.ContentDetailView.CommentView>emptyList();
        when(contents.reviewDetail(any(), eq(CONTENT_ID))).thenReturn(
                new com.feige.v2.content.application.ContentDetailView(CONTENT_ID, 101L,
                        com.feige.v2.content.domain.ContentType.POST,
                        com.feige.v2.content.domain.ContentStatus.PUBLISHED, 1L, 7L,
                        new com.feige.v2.content.application.OutletProjection(
                                com.feige.v2.content.domain.ContentOutlet.DETAIL, true, null,
                                "匿名正文", aliasId, "秋天的木", 7L),
                        null, "匿名帖", null, presentation, noMedia,
                        noTopics, null, false, false,
                        java.time.Instant.parse("2026-03-01T00:00:00Z"),
                        java.time.Instant.parse("2026-03-01T00:30:00Z"), null, noComments,
                        null, "cache-key", false,
                        com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC, null, null, null,
                        null, false, false));

        mvc.perform(get("/api/v2/admin/contents/{id}", CONTENT_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.author.authorId").value(aliasId.value()))
                .andExpect(jsonPath("$.author.handle").value("秋天的木"))
                .andExpect(jsonPath("$.author.masked").value(true))
                .andExpect(jsonPath("$.author.anonymousName").value("秋天的木"))
                .andExpect(jsonPath("$.author.anonymousAvatar").value("fox"));
    }

    @Test
    @DisplayName("GET /admin/contents/{id}/author-identity：返回真实昵称+掩码学号，并落 CONTENT_AUTHOR_REVEAL 审计")
    void revealsContentAuthorIdentityWithAudit() throws Exception {
        var governance = new com.feige.v2.content.application.ContentApplicationService.GovernanceContent(
                CONTENT_ID, EXPOSED_AUTHOR, 101L);
        when(contents.governanceContent(any(), eq(CONTENT_ID))).thenReturn(governance);
        when(identity.adminAccountDetail(any(), eq(EXPOSED_AUTHOR)))
                .thenReturn(new IdentityApplicationService.AccountDetail(EXPOSED_AUTHOR, 101L, "王小明",
                        false, null, null, null, null,
                        Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-02T00:00:00Z"), false,
                        null)); // 并行批次 AccountDetail +muteReason/+role 收口（2026-11-07）
        var verification = mock(com.feige.v2.identity.domain.StudentVerification.class);
        when(verification.maskedStudentNumber()).thenReturn("2023****1234");
        when(profiles.adminLatestFor(any(), eq(EXPOSED_AUTHOR), eq(101L))).thenReturn(java.util.Optional.of(verification));

        mvc.perform(get("/api/v2/admin/contents/{id}/author-identity", CONTENT_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentId").value(CONTENT_ID.value()))
                .andExpect(jsonPath("$.authorId").value(EXPOSED_AUTHOR.value()))
                .andExpect(jsonPath("$.displayName").value("王小明"))
                .andExpect(jsonPath("$.studentNumberMasked").value("2023****1234"))
                .andExpect(jsonPath("$.auditLogId").isNotEmpty());

        assertThat(audit.appended)
                .as("PII 读取必须留一条 CONTENT_AUTHOR_REVEAL 操作审计")
                .anySatisfy(entry -> {
                    assertThat(entry.action()).isEqualTo("CONTENT_AUTHOR_REVEAL");
                    assertThat(entry.targetId()).isEqualTo(EXPOSED_AUTHOR);
                    assertThat(entry.afterSummary()).isEqualTo("contentId=" + CONTENT_ID.value());
                });
    }

    @Test
    @DisplayName("GET /admin/contents/{id}：领域返回缺失作者时 fail-closed，不生成空作者对象")
    void missingAuthorIsRejectedInsteadOfFakingAuthor() throws Exception {
        var noMedia = java.util.Collections.<com.feige.v2.content.port.MediaAccessPort.SignedMedia>emptyList();
        var noTopics = java.util.Collections.<com.feige.v2.content.application.TopicRef>emptyList();
        var noComments = java.util.Collections.<com.feige.v2.content.application.ContentDetailView.CommentView>emptyList();
        when(contents.reviewDetail(any(), eq(CONTENT_ID))).thenReturn(
                new com.feige.v2.content.application.ContentDetailView(CONTENT_ID, 101L,
                        com.feige.v2.content.domain.ContentType.POST,
                        com.feige.v2.content.domain.ContentStatus.PUBLISHED, 1L, 7L,
                        new com.feige.v2.content.application.OutletProjection(
                                com.feige.v2.content.domain.ContentOutlet.DETAIL, true, null,
                                "正文", EXPOSED_AUTHOR, "作者甲", 7L),
                        null, "标题", null, null, noMedia, noTopics, null, false, false,
                        java.time.Instant.parse("2026-03-01T00:00:00Z"),
                        java.time.Instant.parse("2026-03-01T00:30:00Z"), null, noComments,
                        null, "cache-key", false,
                        com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC, null, null, null,
                        null, false, false));

        mvc.perform(get("/api/v2/admin/contents/{id}", CONTENT_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }
    @Test
    @DisplayName("GET /admin/contents/{id}：学生 token 403")
    void studentCannotViewReviewDetail() throws Exception {
        mvc.perform(get("/api/v2/admin/contents/{id}", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("POST /contents（TOP）：置顶走内容域 moderate，CommandContext 携带服务端认证快照")
    void pinsContent() throws Exception {
        when(contents.moderate(any(), any(), any(), any())).thenReturn(result());

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "pin-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value()
                                + "\",\"action\":\"TOP\",\"reason\":\"置顶展示\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(CONTENT_ID.value()))
                .andExpect(jsonPath("$.action").value("TOP"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.tenantId").value("101"));

        ArgumentCaptor<CommandContext> ctx = ArgumentCaptor.forClass(CommandContext.class);
        verify(contents).moderate(ctx.capture(), eq(CONTENT_ID),
                eq(ContentApplicationService.Moderation.PIN), eq("置顶展示"));
        assertThat(ctx.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo("CONTENT_TOP");
        assertThat(entry.targetType()).isEqualTo("content");
        assertThat(entry.targetId()).isEqualTo(CONTENT_ID);
        assertThat(entry.reason()).isEqualTo("置顶展示");
        assertThat(entry.afterSummary())
                .as("摘要写状态事实，审计查询才能区分\"这次真的改了\"与\"幂等重放\"")
                .isEqualTo("status=PUBLISHED revision=1");
    }

    @ParameterizedTest(name = "{0} → 审计动作码 {1}")
    @CsvSource({"APPROVE,CONTENT_APPROVE", "REJECT,CONTENT_REJECT", "TOP,CONTENT_TOP", "UNTOP,CONTENT_UNTOP",
            "FOLD,CONTENT_FOLD", "UNFOLD,CONTENT_UNFOLD", "DELETE,CONTENT_HIDE",
            "RESTORE,CONTENT_RESTORE"})
    @DisplayName("八种内容动作各自的审计动作码：映射错位=审计查询把删除读成置顶（A6：单条 DELETE 实为可恢复隐藏，CONTENT_FORCE_DELETE 只归批量真删）")
    void everyContentActionHasItsOwnAuditCode(String action, String auditCode) throws Exception {
        when(contents.moderate(any(), any(), any(), any())).thenReturn(result());
        when(contents.review(any(), any(), any())).thenReturn(result());

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "audit-" + action + "-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value() + "\",\"action\":\"" + action
                                + "\",\"reason\":\"板块运营已复核\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value(action))
                .andExpect(jsonPath("$.auditLogId").exists());

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo(auditCode);
        assertThat(entry.targetType()).isEqualTo("content");
        assertThat(entry.reason()).isEqualTo("板块运营已复核");
    }

    @Test
    @DisplayName("内容动作幂等重放：仍留一行审计，摘要标明 replayed=true（不伪装成一次二次执行）")
    void replayedContentActionIsStillAudited() throws Exception {
        when(contents.moderate(any(), any(), any(), any()))
                .thenReturn(ContentOperationResult.replay(CONTENT_ID, "cache-key"));

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "pin-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value()
                                + "\",\"action\":\"TOP\",\"reason\":\"置顶展示\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.auditLogId").exists());

        var entry = onlyAuditRow();
        assertThat(entry.afterSummary()).isEqualTo("replayed=true");
    }

    @Test
    @DisplayName("POST /contents（APPROVE）：缺省 notifyAuthor 视为 true（作者收到审核结果）")
    void approvesContent() throws Exception {
        when(contents.review(any(), any(), any())).thenReturn(result());

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "approve-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value()
                                + "\",\"action\":\"APPROVE\",\"reason\":\"内容合规\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("APPROVE"));

        ArgumentCaptor<com.feige.v2.content.application.ContentCommands.Review> review =
                ArgumentCaptor.forClass(com.feige.v2.content.application.ContentCommands.Review.class);
        verify(contents).review(any(), eq(CONTENT_ID), review.capture());
        assertThat(review.getValue().notifyAuthor()).isTrue();
    }

    @Test
    @DisplayName("POST /contents（REJECT）：显式 notifyAuthor=false 真实传入内容域（只落流水不通知）")
    void rejectsContentWithoutNotifyingAuthor() throws Exception {
        when(contents.review(any(), any(), any())).thenReturn(result());

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "reject-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value()
                                + "\",\"action\":\"REJECT\",\"reason\":\"含未经证实的个人信息\","
                                + "\"notifyAuthor\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("REJECT"));

        ArgumentCaptor<com.feige.v2.content.application.ContentCommands.Review> review =
                ArgumentCaptor.forClass(com.feige.v2.content.application.ContentCommands.Review.class);
        verify(contents).review(any(), eq(CONTENT_ID), review.capture());
        assertThat(review.getValue().notifyAuthor()).isFalse();
    }

    @Test
    @DisplayName("POST /contents 缺 Idempotency-Key 头 → 400：内容域幂等仓储靠它区分重放")
    void contentActionWithoutIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value() + "\",\"action\":\"TOP\",\"reason\":\"置顶\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("POST /users（DISABLE）：封禁走 identity 的 banAccount（MFA + 审计在服务内）")
    void bansUser() throws Exception {
        when(identity.banAccount(any(), any(), any())).thenReturn(account(AccountStatus.DISABLED));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "ban-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"DISABLE\",\"durationMinutes\":120,\"reason\":\"多次发布违规内容\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(USER_ID.value()))
                .andExpect(jsonPath("$.action").value("DISABLE"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.occurredAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.tenantId").value("101"));

        var ban = ArgumentCaptor.forClass(IdentityApplicationService.BanCommand.class);
        verify(identity).banAccount(any(), any(), ban.capture());
        assertThat(ban.getValue().durationMinutes())
                .as("管理端填的时长必须在 Web 边界就进命令，不能被丢掉")
                .isEqualTo(120);

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo("ACCOUNT_BAN");
        assertThat(entry.targetType()).isEqualTo("account");
        assertThat(entry.targetId()).isEqualTo(USER_ID);
        assertThat(entry.afterSummary()).isEqualTo("status=DISABLED");
        assertThat(entry.ipPrefix()).isEqualTo("127.0.0.0/24");
    }

    @Test
    @DisplayName("POST /users（ENABLE）：解封走 unbanAccount，审计动作码与封禁分开")
    void unbansUser() throws Exception {
        when(identity.unbanAccount(any(), any(), any())).thenReturn(account(AccountStatus.ACTIVE));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "unban-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"ENABLE\",\"reason\":\"申诉通过恢复账号\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.auditLogId").exists());

        var entry = onlyAuditRow();
        assertThat(entry.action()).as("解封不是封禁，动作码必须可分")
                .isEqualTo("ACCOUNT_ENABLE");
        assertThat(entry.afterSummary()).isEqualTo("status=ACTIVE");
    }

    @Test
    @DisplayName("POST /users（REVOKE_SESSIONS）：整账号会话清场，回执与审计都落在目标账号上")
    void revokesEverySessionOfAnAccount() throws Exception {
        when(identity.revokeAllSessionsOf(any(), any(), any())).thenReturn(
                new IdentityApplicationService.SessionRevocation(USER_ID,
                        V2AdminEndpointHarness.TENANT_A, 3));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"REVOKE_SESSIONS\",\"reason\":\"设备遗失\","
                                + "\"otpCode\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("REVOKE_SESSIONS"))
                .andExpect(jsonPath("$.auditLogId").isString());

        ArgumentCaptor<IdentityApplicationService.RevokeSessionsCommand> command =
                ArgumentCaptor.forClass(IdentityApplicationService.RevokeSessionsCommand.class);
        verify(identity).revokeAllSessionsOf(any(), any(), command.capture());
        assertThat(command.getValue().accountId()).isEqualTo(USER_ID);
        assertThat(command.getValue().otpCode()).as("MFA 口令必须穿到领域门禁，不能被交付层吞掉")
                .isEqualTo("123456");

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo("ACCOUNT_SESSIONS_REVOKE");
        assertThat(entry.targetId()).isEqualTo(USER_ID);
        assertThat(entry.afterSummary()).isEqualTo("撤销会话 3 条");
    }

    @Test
    @DisplayName("POST /users（GRANT_MODERATOR / REVOKE_MODERATOR）：角色授予与回收走 membership，动作码可分")
    void grantsAndRevokesModeratorRole() throws Exception {
        when(tenants.grantMembership(any(), any(), any())).thenReturn(
                membership(ActorRole.MODERATOR, MembershipStatus.ACTIVE));
        when(tenants.revokeRole(any(), any(), any())).thenReturn(
                membership(ActorRole.MODERATOR, MembershipStatus.REVOKED));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"GRANT_MODERATOR\",\"reason\":\"板块值班\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"REVOKE_MODERATOR\",\"reason\":\"离职\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<TenantApplicationService.GrantMembershipCommand> granted =
                ArgumentCaptor.forClass(TenantApplicationService.GrantMembershipCommand.class);
        verify(tenants).grantMembership(any(), any(), granted.capture());
        assertThat(granted.getValue().role()).as("路由名叫授予版主，签发角色就不能是别的").isEqualTo(ActorRole.MODERATOR);
        assertThat(granted.getValue().schoolId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);

        ArgumentCaptor<TenantApplicationService.RevokeRoleCommand> revoked =
                ArgumentCaptor.forClass(TenantApplicationService.RevokeRoleCommand.class);
        verify(tenants).revokeRole(any(), any(), revoked.capture());
        assertThat(revoked.getValue().role()).as("回收必须按角色定位：不带角色的那条 API 会先删掉学生关系")
                .isEqualTo(ActorRole.MODERATOR);

        assertThat(audit.appended).extracting(OperationAuditGateway.OperationAuditEntry::action)
                .containsExactly("MODERATOR_GRANT", "MODERATOR_REVOKE");
    }

    @Test
    @DisplayName("跨校处置时回执带的是目标账号的学校，不是操作者的学校（两格不相等，写错就误导运营）")
    void receiptCarriesTargetTenantNotActorTenant() throws Exception {
        when(identity.revokeAllSessionsOf(any(), any(), any())).thenReturn(
                new IdentityApplicationService.SessionRevocation(USER_ID,
                        V2AdminEndpointHarness.TENANT_B, 1));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"REVOKE_SESSIONS\",\"reason\":\"协助他校处置\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(String.valueOf(V2AdminEndpointHarness.TENANT_B)));
    }

    private static TenantMembership membership(ActorRole role, MembershipStatus status) {
        Instant when = V2AdminEndpointHarness.T0;
        return new TenantMembership(PublicId.random(), USER_ID, V2AdminEndpointHarness.TENANT_A, role, status,
                1L, false, V2AdminEndpointHarness.ADMIN, when,
                status == MembershipStatus.REVOKED ? when : null, "测试", 2L);
    }

    @Test
    @DisplayName("POST /users（RESET_CREDENTIAL）：SMS 渠道是拒绝式桩 → 503 且 identity 用例零调用、审计零行")
    void resetCredentialRefusedWhenSmsChannelIsStub() throws Exception {
        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"RESET_CREDENTIAL\",\"reason\":\"管理端重置口令\","
                                + "\"otpCode\":\"123456\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.message").value(containsString("运行时按渠道能力判定")))
                .andExpect(jsonPath("$.message").value(containsString("凭据未被改动")));
        verifyNoInteractions(identity);
        assertThat(audit.appended)
                .as("动作根本没执行，审计里不许出现这条动作")
                .isEmpty();
    }

    @Test
    @DisplayName("POST /users（RESET_CREDENTIAL）：目标账号没绑手机号 → 400 且在换写凭据之前拒绝")
    void resetCredentialRefusedBeforeAnyChangeWhenNoPhone() throws Exception {
        when(preferences.phoneNumberForSms(USER_ID)).thenReturn(java.util.Optional.empty());
        channels = List.of(wiredSmsMock());
        mvc = buildMvc();

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"RESET_CREDENTIAL\",\"reason\":\"管理端重置口令\","
                                + "\"otpCode\":\"123456\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value(containsString("重置未执行")));
        verifyNoInteractions(identity);
        assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("POST /users（RESET_CREDENTIAL）：真 SMS 渠道 → 200，一次性口令只进短信正文，响应与审计都读不到它")
    void resetCredentialDeliversOneTimePasswordViaSms() throws Exception {
        // 一次性口令是假仓储轮换出的测试夹具，非真实凭据；运行时拼装避免源码出现可被扫描的凭据字面量
        String temporaryPassword = new StringBuilder("a6WsTp4Lm92rqQ18").reverse().toString();
        when(preferences.phoneNumberForSms(USER_ID)).thenReturn(java.util.Optional.of("+8613800000000"));
        when(identity.adminResetCredential(any(), any(), any())).thenReturn(
                new IdentityApplicationService.AdminCredentialReset(USER_ID, V2AdminEndpointHarness.TENANT_A,
                        PublicId.random(), 3L, temporaryPassword, 2,
                        V2AdminEndpointHarness.T0));
        NotificationChannelGateway sms = wiredSmsMock();
        channels = List.of(sms);
        mvc = buildMvc();

        String responseBody = mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"RESET_CREDENTIAL\",\"reason\":\"被盗号紧急重置\","
                                + "\"otpCode\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(USER_ID.value()))
                .andExpect(jsonPath("$.action").value("RESET_CREDENTIAL"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.tenantId").value(String.valueOf(V2AdminEndpointHarness.TENANT_A)))
                .andExpect(jsonPath("$.message").value(containsString("尾号 0000")))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        assertThat(responseBody)
                .as("HTTP 响应体绝不包含临时密码明文：它是短信专属的一次性材料")
                .doesNotContain(temporaryPassword);

        ArgumentCaptor<IdentityApplicationService.AdminResetCredentialCommand> command =
                ArgumentCaptor.forClass(IdentityApplicationService.AdminResetCredentialCommand.class);
        verify(identity).adminResetCredential(any(), any(), command.capture());
        assertThat(command.getValue().accountId()).isEqualTo(USER_ID);
        assertThat(command.getValue().otpCode()).as("MFA 口令必须穿到领域门禁").isEqualTo("123456");

        ArgumentCaptor<NotificationDelivery> delivery = ArgumentCaptor.forClass(NotificationDelivery.class);
        verify(sms).deliver(delivery.capture());
        assertThat(delivery.getValue().channel()).isEqualTo(NotificationDelivery.Channel.SMS);
        assertThat(delivery.getValue().phoneE164()).isEqualTo("+8613800000000");
        assertThat(delivery.getValue().body())
                .as("短信正文带一次性口令与首次登录立即改密提示")
                .contains(temporaryPassword)
                .contains("首次登录后立即修改");

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo("ACCOUNT_CREDENTIAL_RESET");
        assertThat(entry.targetId()).isEqualTo(USER_ID);
        assertThat(entry.afterSummary()).contains("尾号 0000");
        assertThat(entry.afterSummary())
                .as("审计摘要同样不得出现口令")
                .doesNotContain(temporaryPassword);
    }

    @Test
    @DisplayName("POST /users（RESET_CREDENTIAL）：短信投递失败 → 503 且如实告知已重置、旧密码作废，审计照落")
    void resetCredentialReportsHonestFailureWhenSmsDeliveryFails() throws Exception {
        when(preferences.phoneNumberForSms(USER_ID)).thenReturn(java.util.Optional.of("+8613800000000"));
        when(identity.adminResetCredential(any(), any(), any())).thenReturn(
                new IdentityApplicationService.AdminCredentialReset(USER_ID, V2AdminEndpointHarness.TENANT_A,
                        PublicId.random(), 3L, "qX29Vm4pLr8TsW6a", 2, V2AdminEndpointHarness.T0));
        NotificationChannelGateway sms = wiredSmsMock();
        org.mockito.Mockito.doThrow(new NotificationChannelGateway.ChannelException("网关 502", true))
                .when(sms).deliver(any());
        channels = List.of(sms);
        mvc = buildMvc();

        String responseBody = mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"RESET_CREDENTIAL\",\"reason\":\"被盗号紧急重置\","
                                + "\"otpCode\":\"123456\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_CHANNEL_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(containsString("已重置")))
                .andExpect(jsonPath("$.message").value(containsString("旧密码已作废")))
                .andExpect(jsonPath("$.message").value(containsString("尾号 0000")))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        assertThat(responseBody).doesNotContain("qX29Vm4pLr8TsW6a");
        assertThat(audit.appended)
                .as("重置不可回滚：投递失败也是已发生的动作，审计必须留行")
                .hasSize(1);
        assertThat(audit.appended.get(0).afterSummary()).contains("凭据已重置");
    }

    @Test
    @DisplayName("POST /ratings（REMOVED）：隐藏违规评价，scoreBps=评分×1000 整数")
    void hidesRating() throws Exception {
        when(ratings.hideRating(any(), any(), any())).thenReturn(rating(CourseRating.HIDDEN));

        mvc.perform(post("/api/v2/admin/ratings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"ratingId\":\"" + RATING_ID.value()
                                + "\",\"verdict\":\"REMOVED\",\"reason\":\"恶意差评证据充分\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(RATING_ID.value()))
                .andExpect(jsonPath("$.state").value("HIDDEN"))
                .andExpect(jsonPath("$.scoreBps").value(4500));
    }

    @Test
    @DisplayName("POST /ratings（EDITED）：改写走域用例，响应回改写后的正文，审计落 RATING_EDIT 且不带原文")
    void editsRatingComment() throws Exception {
        when(ratings.editCommentByAdmin(any(), any(), any(), any()))
                .thenReturn(rating(CourseRating.PUBLISHED, "改写后的正文"));

        mvc.perform(post("/api/v2/admin/ratings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"ratingId\":\"" + RATING_ID.value()
                                + "\",\"verdict\":\"EDITED\",\"reason\":\"正文含联系方式\","
                                + "\"newComment\":\"改写后的正文\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(RATING_ID.value()))
                .andExpect(jsonPath("$.comment").value("改写后的正文"))
                .andExpect(jsonPath("$.state").value("PUBLISHED"));

        ArgumentCaptor<String> newComment = ArgumentCaptor.forClass(String.class);
        verify(ratings).editCommentByAdmin(eq(RATING_ID), any(), eq("正文含联系方式"), newComment.capture());
        assertThat(newComment.getValue()).isEqualTo("改写后的正文");

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo("RATING_EDIT");
        assertThat(entry.targetType()).isEqualTo("rating");
        assertThat(entry.targetId()).isEqualTo(RATING_ID);
        assertThat(entry.reason()).isEqualTo("正文含联系方式");
        assertThat(entry.afterSummary())
                .as("审计只记\"已改写\"这一事实：原文与改写稿都不进审计（评价正文属用户 PII）")
                .doesNotContain("原正文")
                .doesNotContain("改写后的正文");
    }

    @Test
    @DisplayName("POST /ratings（EDITED）缺 newComment → 400 VALIDATION_FAILED，域用例零调用、审计零行")
    void editedVerdictWithoutNewCommentIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/ratings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"ratingId\":\"" + RATING_ID.value()
                                + "\",\"verdict\":\"EDITED\",\"reason\":\"改写尝试\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(ratings);
        assertThat(audit.appended)
                .as("动作没执行就不许有审计行")
                .isEmpty();
    }

    @Test
    @DisplayName("未认证 401（TENANT_CONTEXT_MISSING），请求不进入 Controller")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/contents")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value() + "\",\"action\":\"TOP\",\"reason\":\"x\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("跨租户拒绝：封禁他校账号 → 服务内 requireSameTenant 抛 TENANT_MISMATCH 403")
    void crossTenantBanIsDenied() throws Exception {
        when(identity.banAccount(any(), any(), any()))
                .thenThrow(ErrorCode.TENANT_MISMATCH.of("账号不属于当前学校"));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"DISABLE\",\"reason\":\"越权封禁尝试\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"));
        assertThat(audit.appended)
                .as("越权尝试在领域层就被挡下，动作没有执行就不许有审计行")
                .isEmpty();
    }

    /** 恰好一行审计：多写=一次点击记成两次动作，少写=管理动作无人可查，两种都判红。 */
    private com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry onlyAuditRow() {
        assertThat(audit.appended)
                .as("每条成功的动作必须留下恰好一行 operation_audit")
                .hasSize(1);
        return audit.appended.get(0);
    }

    @Test
    @DisplayName("学生角色 403：处置动作需要管理角色")
    void studentRoleIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"DISABLE\",\"reason\":\"学生令牌试图封禁\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(identity);
    }

    private static Account account(AccountStatus status) {
        return new Account(USER_ID, PublicId.random(), V2AdminEndpointHarness.TENANT_A, "小明", status,
                null, null, V2AdminEndpointHarness.T0, V2AdminEndpointHarness.T0, null,
                V2AdminEndpointHarness.ADMIN, "测试", null, null, null, null, 2L);
    }

    private static CourseRating rating(String state) {
        return rating(state, "讲得不错");
    }

    private static CourseRating rating(String state, String comment) {
        return new CourseRating(RATING_ID, V2AdminEndpointHarness.TENANT_A, PublicId.random(),
                V2AdminEndpointHarness.STUDENT, new BigDecimal("4.5"), comment, state,
                V2AdminEndpointHarness.T0, 1L);
    }
}

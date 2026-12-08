package com.feige.v2.web.rest.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.CommentStatus;

/**
 * 评论交付面行为：{@code GET/POST /api/v2/contents/{id}/comments} 与
 * {@code POST /api/v2/comments/{id}/replies} 各覆盖 happy path、未认证 401、一条领域错误，
 * 外加写路径的幂等键与"契约声明但领域没有事实"的字段处理。
 *
 * <p>断言一律按<em>线上类型</em>核对（{@code isString/isNumber/isBoolean}）：Spring 的 jsonPath 会把
 * 数字与数字形态的字符串视为相等，只写 {@code value("101")} 之类断言抓不到"ID 被序列化成 number"。
 */
@DisplayName("社交 · 评论与楼中楼")
class V2CommentControllerTest {

    private static final PublicId CONTENT_ID = PublicId.random();
    private static final PublicId COMMENT_ID = PublicId.random();
    private static final PublicId PARENT_ID = PublicId.random();
    private static final PublicId CHILD_ID = PublicId.random();
    private static final PublicId EXPOSED_AUTHOR = PublicId.random();
    private static final Instant CREATED_AT = V2SocialEndpointHarness.T0;

    private CommentApplicationService comments;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        comments = mock(CommentApplicationService.class);
        profiles = V2SocialEndpointHarness.profiles();
        mvc = V2SocialEndpointHarness.mvc(new V2CommentController(comments, profiles));
    }

    private static CommentApplicationService.CommentView comment(PublicId id, PublicId parent) {
        return new CommentApplicationService.CommentView(id, CONTENT_ID, parent, parent == null ? id : parent,
                "讲得真好", EXPOSED_AUTHOR, "肥哥", false, CommentStatus.VISIBLE, false, null, 2, null, null, CREATED_AT);
    }

    // ------------------------------------------------------------------ GET 评论线

    @Test
    @DisplayName("GET /contents/{id}/comments：领域线程原样翻成契约形状，游标与 hasMore 透传")
    void listsTopLevelComments() throws Exception {
        when(comments.thread(any(), any(), any(), anyInt(), anyBoolean()))
                .thenReturn(new CursorPage<>(List.of(comment(COMMENT_ID, null)), "next-20260301", true));

        mvc.perform(get("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(COMMENT_ID.value()))
                .andExpect(jsonPath("$.items[0].id").isString())
                .andExpect(jsonPath("$.items[0].contentId").value(CONTENT_ID.value()))
                .andExpect(jsonPath("$.items[0].rootCommentId").value(COMMENT_ID.value()))
                .andExpect(jsonPath("$.items[0].author.authorId").value(EXPOSED_AUTHOR.value()))
                .andExpect(jsonPath("$.items[0].author.handle").value("肥哥"))
                .andExpect(jsonPath("$.items[0].author.masked").value(false))
                .andExpect(jsonPath("$.items[0].author.masked").isBoolean())
                // 读取路径的领域视图不携带作者认证状态：宁可缺字段，也不按"多半已认证"猜一个
                .andExpect(jsonPath("$.items[0].author.verification").doesNotExist())
                .andExpect(jsonPath("$.items[0].body").value("讲得真好"))
                .andExpect(jsonPath("$.items[0].state").value("PUBLISHED"))
                .andExpect(jsonPath("$.items[0].replyCount").value(2))
                .andExpect(jsonPath("$.items[0].replyCount").isNumber())
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.nextCursor").value("next-20260301"))
                .andExpect(jsonPath("$.hasMore").value(true));

        ArgumentCaptor<ViewerAccess> viewer = ArgumentCaptor.forClass(ViewerAccess.class);
        verify(comments).thread(viewer.capture(), eq(CONTENT_ID), isNull(), eq(20), eq(false));
        assertThat(viewer.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
        assertThat(viewer.getValue().activeTenantId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(viewer.getValue().verificationSchoolId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(viewer.getValue().policyVersion()).isEqualTo(7L);
    }

    @Test
    @DisplayName("本人历史匿名评论接口只输出私有处置字段，不泄露真实作者身份")
    void listsMyLegacyAnonymousComments() throws Exception {
        when(comments.myLegacyAnonymousComments(any(), isNull(), eq(20))).thenReturn(new CursorPage<>(List.of(
                new CommentApplicationService.LegacyAnonymousCommentView(COMMENT_ID, CONTENT_ID, PARENT_ID,
                        PARENT_ID, "旧匿名回复内容", CommentStatus.VISIBLE, CREATED_AT)), "next-comment", true));

        mvc.perform(get("/api/v2/comments/me/legacy-anonymous")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(COMMENT_ID.value()))
                .andExpect(jsonPath("$.items[0].contentId").value(CONTENT_ID.value()))
                .andExpect(jsonPath("$.items[0].parentId").value(PARENT_ID.value()))
                .andExpect(jsonPath("$.items[0].body").value("旧匿名回复内容"))
                .andExpect(jsonPath("$.items[0].status").value("VISIBLE"))
                .andExpect(jsonPath("$.items[0].authorId").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value("next-comment"))
                .andExpect(jsonPath("$.hasMore").value(true));
        verify(comments).myLegacyAnonymousComments(any(), isNull(), eq(20));
    }

    @Test
    @DisplayName("实名重发路由要求幂等键且仅提交源评论 ID，由领域验证作者与学校")
    void republishesLegacyAnonymousCommentThroughDedicatedCommand() throws Exception {
        when(comments.republishLegacyAnonymous(any(), eq(COMMENT_ID))).thenReturn(comment(PARENT_ID, null));

        mvc.perform(post("/api/v2/comments/{id}/legacy-republish", COMMENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "legacy-republish-0001"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(PARENT_ID.value()))
                .andExpect(jsonPath("$.parentId").doesNotExist());

        verify(comments).republishLegacyAnonymous(any(), eq(COMMENT_ID));
    }

    @Test
    @DisplayName("GET 评论线随行下发 replyAuthors 预览：领域暴露口径原样翻译，verification 不填；无预览时缺席")
    void carriesReplyAuthorsPreview() throws Exception {
        PublicId replier = PublicId.random();
        PublicId alias = PublicId.random();
        CommentApplicationService.CommentView withPreview = new CommentApplicationService.CommentView(
                COMMENT_ID, CONTENT_ID, null, COMMENT_ID, "讲得真好", EXPOSED_AUTHOR, "肥哥", false,
                CommentStatus.VISIBLE, false, null, 3, null,
                List.of(new CommentApplicationService.ReplyAuthor(replier, "回复者甲", false),
                        new CommentApplicationService.ReplyAuthor(alias, "认证用户", true)),
                CREATED_AT);
        when(comments.thread(any(), any(), any(), anyInt(), anyBoolean()))
                .thenReturn(new CursorPage<>(List.of(withPreview), null, false));

        mvc.perform(get("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].replyAuthors[0].authorId").value(replier.value()))
                .andExpect(jsonPath("$.items[0].replyAuthors[0].handle").value("回复者甲"))
                .andExpect(jsonPath("$.items[0].replyAuthors[0].masked").value(false))
                // 读取路径没有认证事实：预览作者同样不下发 verification
                .andExpect(jsonPath("$.items[0].replyAuthors[0].verification").doesNotExist())
                .andExpect(jsonPath("$.items[0].replyAuthors[1].authorId").value(alias.value()))
                .andExpect(jsonPath("$.items[0].replyAuthors[1].handle").value("认证用户"))
                .andExpect(jsonPath("$.items[0].replyAuthors[1].masked").value(true));

        // 无预览（单条/回复路径）：字段整体缺席而不是输出空数组
        when(comments.thread(any(), any(), any(), anyInt(), anyBoolean()))
                .thenReturn(new CursorPage<>(List.of(comment(COMMENT_ID, null)), null, false));
        mvc.perform(get("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].replyAuthors").doesNotExist());
    }

    @Test
    @DisplayName("GET /contents/{id}/comments(sort=HOTTEST)：热度序落域（回复数降序），不再 503（论坛审查 Phase 2）")
    void hottestSortIsRefusedHonestly() throws Exception {
        when(comments.thread(any(), any(), any(), anyInt(), anyBoolean()))
                .thenReturn(new CursorPage<>(List.of(comment(COMMENT_ID, null)), null, false));

        mvc.perform(get("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .param("sort", "HOTTEST"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(COMMENT_ID.value()));
        verify(comments).thread(any(), eq(CONTENT_ID), isNull(), eq(20), eq(true));
    }

    @Test
    @DisplayName("GET /contents/{id}/comments：内容不存在 → 领域错误码原样出 404（交付层不兜成空页）")
    void missingContentPropagatesDomainError() throws Exception {
        when(comments.thread(any(), any(), any(), anyInt(), anyBoolean()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在或已删除"));

        mvc.perform(get("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    // ------------------------------------------------------------------ POST 评论

    @Test
    @DisplayName("POST /contents/{id}/comments：201 + 契约 Comment；上下文由服务端快照与幂等头组装")
    void postsComment() throws Exception {
        when(comments.post(any(), any(), any(), anyBoolean(), isNull())).thenReturn(comment(COMMENT_ID, null));

        mvc.perform(post("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"讲得真好\",\"anonymous\":false}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(COMMENT_ID.value()))
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.parentId").doesNotExist())
                .andExpect(jsonPath("$.author.verification").value("VERIFIED"))
                .andExpect(jsonPath("$.state").value("PUBLISHED"))
                .andExpect(jsonPath("$.anonymous").doesNotExist())
                .andExpect(jsonPath("$.mediaIds").doesNotExist())
                .andExpect(jsonPath("$.reactionCount").doesNotExist());

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(comments).post(ctx.capture(), eq(CONTENT_ID), eq("讲得真好"), eq(false), isNull());
        assertThat(ctx.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
        assertThat(ctx.getValue().tenantId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(ctx.getValue().verificationSchoolId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(ctx.getValue().policyVersion()).isEqualTo(7L);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
        assertThat(ctx.getValue().traceId()).isNotBlank();
    }

    @Test
    @DisplayName("POST /contents/{id}/comments 拒绝旧客户端匿名评论")
    void rejectsAnonymousComment() throws Exception {
        mvc.perform(post("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"匿名吐槽\",\"anonymous\":true}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(comments);
    }

    @Test
    @DisplayName("POST /comments/{id}/replies 在 Web 边界拒绝匿名回复")
    void rejectsAnonymousReply() throws Exception {
        mvc.perform(post("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"匿名回复\",\"anonymous\":true}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(comments);
    }

    @Test
    @DisplayName("POST /contents/{id}/comments：内容已删除 → 领域 CONTENT_DELETED 出 410")
    void commentOnDeletedContentIsGone() throws Exception {
        when(comments.post(any(), any(), any(), anyBoolean(), isNull()))
                .thenThrow(ErrorCode.CONTENT_DELETED.of("内容已删除，不能再评论"));

        mvc.perform(post("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"补一句\"}"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("CONTENT_DELETED"));
    }

    @Test
    @DisplayName("POST /contents/{id}/comments：无权限发言 → 领域 CONTENT_VISIBILITY_DENIED 出 403")
    void deniedViewerKeepsDomainError() throws Exception {
        when(comments.post(any(), any(), any(), anyBoolean(), isNull()))
                .thenThrow(ErrorCode.CONTENT_VISIBILITY_DENIED.of("当前身份不能在该内容下发言"));

        mvc.perform(post("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"越权尝试\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONTENT_VISIBILITY_DENIED"));
    }

    // ------------------------------------------------------------------ GET 楼中楼

    @Test
    @DisplayName("GET /comments/{id}/replies：回复游标原样翻成契约形状，路径父评论 ID 直送领域")
    void listsCommentReplies() throws Exception {
        when(comments.replies(any(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(comment(CHILD_ID, PARENT_ID)), "next-20260302", true));

        mvc.perform(get("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .param("cursor", "cur-1").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(CHILD_ID.value()))
                .andExpect(jsonPath("$.items[0].id").isString())
                .andExpect(jsonPath("$.items[0].parentId").value(PARENT_ID.value()))
                .andExpect(jsonPath("$.items[0].rootCommentId").value(PARENT_ID.value()))
                .andExpect(jsonPath("$.items[0].body").value("讲得真好"))
                .andExpect(jsonPath("$.items[0].author.masked").value(false))
                .andExpect(jsonPath("$.nextCursor").value("next-20260302"))
                .andExpect(jsonPath("$.hasMore").value(true));

        ArgumentCaptor<ViewerAccess> viewer = ArgumentCaptor.forClass(ViewerAccess.class);
        verify(comments).replies(viewer.capture(), eq(PARENT_ID), eq("cur-1"), eq(10));
        assertThat(viewer.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
        assertThat(viewer.getValue().policyVersion()).isEqualTo(7L);
    }

    @Test
    @DisplayName("GET /comments/{id}/replies：父评论不存在 → 领域 RESOURCE_NOT_FOUND 出 404")
    void repliesToMissingCommentIsNotFound() throws Exception {
        when(comments.replies(any(), any(), any(), anyInt()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在"));

        mvc.perform(get("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /comments/{id}/replies：无权读者由领域返回空页，游标不随响应外泄")
    void repliesForDeniedViewerAreEmptyPage() throws Exception {
        when(comments.replies(any(), any(), any(), anyInt())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    // ------------------------------------------------------------------ POST 楼中楼

    @Test
    @DisplayName("POST /comments/{id}/replies：路径父评论 ID 直送 replyTo，内容 ID 由领域反查")
    void repliesToComment() throws Exception {
        when(comments.replyTo(any(), any(), any(), anyBoolean(), isNull(), any())).thenReturn(comment(CHILD_ID, PARENT_ID));

        mvc.perform(post("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"+1\",\"replyToCommentId\":\"" + PARENT_ID.value() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(CHILD_ID.value()))
                .andExpect(jsonPath("$.parentId").value(PARENT_ID.value()))
                .andExpect(jsonPath("$.rootCommentId").value(PARENT_ID.value()));

        verify(comments).replyTo(any(), eq(PARENT_ID), eq("+1"), eq(false), isNull(), eq(PARENT_ID));
    }

    @Test
    @DisplayName("POST /comments/{id}/replies：被@目标不在该楼层下 → 领域 400 透传（P0-3 校验下沉）")
    void conflictingParentIdIsRejected() throws Exception {
        when(comments.replyTo(any(), any(), any(), anyBoolean(), isNull(), any()))
                .thenThrow(ErrorCode.VALIDATION_FAILED.of("被回复的评论不属于该楼层"));
        mvc.perform(post("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"+1\",\"replyToCommentId\":\"" + PublicId.random().value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /comments/{id}/replies：父评论不存在 → 领域 RESOURCE_NOT_FOUND 出 404")
    void missingParentCommentIsNotFound() throws Exception {
        when(comments.replyTo(any(), any(), any(), anyBoolean(), isNull(), isNull()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在"));

        mvc.perform(post("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"+1\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    // ------------------------------------------------------------------ DELETE 自己的评论

    @Test
    @DisplayName("DELETE /comments/{id}：204 软删，幂等键与路径 ID 直送领域")
    void deletesOwnComment() throws Exception {
        mvc.perform(delete("/api/v2/comments/{id}", COMMENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isNoContent());
        verify(comments).delete(any(), eq(COMMENT_ID));
    }

    @Test
    @DisplayName("DELETE /comments/{id}：非本人评论 → 领域 ACCESS_DENIED 出 403")
    void deletesForeignCommentDenied() throws Exception {
        org.mockito.Mockito.doThrow(ErrorCode.ACCESS_DENIED.of("只能删除自己的评论"))
                .when(comments).delete(any(), eq(COMMENT_ID));

        mvc.perform(delete("/api/v2/comments/{id}", COMMENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    // ------------------------------------------------------------------ 横切：认证与幂等

    @Test
    @DisplayName("未认证：三条路由一律 401 TENANT_CONTEXT_MISSING，请求不进 Controller")
    void unauthenticatedIsRejectedOnEveryRoute() throws Exception {
        mvc.perform(get("/api/v2/contents/{id}/comments", CONTENT_ID.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(post("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .contentType("application/json").content("{\"body\":\"匿名也要能评论？\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(post("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .contentType("application/json").content("{\"body\":\"+1\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(comments);
    }

    @Test
    @DisplayName("写路径缺 Idempotency-Key：两条写路由都 400 VALIDATION_FAILED，领域未被调用")
    void writesRequireIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"body\":\"没有幂等键\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/comments/{id}/replies", PARENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"body\":\"+1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(comments);
    }

    @Test
    @DisplayName("契约 additionalProperties=false：多带 schoolId 字段即 400（防 Mass Assignment）")
    void unknownRequestFieldIsRejected() throws Exception {
        mvc.perform(post("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"带私活\",\"schoolId\":\"999\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(comments);
    }

    @Test
    @DisplayName("评论配图（V64）：mediaIds 原样透传领域闸，回执按聚合事实携带 mediaIds")
    void commentMediaFlowsThroughDomain() throws Exception {
        PublicId mediaId = PublicId.random();
        when(comments.post(any(), any(), any(), anyBoolean(), any()))
                .thenReturn(new CommentApplicationService.CommentView(
                        COMMENT_ID, CONTENT_ID, null, COMMENT_ID, "看图", EXPOSED_AUTHOR, "肥哥", false,
                        CommentStatus.VISIBLE, false, null, 0, List.of(mediaId), null, CREATED_AT));

        mvc.perform(post("/api/v2/contents/{id}/comments", CONTENT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"body\":\"看图\",\"mediaIds\":[\"" + mediaId.value() + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mediaIds[0]").value(mediaId.value()));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PublicId>> media = ArgumentCaptor.forClass(List.class);
        verify(comments).post(any(), any(), any(), anyBoolean(), media.capture());
        org.assertj.core.api.Assertions.assertThat(media.getValue()).extracting(PublicId::value)
                .containsExactly(mediaId.value());
    }

    @Test
    @DisplayName("路径 ID 非 UUIDv7：400 VALIDATION_FAILED，不把非法 ID 透传进领域")
    void malformedPathIdIsRejected() throws Exception {
        mvc.perform(get("/api/v2/contents/{id}/comments", "12345678-1234-4234-8234-123412341234")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(comments);
    }
}

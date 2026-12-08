package com.feige.v2.web.rest.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.content.application.AuthorPresentation;
import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ReviewRecord;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.allowedDetailProjection;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.AUTHOR;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.deniedDetailProjection;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.detail;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.EXCERPT_TEXT;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.item;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.maskedAuthor;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.MEDIA;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.PSEUDONYM;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.realAuthor;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.snapshot;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.BODY_TEXT;

/**
 * 内容正文六条路由的交付面行为：happy path + 未认证 401 + 一条授权/限额/错误码分支。
 * 断言对象是<b>线上形状</b>：字符串 ID、被脱敏时只出现别名、策略占位时不出正文。
 */
@DisplayName("内容 CRUD / 转发交付面")
class V2ContentControllerTest {

    private static final PublicId CONTENT = PublicId.random();
    private static final String TITLE = "今晚操场有流星雨";

    private ContentApplicationService contents;
    private ContentOutletService outlets;
    private StudentVerificationApplicationService profiles;
    private MediaAccessPort mediaAccess;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        contents = mock(ContentApplicationService.class);
        outlets = mock(ContentOutletService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        mediaAccess = mock(MediaAccessPort.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(snapshot());
        mvc = V2ContentEndpointHarness.mvc(
                new V2ContentController(contents, outlets, profiles, mediaAccess), V2ContentEndpointHarness.tenants());
    }

    private static ContentOperationResult result(ContentStatus status) {
        return new ContentOperationResult(CONTENT, status, 1L, V2ContentEndpointHarness.POLICY_VERSION, true, false,
                "cache-key");
    }

    // ------------------------------------------------------------------ GET /api/v2/contents

    @Test
    @DisplayName("GET /contents：列表项只出摘要不出正文，租户 ID 不进 Content，被脱敏作者出别名")
    void listsContents() throws Exception {
        when(contents.feed(any(), anyLong(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(item(CONTENT, ContentType.POST, ContentStatus.PUBLISHED, maskedAuthor())), "CURSOR_2", true));

        mvc.perform(get("/api/v2/contents").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(CONTENT.value()))
                .andExpect(jsonPath("$.items[0].kind").value("POST"))
                .andExpect(jsonPath("$.items[0].state").value("PUBLISHED"))
                .andExpect(jsonPath("$.items[0].visibility").value("SCHOOL_ONLY"))
                .andExpect(jsonPath("$.items[0].excerpt").value(EXCERPT_TEXT))
                .andExpect(jsonPath("$.items[0].author.authorId").value(PSEUDONYM.value()))
                .andExpect(jsonPath("$.items[0].author.handle").value(V2ContentEndpointHarness.MASKED_HANDLE))
                .andExpect(jsonPath("$.items[0].author.masked").value(true))
                .andExpect(jsonPath("$.items[0].accessGranted").value(true))
                .andExpect(jsonPath("$.items[0].policyVersion").value(3))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.items[0].body").doesNotExist())
                .andExpect(jsonPath("$.items[0].tenantId").doesNotExist())
                // V-14：列表出口刻意不带 stats（成本判据登记在控制器类注释）——缺席，不是假 0
                .andExpect(jsonPath("$.items[0].stats").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value("CURSOR_2"))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.tenantId").doesNotExist());

        verify(contents).feed(any(), eq(TENANT_A), isNull(), eq(20));
    }

    @Test
    @DisplayName("GET /contents?boardId：板块作用域直接构造查询，limit 原样透传（这条路径域内不钳制）")
    void listsBoardScope() throws Exception {
        when(outlets.list(any(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .param("boardId", V2ContentEndpointHarness.BOARD.value())
                        .param("limit", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ContentListQuery> query = ArgumentCaptor.forClass(ContentListQuery.class);
        verify(outlets).list(any(), query.capture());
        assertThat(query.getValue().scope()).isEqualTo(ContentListQuery.Scope.BOARD);
        assertThat(query.getValue().tenantId()).isEqualTo(TENANT_A);
        assertThat(query.getValue().boardId()).isEqualTo(V2ContentEndpointHarness.BOARD);
        assertThat(query.getValue().limit()).isEqualTo(100);
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("GET /contents?kind：按内容类型过滤 feed")
    void kindQueryFiltersFeed() throws Exception {
        when(contents.feed(any(), anyLong(), any(), anyInt())).thenReturn(CursorPage.empty());
        when(contents.feed(any(), anyLong(), any(), anyInt(), any(ContentType.class))).thenReturn(CursorPage.empty());
        mvc.perform(get("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .param("kind", "POST"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        verify(contents).feed(any(), eq(TENANT_A), isNull(), eq(20), eq(ContentType.POST));
        verifyNoInteractions(outlets);
    }

    @Test
    @DisplayName("GET /contents?kind：未知类型返回 400")
    void invalidKindIsRejected() throws Exception {
        mvc.perform(get("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .param("kind", "NOT_A_KIND"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents, outlets);
    }

    @Test
    @DisplayName("GET /contents：authorId 与 boardId 两个作用域互斥 → 400")
    void mutuallyExclusiveScopes() throws Exception {
        mvc.perform(get("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .param("authorId", AUTHOR.value())
                        .param("boardId", V2ContentEndpointHarness.BOARD.value()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents, outlets);
    }

    @Test
    @DisplayName("GET /contents 未认证 401：请求不进入 Controller")
    void listRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/contents"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents, outlets);
    }

    // ------------------------------------------------------------------ GET /api/v2/contents/{id}

    @Test
    @DisplayName("GET /contents/mine：作者中心回显标题/摘要/驳回原因，DRAFT 可重提")
    void listsMyContents() throws Exception {
        ContentRecord record = mock(ContentRecord.class);
        when(record.id()).thenReturn(CONTENT);
        when(record.type()).thenReturn(ContentType.POST);
        when(record.status()).thenReturn(ContentStatus.DRAFT);
        when(record.title()).thenReturn(TITLE);
        when(record.body()).thenReturn("正文摘要");
        when(record.review()).thenReturn(ReviewRecord.rejected(PublicId.random(),
                V2ContentEndpointHarness.T0, "含违规词", ReviewRecord.EvidenceType.MANUAL, 1L));
        when(record.createdAt()).thenReturn(V2ContentEndpointHarness.T0);
        when(record.publishedAt()).thenReturn(null);
        when(record.revision()).thenReturn(2L);
        var mineVisibility = org.mockito.Mockito.mock(com.feige.v2.contracts.access.ContentVisibilitySnapshot.class);
        org.mockito.Mockito.when(mineVisibility.anonymous()).thenReturn(false);
        when(record.visibility()).thenReturn(mineVisibility);
        when(contents.myContents(anyLong(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(record), "CURSOR_MINE", true));

        mvc.perform(get("/api/v2/contents/mine").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(CONTENT.value()))
                .andExpect(jsonPath("$.items[0].kind").value("POST"))
                .andExpect(jsonPath("$.items[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.items[0].title").value(TITLE))
                .andExpect(jsonPath("$.items[0].summary").value("正文摘要"))
                .andExpect(jsonPath("$.items[0].rejectReason").value("含违规词"))
                .andExpect(jsonPath("$.items[0].canResubmit").value(true))
                .andExpect(jsonPath("$.nextCursor").value("CURSOR_MINE"))
                .andExpect(jsonPath("$.hasMore").value(true));

        verify(contents).myContents(eq(TENANT_A), eq(STUDENT), isNull(), eq(20));
    }

    @Test
    @DisplayName("GET /contents/mine：审核中按真实 ContentStatus 下发（MyContentState，不折成 PENDING_REVIEW）")
    void myContentsUsesActualContentStatus() throws Exception {
        ContentRecord record = mock(ContentRecord.class);
        when(record.id()).thenReturn(CONTENT);
        when(record.type()).thenReturn(ContentType.LOST_AND_FOUND);
        when(record.status()).thenReturn(ContentStatus.UNDER_REVIEW);
        when(record.title()).thenReturn(TITLE);
        when(record.body()).thenReturn("审核中的正文");
        when(record.review()).thenReturn(null);
        when(record.reviewDueAt()).thenReturn(V2ContentEndpointHarness.T0.plusSeconds(3600));
        when(record.createdAt()).thenReturn(V2ContentEndpointHarness.T0);
        when(record.publishedAt()).thenReturn(null);
        when(record.revision()).thenReturn(1L);
        var reviewVisibility = org.mockito.Mockito.mock(com.feige.v2.contracts.access.ContentVisibilitySnapshot.class);
        org.mockito.Mockito.when(reviewVisibility.anonymous()).thenReturn(false);
        when(record.visibility()).thenReturn(reviewVisibility);
        when(contents.myContents(anyLong(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(record), null, false));

        mvc.perform(get("/api/v2/contents/mine").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].kind").value("LOST_AND_FOUND"))
                .andExpect(jsonPath("$.items[0].status").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.items[0].canResubmit").value(false))
                .andExpect(jsonPath("$.items[0].reviewDueAt").value("2026-03-01T01:00:00Z"))
                .andExpect(jsonPath("$.items[0].scheduledAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].reviewApproved").doesNotExist());
    }

    @Test
    void readsOwnFullTextAndRevisionWithoutPublicDetailOutlet() throws Exception {
        ContentRecord record = mock(ContentRecord.class);
        when(record.id()).thenReturn(CONTENT);
        when(record.status()).thenReturn(ContentStatus.DRAFT);
        when(record.title()).thenReturn("旧".repeat(200));
        when(record.body()).thenReturn("作者完整长文".repeat(300));
        when(record.revision()).thenReturn(9L);
        when(record.review()).thenReturn(ReviewRecord.rejected(PublicId.random(),
                V2ContentEndpointHarness.T0, "公开驳回理由", ReviewRecord.EvidenceType.MANUAL, 9L));
        when(contents.myContent(TENANT_A, STUDENT, CONTENT)).thenReturn(record);
        mvc.perform(get("/api/v2/contents/mine/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("作者完整长文".repeat(300)))
                .andExpect(jsonPath("$.revision").value(9))
                .andExpect(jsonPath("$.title").value("旧".repeat(200)))
                .andExpect(jsonPath("$.rejectReason").value("公开驳回理由"))
                .andExpect(jsonPath("$.authorId").doesNotExist());
        verify(contents).myContent(TENANT_A, STUDENT, CONTENT);
        verifyNoInteractions(outlets);
    }

    @Test
    void ownReadNotFoundAndUnauthenticatedDoNotExposeBody() throws Exception {
        when(contents.myContent(TENANT_A, STUDENT, CONTENT))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在"));
        mvc.perform(get("/api/v2/contents/mine/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.body").doesNotExist());
        mvc.perform(get("/api/v2/contents/mine/" + CONTENT.value()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.body").doesNotExist());
    }

    @Test
    void authorListIncludesPersistedReviewAndScheduleFactsButOnlySummary() throws Exception {
        ContentRecord record = mock(ContentRecord.class);
        when(record.id()).thenReturn(CONTENT);
        when(record.type()).thenReturn(ContentType.POST);
        when(record.status()).thenReturn(ContentStatus.UNDER_REVIEW);
        when(record.body()).thenReturn("长".repeat(400));
        when(record.visibility()).thenReturn(mock(ContentVisibilitySnapshot.class));
        when(record.scheduledAt()).thenReturn(V2ContentEndpointHarness.T0.plusSeconds(7200));
        when(record.publishAt()).thenReturn(V2ContentEndpointHarness.T0.plusSeconds(7200));
        when(record.review()).thenReturn(ReviewRecord.approved(PublicId.random(),
                V2ContentEndpointHarness.T0, "通过", ReviewRecord.EvidenceType.MANUAL, 1L));
        when(contents.myContents(anyLong(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(record), null, false));
        mvc.perform(get("/api/v2/contents/mine").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].summary").value("长".repeat(120) + "…"))
                .andExpect(jsonPath("$.items[0].body").doesNotExist())
                .andExpect(jsonPath("$.items[0].reviewApproved").value(true))
                .andExpect(jsonPath("$.items[0].publishAt").value("2026-03-01T02:00:00Z"))
                .andExpect(jsonPath("$.items[0].reviewDueAt").doesNotExist());
    }

    @Test
    void submitReceiptUsesActualMachinePublishedState() throws Exception {
        when(contents.submitForReview(any(), eq(CONTENT))).thenReturn(result(ContentStatus.PUBLISHED));
        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/submit")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "content-submit-published"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("PUBLISHED"));
    }

    @Test
    void replayReceiptCanReportAlreadyRejectedDraft() throws Exception {
        when(contents.submitForReview(any(), eq(CONTENT))).thenReturn(result(ContentStatus.DRAFT));
        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/submit")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "content-submit-replay-rejected"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("DRAFT"));
    }

    @Test
    @DisplayName("POST /contents/{id}/submit：DRAFT 重新送审，回执 UNDER_REVIEW")
    void submitMyContent() throws Exception {
        when(contents.submitForReview(any(), eq(CONTENT))).thenReturn(result(ContentStatus.UNDER_REVIEW));

        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/submit")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "content-submit-20261031"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(CONTENT.value()))
                .andExpect(jsonPath("$.state").value("UNDER_REVIEW"));

        verify(contents).submitForReview(any(), eq(CONTENT));
    }

    @Test
    @DisplayName("GET /contents/{id}：放行时出正文与已签名媒体 ID，不出占位摘要，也不出领域没有的字段")
    void readsDetail() throws Exception {
        when(outlets.detail(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(), realAuthor(),
                List.of(V2ContentEndpointHarness.signedMedia())));

        mvc.perform(get("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(CONTENT.value()))
                .andExpect(jsonPath("$.body").value(BODY_TEXT))
                .andExpect(jsonPath("$.excerpt").doesNotExist())
                .andExpect(jsonPath("$.accessGranted").value(true))
                .andExpect(jsonPath("$.author.authorId").value(AUTHOR.value()))
                .andExpect(jsonPath("$.author.handle").value("小明"))
                .andExpect(jsonPath("$.author.masked").value(false))
                .andExpect(jsonPath("$.mediaIds[0]").value(MEDIA.value()))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.author.verification").value("VERIFIED"))
                .andExpect(jsonPath("$.stats").doesNotExist());
    }

    @Test
    @DisplayName("GET /contents/{id}：领域带回五格统计时 stats 五格齐全（V-14：详情出口真实计数）")
    void detailCarriesRealStatsWhenOutletProvidesThem() throws Exception {
        when(outlets.detail(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(), realAuthor(),
                List.of(), ContentStatus.PUBLISHED, BODY_TEXT,
                new com.feige.v2.content.port.ContentStatsQuery.Stats(128L, 12L, 34L, 2L, 5L)));

        mvc.perform(get("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stats.viewCount").value(128))
                .andExpect(jsonPath("$.stats.commentCount").value(12))
                .andExpect(jsonPath("$.stats.reactionCount").value(34))
                .andExpect(jsonPath("$.stats.repostCount").value(2))
                .andExpect(jsonPath("$.stats.favoriteCount").value(5));
    }

    @Test
    @DisplayName("GET /contents/{id} 命中策略：200 + accessGranted=false，正文不出、作者整体省略")
    void deniedDetailReturnsPlaceholder() throws Exception {
        when(outlets.detail(any(), any())).thenReturn(detail(CONTENT, deniedDetailProjection(),
                AuthorPresentation.undisclosed()));

        mvc.perform(get("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessGranted").value(false))
                .andExpect(jsonPath("$.body").doesNotExist())
                .andExpect(jsonPath("$.excerpt").value(AccessDecision.MASKED_EXCERPT))
                .andExpect(jsonPath("$.author").doesNotExist());
    }

    @Test
    @DisplayName("GET /contents/{id} 非法 ID → 400，不打进领域")
    void malformedIdIsRejected() throws Exception {
        mvc.perform(get("/api/v2/contents/not-a-uuid").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(outlets);
    }

    @Test
    @DisplayName("GET /contents/{id} 未认证 401")
    void detailRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/contents/" + CONTENT.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(outlets);
    }

    // ------------------------------------------------------------------ POST /api/v2/contents

    @Test
    @DisplayName("POST /contents 201：CommandContext 带服务端认证快照与幂等键，缺省可见性收口为 SCHOOL_ONLY")
    void publishesContent() throws Exception {
        when(contents.publish(any(), any())).thenReturn(result(ContentStatus.UNDER_REVIEW));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(), realAuthor(),
                List.of(), ContentStatus.UNDER_REVIEW));

        mvc.perform(post("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "publish-20260301-a1b2c3")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"body\":\"第一条帖子\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(CONTENT.value()))
                .andExpect(jsonPath("$.state").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.kind").value("POST"));

        ArgumentCaptor<CommandContext> ctx = ArgumentCaptor.forClass(CommandContext.class);
        ArgumentCaptor<ContentCommands.Publish> cmd = ArgumentCaptor.forClass(ContentCommands.Publish.class);
        verify(contents).publish(ctx.capture(), cmd.capture());
        assertThat(ctx.getValue().tenantId()).isEqualTo(TENANT_A);
        assertThat(ctx.getValue().verification()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(ctx.getValue().verificationSchoolId()).isEqualTo(TENANT_A);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
        assertThat(ctx.getValue().traceId()).isNotBlank();
        assertThat(cmd.getValue().type()).isEqualTo(ContentType.POST);
        assertThat(cmd.getValue().body()).isEqualTo("第一条帖子");
        assertThat(cmd.getValue().visibility()).isEqualTo(ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY);
        assertThat(cmd.getValue().media()).isEmpty();
    }

    @Test
    @DisplayName("POST /contents 缺 Idempotency-Key → 400：领域按键区分重放与二次执行")
    void publishRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"body\":\"缺幂等键\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("POST /contents 带 mediaIds：交付层解析成 MediaRef 事实进命令，回读响应携带 mediaIds")
    void publishWithMediaResolvesFacts() throws Exception {
        when(contents.publish(any(), any())).thenReturn(result(ContentStatus.PUBLISHED));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(),
                realAuthor(), List.of(V2ContentEndpointHarness.signedMedia()), ContentStatus.PUBLISHED));
        when(mediaAccess.requireForumImages(anyLong(), any(), eq(List.of(MEDIA))))
                .thenReturn(List.of(new MediaRef(new MediaRef.PublicMediaId(MEDIA.value()), MediaRef.Kind.IMAGE,
                        2048L, null)));

        mvc.perform(post("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "publish-20260301-m3d4i5")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"body\":\"带图\",\"mediaIds\":[\"" + MEDIA.value() + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mediaIds[0]").value(MEDIA.value()));

        ArgumentCaptor<ContentCommands.Publish> cmd = ArgumentCaptor.forClass(ContentCommands.Publish.class);
        verify(contents).publish(any(), cmd.capture());
        assertThat(cmd.getValue().media()).hasSize(1);
        assertThat(cmd.getValue().media().get(0).mediaId().value()).isEqualTo(MEDIA.value());
        assertThat(cmd.getValue().media().get(0).kind()).isEqualTo(MediaRef.Kind.IMAGE);
        assertThat(cmd.getValue().media().get(0).sizeBytes()).isEqualTo(2048L);
        // 租户取服务端上下文，归属判定面不由请求体决定
        verify(mediaAccess).requireForumImages(eq(TENANT_A), any(), eq(List.of(MEDIA)));
    }

    @Test
    @DisplayName("POST /contents 引用他人的/不可用的媒体 → 400：媒体端口按存储事实逐条校验")
    void publishWithForeignMediaIs400() throws Exception {
        when(mediaAccess.requireForumImages(anyLong(), any(), any()))
                .thenThrow(ErrorCode.VALIDATION_FAILED.of("媒体不属于当前用户: " + MEDIA.value()));

        mvc.perform(post("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "publish-20260301-m3d4i6")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"body\":\"借图\",\"mediaIds\":[\"" + MEDIA.value() + "\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("POST /contents 超过 9 个媒体 → 400：上限由契约与交付层双重钳制")
    void publishWithTooManyMediaIs400() throws Exception {
        String ids = java.util.stream.IntStream.rangeClosed(1, 10)
                .mapToObj(i -> "\"" + PublicId.random().value() + "\"")
                .reduce((a, b) -> a + "," + b).orElseThrow();

        mvc.perform(post("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "publish-20260301-m3d4i7")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"body\":\"九图之上\",\"mediaIds\":[" + ids + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(mediaAccess);
    }

    @Test
    @DisplayName("PATCH /contents/{id} mediaIds 缺席=保留原媒体，空数组=显式清空")
    void editMediaSemantics() throws Exception {
        when(contents.edit(any(), any(), any(), any())).thenReturn(result(ContentStatus.PUBLISHED));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(),
                realAuthor(), List.of(), ContentStatus.PUBLISHED));

        // 空数组 → Edit 携带空表（领域按“清空”处理），而不是 null（“不改写”）。
        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-20260301-c1e2a3")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"mediaIds\":[]}"))
                .andExpect(status().isOk());

        ArgumentCaptor<ContentCommands.Edit> edit = ArgumentCaptor.forClass(ContentCommands.Edit.class);
        verify(contents).edit(any(), any(), edit.capture(), any());
        assertThat(edit.getValue().media()).isNotNull().isEmpty();
        verifyNoInteractions(mediaAccess);
    }

    @Test
    @DisplayName("PATCH /contents/{id} mediaIds 缺席 → Edit.media()==null（领域按“不改写”保留原媒体），绝不映射成空表")
    void editWithoutMediaIdsKeepsOriginalMedia() throws Exception {
        when(contents.edit(any(), any(), any(), any())).thenReturn(result(ContentStatus.PUBLISHED));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(),
                realAuthor(), List.of(), ContentStatus.PUBLISHED));

        // 只改标题的 PATCH：mediaIds 缺席必须以 null 进命令——若被映射成空表，
        // 领域会把“保留”执行成“清空”，一次改标题就抹掉整组配图。
        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-20260301-d2e3f4")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"title\":\"新标题\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<ContentCommands.Edit> edit = ArgumentCaptor.forClass(ContentCommands.Edit.class);
        verify(contents).edit(any(), any(), edit.capture(), any());
        assertThat(edit.getValue().media()).isNull();
        assertThat(edit.getValue().title()).isEqualTo("新标题");
        verifyNoInteractions(mediaAccess);
    }

    @Test
    @DisplayName("PATCH /contents/{id} 带非空 mediaIds → 交付层解析成 MediaRef 事实进命令")
    void editWithMediaIdsResolvesFacts() throws Exception {
        when(contents.edit(any(), any(), any(), any())).thenReturn(result(ContentStatus.PUBLISHED));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(),
                realAuthor(), List.of(), ContentStatus.PUBLISHED));
        when(mediaAccess.requireForumImages(anyLong(), any(), eq(List.of(MEDIA))))
                .thenReturn(List.of(new MediaRef(new MediaRef.PublicMediaId(MEDIA.value()), MediaRef.Kind.IMAGE,
                        1024L, null)));

        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-20260301-e3f4a5")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"mediaIds\":[\"" + MEDIA.value() + "\"]}"))
                .andExpect(status().isOk());

        ArgumentCaptor<ContentCommands.Edit> edit = ArgumentCaptor.forClass(ContentCommands.Edit.class);
        verify(contents).edit(any(), any(), edit.capture(), any());
        assertThat(edit.getValue().media()).hasSize(1);
        verify(mediaAccess).requireForumImages(anyLong(), any(), eq(List.of(MEDIA)));
    }

    @Test
    @DisplayName("POST /contents 契约外字段 → 400：fail-on-unknown-properties 挡住 Mass Assignment")
    void publishRejectsUnknownField() throws Exception {
        mvc.perform(post("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "publish-20260301-x1y2z3")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"body\":\"多一个字段\",\"schoolId\":7}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("POST /contents 未认证 401")
    void publishRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/contents")
                        .header("Idempotency-Key", "publish-20260301-a1b2c3")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"body\":\"匿名尝试\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents);
    }

    // ------------------------------------------------------------------ PATCH /api/v2/contents/{id}

    @Test
    @DisplayName("PATCH /contents/{id}：正文改写后按同一读者快照回读详情")
    void editsContent() throws Exception {
        when(contents.edit(any(), any(), any(), anyLong())).thenReturn(result(ContentStatus.PUBLISHED));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(), realAuthor()));

        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-20260301-a1b2c3")
                        .contentType("application/json")
                        .content("{\"body\":\"改过的正文\",\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(CONTENT.value()))
                .andExpect(jsonPath("$.body").value(BODY_TEXT));

        ArgumentCaptor<ContentCommands.Edit> cmd = ArgumentCaptor.forClass(ContentCommands.Edit.class);
        verify(contents).edit(any(), eq(CONTENT), cmd.capture(), eq(1L));
        assertThat(cmd.getValue().body()).isEqualTo("改过的正文");
        assertThat(cmd.getValue().media()).isNull();
    }

    @Test
    @DisplayName("PATCH /contents/{id}：改状态 503、缺乐观锁 400，都不带进领域")
    void editRejectsUnsupportedFields() throws Exception {
        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-20260301-d3l4e5")
                        .contentType("application/json")
                        .content("{\"body\":\"正文\",\"state\":\"FOLDED\",\"expectedVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-20260301-d3l4e5")
                        .contentType("application/json")
                        .content("{\"body\":\"正文\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("PATCH /contents/{id} 未认证 401")
    void editRequiresAuthentication() throws Exception {
        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Idempotency-Key", "edit-20260301-a1b2c3")
                        .contentType("application/json")
                        .content("{\"body\":\"正文\",\"expectedVersion\":1}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents);
    }

    @Test
    void editRejectsNonPositiveExpectedVersion() throws Exception {
        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-version-zero-01")
                        .contentType("application/json")
                        .content("{\"body\":\"updated\",\"expectedVersion\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    // ------------------------------------------------------------------ DELETE /api/v2/contents/{id}

    @Test
    @DisplayName("DELETE /contents/{id} 204：软删与索引删除事件都在领域内，响应不带实体")
    void deletesContent() throws Exception {
        when(contents.delete(any(), any())).thenReturn(result(ContentStatus.DELETED));

        mvc.perform(delete("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "delete-20260301-a1b2c3"))
                .andExpect(status().isNoContent());

        ArgumentCaptor<CommandContext> ctx = ArgumentCaptor.forClass(CommandContext.class);
        verify(contents).delete(ctx.capture(), eq(CONTENT));
        assertThat(ctx.getValue().actorId()).isEqualTo(STUDENT);
    }

    @Test
    @DisplayName("DELETE /contents/{id}：缺幂等键 400、未认证 401")
    void deleteGuarded() throws Exception {
        mvc.perform(delete("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(delete("/api/v2/contents/" + CONTENT.value())
                        .header("Idempotency-Key", "delete-20260301-a1b2c3"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents);
    }

    // ------------------------------------------------------------------ POST /api/v2/contents/{id}/repost

    @Test
    @DisplayName("POST /contents/{id}/repost 201：源内容取路径 ID，附言进 Repost 命令")
    void repostsContent() throws Exception {
        when(contents.repost(any(), any())).thenReturn(result(ContentStatus.UNDER_REVIEW));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(), realAuthor()));

        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/repost")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "repost-20260301-a1b2")
                        .contentType("application/json")
                        .content("{\"rootContentId\":\"" + CONTENT.value() + "\",\"comment\":\"值得一看\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("POST"));

        ArgumentCaptor<ContentCommands.Repost> cmd = ArgumentCaptor.forClass(ContentCommands.Repost.class);
        verify(contents).repost(any(), cmd.capture());
        assertThat(cmd.getValue().sourceContentId()).isEqualTo(CONTENT);
        assertThat(cmd.getValue().note()).isEqualTo("值得一看");
    }

    @Test
    @DisplayName("POST /contents/{id}/repost：rootContentId 与路径背离 → 400")
    void repostRejectsDivergentSource() throws Exception {
        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/repost")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "repost-20260301-c3d4")
                        .contentType("application/json")
                        .content("{\"rootContentId\":\"" + PublicId.random().value() + "\",\"comment\":\"指鹿为马\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("POST /contents/{id}/repost 未认证 401")
    void repostRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/contents/" + CONTENT.value() + "/repost")
                        .header("Idempotency-Key", "repost-20260301-e5f6")
                        .contentType("application/json")
                        .content("{\"rootContentId\":\"" + CONTENT.value() + "\",\"comment\":\"匿名尝试\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents);
    }

    // ------------------------------------------------------------------ 标题
    //
    //  content.title 列自 V1 基线就在，契约三个位置也都声明了 title，此前服务端却在"收下即丢失"
    //  的口径下直接 503。以下几例钉住修好之后的交付面形状。

    @Test
    @DisplayName("POST /contents 带标题 → 201：标题进 Publish 命令，响应直出领域给的标题")
    void publishCarriesTitle() throws Exception {
        when(contents.publish(any(), any())).thenReturn(result(ContentStatus.UNDER_REVIEW));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(), realAuthor(),
                List.of(), ContentStatus.UNDER_REVIEW, TITLE));

        mvc.perform(post("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "publish-20260301-t1t2l3")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"title\":\"" + TITLE + "\",\"body\":\"第一条帖子\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value(TITLE));

        ArgumentCaptor<ContentCommands.Publish> cmd = ArgumentCaptor.forClass(ContentCommands.Publish.class);
        verify(contents).publish(any(), cmd.capture());
        assertThat(cmd.getValue().title()).isEqualTo(TITLE);
    }

    @Test
    @DisplayName("POST /contents 标题超契约 120 字 → 400，不进领域")
    void publishRejectsOverlongTitle() throws Exception {
        mvc.perform(post("/api/v2/contents")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "publish-20260301-o3v4l5")
                        .contentType("application/json")
                        .content("{\"kind\":\"POST\",\"title\":\"" + "题".repeat(121) + "\",\"body\":\"正文\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("GET /contents/{id} 命中策略：正文是占位文案，标题整个键缺席而不是空串")
    void deniedDetailOmitsTitle() throws Exception {
        when(outlets.detail(any(), any())).thenReturn(detail(CONTENT, deniedDetailProjection(), maskedAuthor(),
                List.of(), ContentStatus.PUBLISHED, null));

        mvc.perform(get("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessGranted").value(false))
                .andExpect(jsonPath("$.title").doesNotExist());
    }

    @Test
    @DisplayName("PATCH /contents/{id} 只改标题 → 200：body 以 null 进命令（不改写），标题进命令")
    void patchTitleOnlyKeepsBody() throws Exception {
        when(contents.edit(any(), any(), any(), anyLong())).thenReturn(result(ContentStatus.PUBLISHED));
        when(outlets.detailForReceipt(any(), any())).thenReturn(detail(CONTENT, allowedDetailProjection(), realAuthor(),
                List.of(), ContentStatus.PUBLISHED, "改名后的标题"));

        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-20260301-t6i7t8")
                        .contentType("application/json")
                        .content("{\"title\":\"改名后的标题\",\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("改名后的标题"));

        ArgumentCaptor<ContentCommands.Edit> cmd = ArgumentCaptor.forClass(ContentCommands.Edit.class);
        verify(contents).edit(any(), eq(CONTENT), cmd.capture(), eq(1L));
        assertThat(cmd.getValue().title()).isEqualTo("改名后的标题");
        assertThat(cmd.getValue().body()).isNull();
    }

    @Test
    @DisplayName("PATCH /contents/{id} 正文与标题都不给 → 400：空写不推进 revision")
    void patchWithoutAnyChangeIsRejected() throws Exception {
        mvc.perform(patch("/api/v2/contents/" + CONTENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "edit-20260301-n9u0v1")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("列表项映射直出标题：feed/列表与详情共用同一份视图映射")
    void listViewCarriesTitle() {
        assertThat(V2ContentController.viewOf(item(CONTENT, ContentType.POST, ContentStatus.PUBLISHED,
                realAuthor(), TITLE)).title()).isEqualTo(TITLE);
    }
}

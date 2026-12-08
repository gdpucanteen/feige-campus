package com.feige.v2.web.rest.social;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.SocialActorQueryPort;

/**
 * 用户目录读交付面：{@code GET /api/v2/users}（本校昵称前缀搜索）、
 * {@code GET /api/v2/users/{id}/profile}（公开主页资料）与
 * {@code POST /api/v2/users/{id}/reports}（用户举报）。
 *
 * <p>覆盖：搜索投影 + 游标透传；三档输入闸（缺参 400、空前缀/超长 400、非 UUIDv7 400）；
 * 公开资料只回昵称/认证/可用状态，跨校与不存在统一 404；
 * 举报理由 → 领域理由映射（ADVERTISEMENT→SPAM）；缺 Idempotency-Key 400；未认证 401；
 * 读不到目标时领域 RESOURCE_NOT_FOUND 出 404。
 */
@DisplayName("社交 · 用户目录与用户举报")
class V2UserDirectoryControllerTest {

    private static final PublicId FOUND = PublicId.random();
    private static final PublicId TARGET = PublicId.random();
    private static final PublicId REPORT_ID = PublicId.random();

    private SocialActorQueryPort actors;
    private ReportApplicationService reports;
    private MockMvc mvc;
    private final com.feige.v2.contracts.access.ActionDecisionPort actions = org.mockito.Mockito.mock();

    @BeforeEach
    void setUp() {
        actors = mock(SocialActorQueryPort.class);
        reports = mock(ReportApplicationService.class);
        mvc = V2SocialEndpointHarness.mvc(
                new V2UserDirectoryController(actors, reports, V2SocialEndpointHarness.profiles(), actions,
                        mock(com.feige.v2.social.application.UserBlockApplicationService.class)));
    }

    private static ReportApplicationService.Filing filing(Report.Status status) {
        Report report = Report.pending(REPORT_ID, TARGET, ReactionTargetType.USER,
                V2SocialEndpointHarness.TENANT_A, V2SocialEndpointHarness.STUDENT, Report.Reason.SPAM, null,
                V2SocialEndpointHarness.T0, false);
        Report shaped = status == Report.Status.PENDING ? report : report.folded(V2SocialEndpointHarness.T0);
        return new ReportApplicationService.Filing(shaped, false, 1L, false);
    }

    // ------------------------------------------------------------------ 搜索

    @Test
    @DisplayName("GET /users：前缀搜索命中本校用户，投影 userId/handle，游标与 hasMore 透传")
    void searchesUsersByPrefix() throws Exception {
        when(actors.searchByDisplayName(eq(V2SocialEndpointHarness.TENANT_A), eq("小"),
                eq(V2SocialEndpointHarness.STUDENT), isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(new AuthorSnapshot(FOUND, "小明",
                        V2SocialEndpointHarness.TENANT_A, VerificationStatus.VERIFIED, false)), "cursor-1", true));

        mvc.perform(get("/api/v2/users").param("query", " 小 ")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].userId").value(FOUND.value()))
                .andExpect(jsonPath("$.items[0].handle").value("小明"))
                .andExpect(jsonPath("$.nextCursor").value("cursor-1"))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("GET /users：空前缀与超长前缀都 400，不进端口")
    void rejectsBlankOrOverlongPrefix() throws Exception {
        mvc.perform(get("/api/v2/users").param("query", "   ")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v2/users").param("query", "x".repeat(65))
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(actors);
    }

    @Test
    @DisplayName("GET /users：缺 query 必填参数 → 400（不再落 500）")
    void missingRequiredQueryIsValidationFailed() throws Exception {
        mvc.perform(get("/api/v2/users").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(actors);
    }

    // ------------------------------------------------------------------ 公开资料

    @Test
    @DisplayName("GET /users/{id}/profile：回昵称/认证态/可用状态，跨校与不存在统一 404")
    void publicProfileReturnsOnlyPublicFacts() throws Exception {
        when(actors.findActor(TARGET)).thenReturn(java.util.Optional.of(new AuthorSnapshot(TARGET, "小明",
                V2SocialEndpointHarness.TENANT_A, VerificationStatus.VERIFIED, true)));

        mvc.perform(get("/api/v2/users/{id}/profile", TARGET.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(TARGET.value()))
                .andExpect(jsonPath("$.handle").value("小明"))
                .andExpect(jsonPath("$.verification").value("VERIFIED"))
                .andExpect(jsonPath("$.verified").value(true))
                .andExpect(jsonPath("$.disabled").value(true))
                .andExpect(jsonPath("$.avatarUrl").doesNotExist())
                .andExpect(jsonPath("$.bio").doesNotExist())
                .andExpect(jsonPath("$.phone").doesNotExist())
                .andExpect(jsonPath("$.schoolId").doesNotExist());

        when(actors.findActor(TARGET)).thenReturn(java.util.Optional.of(new AuthorSnapshot(TARGET, "别校用户",
                V2SocialEndpointHarness.TENANT_A + 1, VerificationStatus.VERIFIED, false)));
        mvc.perform(get("/api/v2/users/{id}/profile", TARGET.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        when(actors.findActor(TARGET)).thenReturn(java.util.Optional.empty());
        mvc.perform(get("/api/v2/users/{id}/profile", TARGET.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /users/{id}/profile：非 UUIDv7 400；未认证 401")
    void publicProfileRejectsBadIdAndAnonymous() throws Exception {
        mvc.perform(get("/api/v2/users/{id}/profile", "not-a-uuid")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v2/users/{id}/profile", TARGET.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(actors);
    }

    // ------------------------------------------------------------------ 举报

    @Test
    @DisplayName("POST /users/{id}/reports：201，reason 词汇映射到领域理由，回执状态 RECEIVED")
    void reportsUser() throws Exception {
        when(reports.file(any(), eq(TARGET), eq(ReactionTargetType.USER), eq(Report.Reason.SPAM), any()))
                .thenReturn(filing(Report.Status.PENDING));

        mvc.perform(post("/api/v2/users/{id}/reports", TARGET.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"ADVERTISEMENT\",\"detail\":\"刷屏广告\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reportId").value(REPORT_ID.value()))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"));
    }

    @Test
    @DisplayName("POST /users/{id}/reports：缺 Idempotency-Key → 400；非 UUIDv7 → 400")
    void writeRequiresKeyAndValidId() throws Exception {
        mvc.perform(post("/api/v2/users/{id}/reports", TARGET.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"SPAM\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/users/{id}/reports", "not-a-uuid")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"SPAM\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(reports);
    }

    @Test
    @DisplayName("POST /users/{id}/reports：目标不存在 → 领域 RESOURCE_NOT_FOUND 出 404")
    void reportingMissingUserIsNotFound() throws Exception {
        when(reports.file(any(), eq(TARGET), eq(ReactionTargetType.USER), any(), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在"));

        mvc.perform(post("/api/v2/users/{id}/reports", TARGET.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"ADVERTISEMENT\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("POST /users/{id}/reports：契约外的理由词汇被 Jackson 拒成 400，不进服务")
    void outOfContractReasonIsRejected() throws Exception {
        mvc.perform(post("/api/v2/users/{id}/reports", TARGET.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"SPAM\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(reports);
    }

    @Test
    @DisplayName("未认证：两条路由都 401 TENANT_CONTEXT_MISSING，不进 Controller")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/users").param("query", "小"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(post("/api/v2/users/{id}/reports", TARGET.value())
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"SPAM\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(reports);
    }
    @Test
    void directoryRestrictionPreventsSearchBeforeReadingNames() throws Exception {
        org.mockito.Mockito.doThrow(com.feige.v2.kernel.error.ErrorCode.SCHOOL_ACTION_DENIED.of("本校暂停选人"))
                .when(actions).require(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.isNull(),
                        org.mockito.ArgumentMatchers.isNull(),
                        org.mockito.ArgumentMatchers.eq(com.feige.v2.contracts.access.BusinessAction.DIRECTORY_SEARCH));
        mvc.perform(get("/api/v2/users").param("query", "张").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SCHOOL_ACTION_DENIED"));
        org.mockito.Mockito.verifyNoInteractions(actors);
    }
}

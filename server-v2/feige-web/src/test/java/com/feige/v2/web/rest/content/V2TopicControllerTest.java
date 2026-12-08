package com.feige.v2.web.rest.content;

import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.content.application.TopicQueryService;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.TopicQueryPort;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 话题读交付面：{@code GET /api/v2/topics}（广场）与 {@code GET /api/v2/topics/{id}/contents}（话题流）。
 *
 * <p>本类不新增任何策略判断——话题 404 与分页口径都在 {@link TopicQueryService}；
 * 话题流复用 feed 的内容视图。覆盖：两路由投影 + 游标透传、非 UUIDv7 400、未认证 401、
 * 话题不存在 404。
 */
@DisplayName("内容 · 话题读交付面")
class V2TopicControllerTest {

    private static final PublicId TOPIC_ID = PublicId.random();
    private static final PublicId CONTENT_ID = PublicId.random();

    private TopicQueryService topics;
    private MockMvc mvc;
    private final ActionDecisionPort actions = mock(ActionDecisionPort.class);

    @BeforeEach
    void setUp() {
        topics = mock(TopicQueryService.class);
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(V2ContentEndpointHarness.snapshot());
        mvc = V2ContentEndpointHarness.mvc(new V2TopicController(topics, profiles, actions),
                V2ContentEndpointHarness.tenants());
    }

    @Test
    void schoolRuleProtectsNavigation() throws Exception {
        when(topics.listTopics(eq(V2ContentEndpointHarness.TENANT_A), org.mockito.ArgumentMatchers.isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(), null, false));
        org.mockito.Mockito.doThrow(com.feige.v2.kernel.error.ErrorCode.SCHOOL_ACTION_DENIED.of("school rule"))
                .when(actions).require(any(), org.mockito.ArgumentMatchers.isNull(),
                        org.mockito.ArgumentMatchers.isNull(), eq(BusinessAction.FORUM_TOPIC_READ));
        mvc.perform(get("/api/v2/topics").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHOOL_ACTION_DENIED"));
        verifyNoInteractions(topics);
    }

    @Test
    @DisplayName("GET /topics：投影 id/name/contentCount，游标与 hasMore 透传")
    void listsTopics() throws Exception {
        when(topics.listTopics(eq(V2ContentEndpointHarness.TENANT_A), eq("cur-0"), eq(20)))
                .thenReturn(new CursorPage<>(List.of(new TopicQueryPort.TopicSummary(TOPIC_ID, "校园二手",
                        12L, V2ContentEndpointHarness.T0)), "cur-1", true));

        mvc.perform(get("/api/v2/topics").param("cursor", "cur-0")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(TOPIC_ID.value()))
                .andExpect(jsonPath("$.items[0].name").value("校园二手"))
                .andExpect(jsonPath("$.items[0].contentCount").value(12))
                .andExpect(jsonPath("$.nextCursor").value("cur-1"))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("GET /topics/{id}/contents：与 feed 同口径的内容分页，游标透传")
    void listsTopicContents() throws Exception {
        when(topics.topicFeed(any(), eq(V2ContentEndpointHarness.TENANT_A), eq(TOPIC_ID), eq("cur-0"), eq(20)))
                .thenReturn(new CursorPage<>(List.of(V2ContentEndpointHarness.item(CONTENT_ID,
                        ContentType.POST, ContentStatus.PUBLISHED, V2ContentEndpointHarness.realAuthor())),
                        "cur-1", false));

        mvc.perform(get("/api/v2/topics/{id}/contents", TOPIC_ID.value()).param("cursor", "cur-0")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(CONTENT_ID.value()))
                .andExpect(jsonPath("$.nextCursor").value("cur-1"))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    @DisplayName("非 UUIDv7 话题 ID → 400；未认证 → 401，都不进服务")
    void edgeGuards() throws Exception {
        mvc.perform(get("/api/v2/topics/{id}/contents", "not-a-uuid")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v2/topics"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(topics);
    }

    @Test
    @DisplayName("话题不存在：领域 RESOURCE_NOT_FOUND 出 404")
    void missingTopicIsNotFound() throws Exception {
        when(topics.topicFeed(any(), eq(V2ContentEndpointHarness.TENANT_A), eq(TOPIC_ID), any(), any(Integer.class)))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND.of("话题不存在"));

        mvc.perform(get("/api/v2/topics/{id}/contents", TOPIC_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}

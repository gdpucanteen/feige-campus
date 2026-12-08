package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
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
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.content.application.TopicQueryService;
import com.feige.v2.content.port.TopicQueryPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;

/**
 * 管理端话题维护：{@code POST /api/v2/admin/topics}（幂等创建）、{@code GET /api/v2/admin/topics}
 * （全集列表）、{@code PATCH /topics/{id}}（改名，2026-10-24）与 {@code DELETE /topics/{id}?reason=}
 * （停用软删除，理由必填）。
 *
 * <p>覆盖：创建回执（created=true/false 幂等重放）、列表投影 + 游标透传、改名回执与审计动作码、
 * 停用回执（archived 双态）与"无理由 400 不进服务"、非管理角色 403、未认证 401。
 * admin-token = 101 校 SCHOOL_ADMIN。
 */
@DisplayName("管理端 · 话题维护")
class V2AdminTopicControllerTest {

    private static final PublicId TOPIC_ID = PublicId.random();

    private TopicQueryService topics;
    private AdminAuditService audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        topics = mock(TopicQueryService.class);
        audit = mock(AdminAuditService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminTopicController(topics, audit), V2AdminEndpointHarness.tenants());
    }

    private static TopicQueryService.TopicCreateResult result(boolean created) {
        return new TopicQueryService.TopicCreateResult(
                new TopicQueryPort.TopicSummary(TOPIC_ID, "校园二手", 0L, V2AdminEndpointHarness.T0), created);
    }

    @Test
    @DisplayName("POST /admin/topics：创建成功回执 topic + created=true")
    void createsTopic() throws Exception {
        when(topics.createTopic(eq(V2AdminEndpointHarness.TENANT_A), eq("校园二手"))).thenReturn(result(true));

        mvc.perform(post("/api/v2/admin/topics")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"校园二手\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.topic.id").value(TOPIC_ID.value()))
                .andExpect(jsonPath("$.topic.name").value("校园二手"))
                .andExpect(jsonPath("$.topic.contentCount").value(0))
                .andExpect(jsonPath("$.created").value(true));
        // 契约 description 一直声称创建写审计：回执之外还必须落一行 TOPIC_CREATE
        verify(audit).record(any(), eq(AdminAuditService.SensitiveAction.TOPIC_CREATE), eq("topic"),
                eq(TOPIC_ID), any(), isNull(), isNull(), any(), any(), any());
    }

    @Test
    @DisplayName("POST /admin/topics：同名 ACTIVE 已存在 → created=false（幂等重放，非错误）")
    void replayedCreateIsIdempotent() throws Exception {
        when(topics.createTopic(eq(V2AdminEndpointHarness.TENANT_A), any())).thenReturn(result(false));

        mvc.perform(post("/api/v2/admin/topics")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"校园二手\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.topic.id").value(TOPIC_ID.value()));
    }

    @Test
    @DisplayName("GET /admin/topics：与客户端广场同投影，游标与 hasMore 透传")
    void listsTopics() throws Exception {
        when(topics.listTopics(eq(V2AdminEndpointHarness.TENANT_A), isNull(), eq(50)))
                .thenReturn(new CursorPage<>(List.of(new TopicQueryPort.TopicSummary(TOPIC_ID, "校园二手", 7L,
                        V2AdminEndpointHarness.T0)), "cur-1", true));

        mvc.perform(get("/api/v2/admin/topics").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(TOPIC_ID.value()))
                .andExpect(jsonPath("$.items[0].contentCount").value(7))
                .andExpect(jsonPath("$.nextCursor").value("cur-1"))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("PATCH /admin/topics/{id}：改名回执 + TOPIC_RENAME 审计")
    void renamesTopic() throws Exception {
        PublicId before = PublicId.random();
        when(topics.topicDetail(V2AdminEndpointHarness.TENANT_A, TOPIC_ID))
                .thenReturn(new TopicQueryPort.TopicSummary(TOPIC_ID, "旧名", 3L, V2AdminEndpointHarness.T0));
        when(topics.renameTopic(eq(V2AdminEndpointHarness.TENANT_A), eq(TOPIC_ID), eq("新名")))
                .thenReturn(new TopicQueryPort.TopicSummary(TOPIC_ID, "新名", 3L, V2AdminEndpointHarness.T0));

        mvc.perform(patch("/api/v2/admin/topics/" + TOPIC_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"新名\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.topic.name").value("新名"));
        verify(audit).record(any(), eq(AdminAuditService.SensitiveAction.TOPIC_RENAME), eq("topic"),
                eq(TOPIC_ID), any(), isNull(), eq("旧名"), eq("新名"), any(), any());
    }

    @Test
    @DisplayName("DELETE /admin/topics/{id}：理由必填；无理由 400 不进服务")
    void archiveRequiresReason() throws Exception {
        mvc.perform(delete("/api/v2/admin/topics/" + TOPIC_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(topics);
    }

    @Test
    @DisplayName("DELETE /admin/topics/{id}：理由超过契约上限 512 → 400 不进服务（审计不留超长段）")
    void archiveRejectsOverlongReason() throws Exception {
        mvc.perform(delete("/api/v2/admin/topics/" + TOPIC_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .queryParam("reason", "长".repeat(513)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(topics);
    }

    @Test
    @DisplayName("DELETE /admin/topics/{id}：停用回执 archived 双态 + TOPIC_ARCHIVE 审计")
    void archivesTopic() throws Exception {
        when(topics.topicDetail(V2AdminEndpointHarness.TENANT_A, TOPIC_ID))
                .thenReturn(new TopicQueryPort.TopicSummary(TOPIC_ID, "旧名", 3L, V2AdminEndpointHarness.T0));
        when(topics.archiveTopic(V2AdminEndpointHarness.TENANT_A, TOPIC_ID)).thenReturn(true);

        mvc.perform(delete("/api/v2/admin/topics/" + TOPIC_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .queryParam("reason", "话题已重复"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.topic.name").value("旧名"))
                .andExpect(jsonPath("$.archived").value(true));
        verify(audit).record(any(), eq(AdminAuditService.SensitiveAction.TOPIC_ARCHIVE), eq("topic"),
                eq(TOPIC_ID), eq("话题已重复"), isNull(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("非管理角色 403；未认证 401；空名 400，都不进服务")
    void authorizationAndValidationBoundaries() throws Exception {
        mvc.perform(get("/api/v2/admin/topics").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v2/admin/topics"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(post("/api/v2/admin/topics")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"name\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(topics);
    }
}

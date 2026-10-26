package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.social.application.DirectMessageGovernanceService;
import com.feige.v2.social.port.DirectMessageAdminReadPort;

/**
 * 私信治理查看（2026-10-24）的交付面行为：<b>查看即审计</b>——理由必填、一次查看一行
 * {@code DM_CONVERSATIONS_VIEW}/{@code DM_CHAT_VIEW} 操作审计；学生令牌不得进入；理由缺失/过短
 * 400 且不落审计。三重绑定（租户/会话/参与者）在 {@code DirectMessageGovernanceServiceTest} 验收。
 */
@DisplayName("管理端私信治理：按用户查会话 / 按会话读正文")
class V2AdminDirectMessageControllerTest {

    private static final PublicId TARGET = PublicId.random();
    private static final PublicId CONVERSATION = PublicId.random();
    private static final PublicId PEER = PublicId.random();
    private static final Instant SENT_AT = Instant.parse("2026-10-24T08:00:00Z");

    private DirectMessageGovernanceService governance;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        governance = mock(DirectMessageGovernanceService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminDirectMessageController(governance,
                        V2AdminEndpointHarness.adminAudit(audit)),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET dm-conversations：治理视角会话列表 + 一行 DM_CONVERSATIONS_VIEW 审计（理由随行）")
    void listsConversationsWithAudit() throws Exception {
        when(governance.conversationsOf(eq(V2AdminEndpointHarness.TENANT_A), eq(TARGET), any(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(conversationRow()), null, false));

        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-conversations")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "客诉取证：举报骚扰"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].conversationId").value(CONVERSATION.value()))
                .andExpect(jsonPath("$.items[0].counterpartId").value(PEER.value()))
                .andExpect(jsonPath("$.items[0].pendingRequest").value(true))
                .andExpect(jsonPath("$.items[0].requestHidden").value(false))
                .andExpect(jsonPath("$.items[0].targetIsOpener").value(true))
                .andExpect(jsonPath("$.hasMore").value(false));

        assertThat(audit.appended).as("查看即审计：恰好一行").hasSize(1);
        var entry = audit.appended.get(0);
        assertThat(entry.action()).isEqualTo("DM_CONVERSATIONS_VIEW");
        assertThat(entry.targetType()).isEqualTo("account");
        assertThat(entry.targetId()).isEqualTo(TARGET);
        assertThat(entry.reason()).isEqualTo("客诉取证：举报骚扰");
    }

    @Test
    @DisplayName("GET dm-messages：正文按时间正序 + 一行 DM_CHAT_VIEW 审计")
    void readsMessagesWithAudit() throws Exception {
        when(governance.messagesOf(V2AdminEndpointHarness.TENANT_A, TARGET, CONVERSATION, 200))
                .thenReturn(List.of(message("正文", null), destroyedMessage()));

        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-messages")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "客诉取证：举报骚扰")
                        .param("conversationId", CONVERSATION.value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].body").value("正文"))
                .andExpect(jsonPath("$.items[0].contentState").value("ACTIVE"))
                .andExpect(jsonPath("$.items[1].body").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.items[1].destroyedAt").value("2026-10-25T08:00:00Z"));

        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action()).isEqualTo("DM_CHAT_VIEW");
        assertThat(audit.appended.get(0).targetType()).isEqualTo("dm_conversation");
        assertThat(audit.appended.get(0).targetId()).isEqualTo(CONVERSATION);
    }

    @Test
    @DisplayName("理由必填：缺失/不足 2 字 400，且不落任何审计行")
    void reasonIsRequired() throws Exception {
        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-conversations")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-conversations")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "x"))
                .andExpect(status().isBadRequest());

        assertThat(audit.appended).as("拒绝路径不得产生审计行").isEmpty();
        verifyNoInteractions(governance);
    }

    @Test
    @DisplayName("学生令牌不得进入治理入口（403），不落审计")
    void studentTokenIsForbidden() throws Exception {
        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-conversations")
                        .header("Authorization", "Bearer student-token")
                        .param("reason", "客诉取证：举报骚扰"))
                .andExpect(status().isForbidden());

        assertThat(audit.appended).isEmpty();
        verifyNoInteractions(governance);
    }

    @Test
    @DisplayName("accountId / conversationId 非法 UUIDv7：400")
    void invalidIdsAreRejected() throws Exception {
        mvc.perform(get("/api/v2/admin/users/not-a-uuid/dm-conversations")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "客诉取证：举报骚扰"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-messages")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "客诉取证：举报骚扰")
                        .param("conversationId", "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ 替身数据

    private static DirectMessageGovernanceService.GovernanceConversation conversationRow() {
        return new DirectMessageGovernanceService.GovernanceConversation(CONVERSATION, PEER, true, false,
                true, SENT_AT, SENT_AT.minusSeconds(3600));
    }

    private static DirectMessageAdminReadPort.Message message(String body, Instant destroyedAt) {
        return new DirectMessageAdminReadPort.Message(PublicId.random(), TARGET, body, SENT_AT, null,
                "ACTIVE", false, destroyedAt);
    }

    private static DirectMessageAdminReadPort.Message destroyedMessage() {
        return new DirectMessageAdminReadPort.Message(PublicId.random(), PEER, null, SENT_AT, SENT_AT,
                "DESTROYED", false, Instant.parse("2026-10-25T08:00:00Z"));
    }
}

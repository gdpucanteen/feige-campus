package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.kernel.id.PublicId;

/**
 * 通用账号/会话自由选择器必须 fail closed；学生令牌仍由管理端入口统一拒绝。
 */
@DisplayName("管理端私信治理：按用户查会话 / 按会话读正文")
class V2AdminDirectMessageControllerTest {

    private static final PublicId TARGET = PublicId.random();
    private static final PublicId CONVERSATION = PublicId.random();

    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        audit = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminDirectMessageController(),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("通用账号私信浏览已关闭：正文必须从具体举报案件进入")
    void genericAccountConversationBrowsingIsDenied() throws Exception {
        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-conversations")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "客诉取证"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-messages")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "客诉取证")
                        .param("conversationId", CONVERSATION.value()))
                .andExpect(status().isForbidden());

        assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("学生令牌不得进入治理入口（403），不落审计")
    void studentTokenIsForbidden() throws Exception {
        mvc.perform(get("/api/v2/admin/users/" + TARGET.value() + "/dm-conversations")
                        .header("Authorization", "Bearer student-token")
                        .param("reason", "客诉取证：举报骚扰"))
                .andExpect(status().isForbidden());

        assertThat(audit.appended).isEmpty();
    }

    // ------------------------------------------------------------------ 替身数据

}

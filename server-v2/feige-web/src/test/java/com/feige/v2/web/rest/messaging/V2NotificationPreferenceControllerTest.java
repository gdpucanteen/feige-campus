package com.feige.v2.web.rest.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.feige.v2.platform.notification.NotificationApplicationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 退订偏好交付面（论坛 B9）：GET 投影当前集合、PUT 全量替换委托服务内值域判定、
 * 缺 mutedKinds 字段 400。值域红线（不可退订类型拒绝）在
 * {@link com.feige.v2.platform.notification.NotificationMutePreferenceTest} 判定，此处不重复。
 */
@DisplayName("通知退订偏好的 REST 交付面")
class V2NotificationPreferenceControllerTest {

    private NotificationApplicationService preferences;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        preferences = org.mockito.Mockito.mock(NotificationApplicationService.class);
        mvc = V2MessagingEndpointHarness.mvc(new V2NotificationPreferenceController(preferences));
    }

    @Test
    @DisplayName("GET 投影当前退订集合（固定顺序，服务层保证）")
    void getProjectsMutedKinds() throws Exception {
        when(preferences.mutedKindsOf(V2MessagingEndpointHarness.STUDENT))
                .thenReturn(List.of("COMMENT", "FOLLOW"));
        mvc.perform(get("/api/v2/notification-preferences")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mutedKinds.length()").value(2))
                .andExpect(jsonPath("$.mutedKinds[0]").value("COMMENT"))
                .andExpect(jsonPath("$.mutedKinds[1]").value("FOLLOW"));
    }

    @Test
    @DisplayName("PUT 全量替换：提交集合原样委托服务，响应用保存后的投影")
    void putDelegatesFullSet() throws Exception {
        when(preferences.mutedKindsOf(V2MessagingEndpointHarness.STUDENT))
                .thenReturn(List.of("LIKE", "MENTION"));
        mvc.perform(put("/api/v2/notification-preferences")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"mutedKinds\":[\"MENTION\",\"LIKE\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mutedKinds.length()").value(2));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass((Class) List.class);
        verify(preferences).updateMutedKinds(org.mockito.ArgumentMatchers.eq(V2MessagingEndpointHarness.STUDENT),
                captor.capture());
        assertThat(captor.getValue()).containsExactlyInAnyOrder("MENTION", "LIKE");
    }

    @Test
    @DisplayName("PUT 缺 mutedKinds 字段 → 400（全量替换语义不接受空体）")
    void putWithoutKindsRejected() throws Exception {
        mvc.perform(put("/api/v2/notification-preferences")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("未认证 → 401")
    void unauthenticatedRejected() throws Exception {
        mvc.perform(get("/api/v2/notification-preferences"))
                .andExpect(status().isUnauthorized());
    }
}

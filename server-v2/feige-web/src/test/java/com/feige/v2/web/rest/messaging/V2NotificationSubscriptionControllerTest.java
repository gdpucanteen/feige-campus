package com.feige.v2.web.rest.messaging;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.feige.v2.platform.port.NotificationChannelConfigPort;
import com.feige.v2.platform.port.NotificationChannelConfigPort.ChannelFlags;
import com.feige.v2.platform.port.NotificationChannelConfigPort.ConfigView;
import com.feige.v2.platform.port.NotificationChannelConfigPort.FieldMapping;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 用户可读订阅模板配置（M2-2）：只发"订阅渠道已启用 + 模板非空"的 kind。
 *
 * <p>此前客户端硬编码空串占位，管理端配置永远到不了小程序；本用例锁住三个排除条件
 * （渠道未启用、模板空白、以及未登录），防止把管理端配置重新变成"填了也不生效"。
 */
@DisplayName("订阅模板配置交付面")
class V2NotificationSubscriptionControllerTest {

    private final NotificationChannelConfigPort config = mock(NotificationChannelConfigPort.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2MessagingEndpointHarness.mvc(new V2NotificationSubscriptionController(config));
    }

    @Test
    @DisplayName("GET /notification-subscriptions：只下发启用订阅且有模板的 kind")
    void listsOnlyEnabledConfiguredTemplates() throws Exception {
        when(config.listAll()).thenReturn(List.of(
                view("TRADE_ORDER", "tmpl-trade-1", true),
                view("SOCIAL_COMMENT", "tmpl-social-1", false),
                view("ERRAND_ACCEPTED", "   ", true),
                view("SOCIAL_INTERACTION", null, true)));

        mvc.perform(get("/api/v2/notification-subscriptions")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].kind").value("TRADE_ORDER"))
                .andExpect(jsonPath("$.items[0].subscribeTemplateId").value("tmpl-trade-1"));
    }

    @Test
    @DisplayName("未认证 ⇒ 401，不泄漏任何模板配置")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/notification-subscriptions"))
                .andExpect(status().isUnauthorized());
    }

    private static ConfigView view(String kind, String template, boolean subscribeEnabled) {
        return new ConfigView(kind, template, null, null,
                new ChannelFlags(subscribeEnabled, false, true), FieldMapping.defaults(), "admin",
                V2MessagingEndpointHarness.T0);
    }
}

package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.port.NotificationChannelConfigPort;
import com.feige.v2.platform.port.OperationAuditGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/** 管理端通知渠道配置：保存成功必须写 operation_audit（旧实现只在注释里声称双轨，实际无审计）。 */
@DisplayName("管理端 · 通知渠道配置")
class V2AdminNotificationChannelsControllerTest {

    private static final Instant T0 = Instant.parse("2026-12-20T08:00:00Z");
    private static final String KIND = "REMINDER_APPROVAL";

    private NotificationChannelConfigPort config;
    private V2AdminEndpointHarness.RecordingAudit auditGateway;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        config = mock(NotificationChannelConfigPort.class);
        auditGateway = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminNotificationChannelsController(config,
                        V2AdminEndpointHarness.adminAudit(auditGateway)),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("PUT 保存成功：落 NOTIFICATION_CHANNELS_UPDATE 审计行（含 kind/前后开关摘要，不记模板秘密）")
    void updateWritesOperationAudit() throws Exception {
        var before = new NotificationChannelConfigPort.ConfigView(KIND, "", "", "",
                new NotificationChannelConfigPort.ChannelFlags(false, false, true),
                NotificationChannelConfigPort.FieldMapping.defaults(), "system", T0);
        var after = new NotificationChannelConfigPort.ConfigView(KIND, "tpl-sub", "", "",
                new NotificationChannelConfigPort.ChannelFlags(true, false, true),
                NotificationChannelConfigPort.FieldMapping.defaults(),
                V2AdminEndpointHarness.ADMIN.value(), T0);
        when(config.findByKind(KIND)).thenReturn(Optional.of(before), Optional.of(after));

        mvc.perform(put("/api/v2/admin/notification-channels/" + KIND)
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"subscribeTemplateId\":\"tpl-sub\",\"officialTemplateId\":\"\","
                                + "\"routeTemplate\":\"\","
                                + "\"channelFlagsJson\":\"{\\\"subscribe\\\":true,\\\"official\\\":false,\\\"inApp\\\":true}\","
                                + "\"fieldMappingJson\":\"{\\\"title\\\":\\\"thing1\\\",\\\"body\\\":\\\"thing2\\\"}\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saved.kind").value(KIND))
                .andExpect(jsonPath("$.saved.subscribe").value(true));

        verify(config).upsert(KIND, "tpl-sub", "", "", 
                "{\"subscribe\":true,\"official\":false,\"inApp\":true}",
                "{\"title\":\"thing1\",\"body\":\"thing2\"}",
                V2AdminEndpointHarness.ADMIN.value());
        assertThat(auditGateway.appended).hasSize(1);
        OperationAuditGateway.OperationAuditEntry entry = auditGateway.appended.get(0);
        assertThat(entry.action()).isEqualTo(AdminAuditService.SensitiveAction.NOTIFICATION_CHANNELS_UPDATE.name());
        assertThat(entry.targetType()).isEqualTo("notification_channel_config");
        assertThat(entry.beforeSummary()).contains("kind=" + KIND, "subscribe=false");
        assertThat(entry.afterSummary()).contains("kind=" + KIND, "subscribe=true", "inApp=true");
    }
}

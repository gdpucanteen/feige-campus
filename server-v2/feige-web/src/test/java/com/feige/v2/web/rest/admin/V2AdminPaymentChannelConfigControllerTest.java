package com.feige.v2.web.rest.admin;

import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.config.PaymentChannelConfigManager;
import com.feige.v2.money.config.RuntimeChannelRegistry;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.port.OperationAuditGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 凭据保险柜交付面钉子：状态脱敏（无材料形态）、保存/启停双录审计（只记渠道与版本）、
 * 未知渠道 400、平台级角色闸由拦截器持有（此处钉控制器自身的 administrator 闸与形状）。
 */
class V2AdminPaymentChannelConfigControllerTest {

    private PaymentChannelConfigManager vault;
    private AdminAuditService adminAudit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        vault = mock(PaymentChannelConfigManager.class);
        adminAudit = mock(AdminAuditService.class);
        when(adminAudit.record(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> OperationAuditGateway.OperationAuditEntry.of(
                        PublicId.random(), 0L, PublicId.random(),
                        com.feige.v2.contracts.tenant.ActorRole.PLATFORM_ADMIN,
                        "PAYMENT_CONFIG_SAVE", "payment_channel_config", null, "reason",
                        null, null, java.time.Instant.EPOCH));
        mvc = V2AdminEndpointHarness.mvc(new V2AdminPaymentChannelConfigController(vault, adminAudit),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET runtime：脱敏行（渠道/来源过出参闸），无任何材料形态")
    void runtimeStatusIsMasked() throws Exception {
        // 机密字段恒 null（HashMap 允许 null；Map.of 不允许——正是实现层的语义约定）。
        java.util.Map<String, String> wechatFields = new java.util.LinkedHashMap<>();
        wechatFields.put("appId", "****xpid");
        wechatFields.put("merchantPrivateKeyPem", null);
        when(vault.status()).thenReturn(new PaymentChannelConfigManager.RuntimeChannelStatus(List.of(
                new PaymentChannelConfigManager.RuntimeChannelStatus.StatusRow(
                        PaymentChannel.WECHAT, true, RuntimeChannelRegistry.Source.DB, true, null,
                        wechatFields),
                new PaymentChannelConfigManager.RuntimeChannelStatus.StatusRow(
                        PaymentChannel.TIANQUE, false, RuntimeChannelRegistry.Source.ENV, false,
                        "保险柜密文解密失败：测试", Map.of()))));

        mvc.perform(get("/api/v2/admin/settings/payment-channels/runtime")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].channel").value("WECHAT"))
                .andExpect(jsonPath("$.items[0].source").value("DB"))
                .andExpect(jsonPath("$.items[0].enabled").value(true))
                .andExpect(jsonPath("$.items[0].maskedFields.appId").value("****xpid"))
                .andExpect(jsonPath("$.items[1].channel").value("TIANQUE"))
                .andExpect(jsonPath("$.items[1].decryptFailure").isNotEmpty());
    }

    @Test
    @DisplayName("PUT config：材料进管理面、回执脱敏；审计只记渠道与版本（不进材料）")
    void saveDelegatesAndAuditsWithoutMaterial() throws Exception {
        when(vault.saveWechat(any(), any())).thenReturn(
                new PaymentChannelConfigManager.ChannelConfigReceipt(PaymentChannel.WECHAT, true,
                        RuntimeChannelRegistry.Source.DB, 2L));

        mvc.perform(put("/api/v2/admin/settings/payment-channels/WECHAT/config")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "vault-save-1")
                        .contentType("application/json")
                        .content("{\"appId\":\"wx-app-1\",\"reason\":\"更换商户号\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.channel").value("WECHAT"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.source").value("DB"))
                .andExpect(jsonPath("$.version").value(2));

        verify(vault).saveWechat(any(), any());
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(adminAudit).record(any(), any(), any(), any(), any(), any(), any(),
                after.capture(), any(), any());
        org.assertj.core.api.Assertions.assertThat(after.getValue())
                .contains("WECHAT").contains("v2")
                .doesNotContain("wx-app-1");
    }

    @Test
    @DisplayName("启停走对应动作：disable 回执 enabled=false 且审计 PAYMENT_CONFIG_TOGGLE")
    void disableDelegatesAndAudits() throws Exception {
        when(vault.setEnabled(org.mockito.ArgumentMatchers.eq(PaymentChannel.WECHAT),
                org.mockito.ArgumentMatchers.eq(false), any())).thenReturn(
                new PaymentChannelConfigManager.ChannelConfigReceipt(PaymentChannel.WECHAT, false,
                        RuntimeChannelRegistry.Source.DB, 3L));

        mvc.perform(post("/api/v2/admin/settings/payment-channels/WECHAT/disable")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "vault-off-1")
                        .contentType("application/json")
                        .content("{\"reason\":\"渠道年检暂停\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        verify(adminAudit).record(any(),
                org.mockito.ArgumentMatchers.eq(AdminAuditService.SensitiveAction.PAYMENT_CONFIG_TOGGLE),
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("未知渠道 400；缺 reason 400：坏请求不触碰管理面与审计")
    void unknownChannelAndBlankReasonAre400() throws Exception {
        mvc.perform(put("/api/v2/admin/settings/payment-channels/ALIPAY/config")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "vault-x-1")
                        .contentType("application/json")
                        .content("{\"reason\":\"xx\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v2/admin/settings/payment-channels/WECHAT/enable")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "vault-x-2")
                        .contentType("application/json")
                        .content("{\"reason\":\"\"}"))
                .andExpect(status().isBadRequest());

        org.mockito.Mockito.verifyNoInteractions(vault);
    }
}

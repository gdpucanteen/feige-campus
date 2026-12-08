package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.operation.PlatformContactConfigService;
import com.feige.v2.platform.port.OperationAuditGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 平台客服联系方式管控（V137）：{@code GET/PUT /api/v2/admin/contact-config}。
 *
 * <p>覆盖：读取（mediaId+公告+version+updatedBy）、保存走乐观锁并**落审计行**
 * （CONTACT_CONFIG_UPDATE 进 operation_audit，本表不存 reason）、reason 过短契约层 400、
 * 非法媒体 ID 400、版本冲突 409、非管理角色 403、未认证 401。媒体 ID 形态与公告归一
 * 在 {@code PlatformContactConfigServiceTest} 单测（本层只验证控制器边界与审计接线）。
 */
@DisplayName("管理端 · 平台客服联系方式")
class V2AdminContactConfigControllerTest {

    private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");
    private static final String MEDIA_ID = "019061d4-8a2f-7abc-9de0-112233445566";

    private PlatformContactConfigService contactConfig;
    private MediaApplicationService media;
    private V2AdminEndpointHarness.RecordingAudit auditGateway;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        contactConfig = mock(PlatformContactConfigService.class);
        media = mock(MediaApplicationService.class);
        auditGateway = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminContactConfigController(contactConfig, V2AdminEndpointHarness.adminAudit(auditGateway),
                        media, UnitOfWork.passthrough()),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /admin/contact-config：返回 mediaId+公告+version+updatedBy；未保存过时全空 + version 0")
    void readsConfig() throws Exception {
        when(contactConfig.current()).thenReturn(new PlatformContactConfigService.Resolved(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, "服务时间 9:00-18:00"),
                2L, V2AdminEndpointHarness.ADMIN.value(), T0));

        mvc.perform(get("/api/v2/admin/contact-config").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.serviceQrMediaId").value(MEDIA_ID))
                .andExpect(jsonPath("$.announcement").value("服务时间 9:00-18:00"))
                .andExpect(jsonPath("$.updatedBy").value(V2AdminEndpointHarness.ADMIN.value()));

        when(contactConfig.current()).thenReturn(new PlatformContactConfigService.Resolved(
                PlatformContactConfigService.EMPTY_CONFIG, 0L, null, T0));
        mvc.perform(get("/api/v2/admin/contact-config").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.serviceQrMediaId").doesNotExist())
                .andExpect(jsonPath("$.announcement").doesNotExist());
    }

    @Test
    @DisplayName("PUT /admin/contact-config：乐观锁推进版本，写 CONTACT_CONFIG_UPDATE 审计行（reason 只进审计）")
    void updatesConfigAndWritesAudit() throws Exception {
        when(contactConfig.update(any(), eq(3L), eq(V2AdminEndpointHarness.ADMIN.value()))).thenReturn(4L);
        when(contactConfig.current()).thenReturn(new PlatformContactConfigService.Resolved(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, null), 4L,
                V2AdminEndpointHarness.ADMIN.value(), T0));

        mvc.perform(put("/api/v2/admin/contact-config")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"更换客服二维码\","
                                + "\"serviceQrMediaId\":\"" + MEDIA_ID + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.serviceQrMediaId").value(MEDIA_ID));
        verify(contactConfig).update(any(), eq(3L), eq(V2AdminEndpointHarness.ADMIN.value()));
        verify(media).requireAdminApprovedMedia(any(com.feige.v2.contracts.tenant.ActiveTenant.class),
                eq(com.feige.v2.kernel.id.PublicId.parse(MEDIA_ID)));
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended).hasSize(1);
        OperationAuditGateway.OperationAuditEntry entry = auditGateway.appended.get(0);
        org.assertj.core.api.Assertions.assertThat(entry.action())
                .isEqualTo(com.feige.v2.platform.operation.AdminAuditService.SensitiveAction.CONTACT_CONFIG_UPDATE.name());
        org.assertj.core.api.Assertions.assertThat(entry.reason()).isEqualTo("更换客服二维码");
        org.assertj.core.api.Assertions.assertThat(entry.targetType()).isEqualTo("platform_contact_config");
    }

    @Test
    @DisplayName("PUT：reason 过短（<2）在契约层 400，不进服务也不落审计")
    void shortReasonIsValidationFailed() throws Exception {
        mvc.perform(put("/api/v2/admin/contact-config")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":3,\"reason\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contactConfig);
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended).isEmpty();
    }

    @Test
    @DisplayName("PUT：媒体 ID 非法（非 UUIDv7）400，不落审计")
    void invalidMediaIdIsValidationFailed() throws Exception {
        when(contactConfig.update(any(), eq(0L), eq(V2AdminEndpointHarness.ADMIN.value())))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of(
                        "客服二维码必须是合法媒体对象 ID（dashed UUIDv7）：not-a-uuid"));

        mvc.perform(put("/api/v2/admin/contact-config")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":0,\"reason\":\"首次配置\",\"serviceQrMediaId\":\"not-a-uuid\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended).isEmpty();
    }

    @Test
    @DisplayName("PUT：版本冲突时领域 CONFLICT 出 409")
    void versionConflictIsConflict() throws Exception {
        when(contactConfig.update(any(), eq(1L), eq(V2AdminEndpointHarness.ADMIN.value())))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("客服联系方式已被他人修改，请刷新后重试"));

        mvc.perform(put("/api/v2/admin/contact-config")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"reason\":\"调整公告\",\"announcement\":\"服务时间更新\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        org.assertj.core.api.Assertions.assertThat(auditGateway.appended).isEmpty();
    }

    @Test
    @DisplayName("非管理角色 403；未认证 401，都不进服务")
    void authorizationBoundaries() throws Exception {
        mvc.perform(get("/api/v2/admin/contact-config").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v2/admin/contact-config"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contactConfig);
    }
}

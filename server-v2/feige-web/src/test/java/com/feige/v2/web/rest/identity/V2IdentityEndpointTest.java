package com.feige.v2.web.rest.identity;

import java.io.InputStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.application.AdminMfaService.ConfirmCommand;
import com.feige.v2.identity.application.AdminMfaService.EnrollmentView;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ApplicationReceipt;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ApplyCommand;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.StudentNumber;
import com.feige.v2.identity.domain.StudentNumberFingerprint;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.identity.domain.VerificationSource;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;

/**
 * 学生认证用户侧与管理员二次因子绑定的交付面行为：路由映射、幂等键要求、
 * 以及"账号/学校谓词只能来自令牌"这条硬约束。
 */
@DisplayName("用户侧学生认证与 MFA 绑定")
class V2IdentityEndpointTest {

    private static final PublicId VERIFICATION = PublicId.random();
    private static final PublicId ACCOUNT = PublicId.random();
    private static final PublicId CHALLENGE = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private StudentVerificationApplicationService verifications;
    private AdminMfaService mfa;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        verifications = mock(StudentVerificationApplicationService.class);
        mfa = mock(AdminMfaService.class);
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        // AuthenticatedRequest 的构造期要求 claims 非空：传 null 会在 thenReturn 的实参求值阶段抛，
        // 报出来的却是下一个用例的 UnfinishedStubbing（替身数据必须自己满足不变量）。
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ACCOUNT, TENANT, TENANT, ActorRole.STUDENT, 1L, null),
                claims(ActorRole.STUDENT)));
        // MFA 绑定在域内有 actor.isAdmin() 门禁，交付层不复制它；测试用管理员令牌只是为了让
        // "路由可达"这件事与真实角色一致（mock 不会执行那条判定）。
        when(tenants.authenticate("admin-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ACCOUNT, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null),
                claims(ActorRole.SCHOOL_ADMIN)));
        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders
                .standaloneSetup(new V2VerificationController(verifications), new V2MfaController(mfa))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(
                        // octet-stream 的 byte[] 请求体必须有 ByteArrayHttpMessageConverter，
                        // 否则 standalone MockMvc 只挂 Jackson 会回 415 而不是真的读字节。
                        new org.springframework.http.converter.ByteArrayHttpMessageConverter(),
                        // 代理上传已从 byte[] 改为 Resource（CT-D2：流式封顶读取），
                        // 缺 ResourceHttpMessageConverter 会让证据上传端点回 415。
                        new org.springframework.http.converter.ResourceHttpMessageConverter(),
                        new org.springframework.http.converter.json.JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("POST /verifications：受理回执映射成契约 StudentVerification，tenantId 是字符串")
    void submitsVerification() throws Exception {
        when(verifications.apply(any(), any(), any())).thenReturn(new ApplicationReceipt(VERIFICATION,
                VerificationStatus.PENDING, T0.plusSeconds(86400), "https://oss/put?sig=1",
                T0.plusSeconds(600), false, 1L, 1L, com.feige.v2.identity.domain.StudentVerification.Progress.MISSING));

        mvc.perform(post("/api/v2/verifications")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "verify-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"studentNumber\":\"20260001\",\"verificationType\":\"STUDENT_CARD\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(VERIFICATION.value()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.tenantId").value("101"))
                .andExpect(jsonPath("$.verificationType").value("STUDENT_CARD"))
                .andExpect(jsonPath("$.uploadUrl").value("https://oss/put?sig=1"))
                .andExpect(jsonPath("$.replayed").value(false));

        ArgumentCaptor<ApplyCommand> command = ArgumentCaptor.forClass(ApplyCommand.class);
        verify(verifications).apply(any(), any(), command.capture());
        // 来源只能由交付层按类型固定推导，客户端提交不了：否则可以伪造"自动通过"的来源
        org.assertj.core.api.Assertions.assertThat(command.getValue().verificationSource())
                .isEqualTo(VerificationSource.MANUAL_REVIEW);
        org.assertj.core.api.Assertions.assertThat(command.getValue().studentNumber())
                .isEqualTo(new StudentNumber("20260001"));
    }

    @Test
    @DisplayName("POST /verifications 缺幂等键 → 400：域内靠它区分重复点击与新申请")
    void submitWithoutIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/verifications")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"studentNumber\":\"20260001\",\"verificationType\":\"STUDENT_CARD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(verifications);
    }

    @Test
    @DisplayName("POST /verifications 用 EDU_EMAIL → 503：没有自助签发通道就显式拒绝")
    void unsupportedVerificationTypeRefusesHonestly() throws Exception {
        mvc.perform(post("/api/v2/verifications")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "verify-20260301-x9y8z7w6")
                        .contentType("application/json")
                        .content("{\"studentNumber\":\"20260001\",\"verificationType\":\"EDU_EMAIL\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(verifications);
    }

    @Test
    @DisplayName("GET /verifications：只按令牌里的账号×学校取数，返回游标分页")
    void listsOwnVerifications() throws Exception {
        when(verifications.now()).thenReturn(T0);
        when(verifications.historyFor(any(), any(), any(), any(), anyInt())).thenReturn(
                new CursorPage<>(List.of(verification(VerificationStatus.REJECTED)), null, false));

        mvc.perform(get("/api/v2/verifications").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(VERIFICATION.value()))
                .andExpect(jsonPath("$.items[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.items[0].rejectReason").value("毕业信息失效"))
                .andExpect(jsonPath("$.items[0].reviewNote").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(verifications).historyFor(actor.capture(), any(), eq(null), eq(null), eq(20));
        org.assertj.core.api.Assertions.assertThat(actor.getValue().actorId()).isEqualTo(ACCOUNT);
        org.assertj.core.api.Assertions.assertThat(actor.getValue().tenantId()).isEqualTo(TENANT);
    }

    @Test
    @DisplayName("GET /verifications/me 从未提交过 → UNVERIFIED 占位而不是 404")
    void mineFallsBackToUnverified() throws Exception {
        when(verifications.latestFor(any())).thenReturn(Optional.empty());

        mvc.perform(get("/api/v2/verifications/me").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNVERIFIED"))
                .andExpect(jsonPath("$.tenantId").value("101"))
                .andExpect(jsonPath("$.id").doesNotExist());
    }

    @Test
    @DisplayName("POST /auth/mfa/enroll：challengeId 是 secretRef 的尾段 UUID，客户端拿不到整段引用")
    void enrollReturnsChallengeIdOnly() throws Exception {
        when(mfa.startEnrollment(any(), any(), anyString())).thenReturn(new EnrollmentView(
                "mfa/" + ACCOUNT.value() + "/" + CHALLENGE.value(), "otpauth://totp/x", T0.plusSeconds(600)));

        mvc.perform(post("/api/v2/auth/mfa/enroll")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "mfa-enroll-12345678")
                        .contentType("application/json")
                        .content("{\"method\":\"TOTP\",\"currentPassword\":\"Passw0rd-2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challengeId").value(CHALLENGE.value()))
                .andExpect(jsonPath("$.verifyRequired").value(true))
                .andExpect(jsonPath("$.provisioningUri").value("otpauth://totp/x"));
    }

    @Test
    @DisplayName("GET /auth/mfa/status：返回是否已绑定，且 V2 仅支持 TOTP")
    void exposesMfaStatus() throws Exception {
        when(mfa.enrolled(any())).thenReturn(true);

        mvc.perform(get("/api/v2/auth/mfa/status")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolled").value(true))
                .andExpect(jsonPath("$.method").value("TOTP"));
    }

    @Test
    @DisplayName("POST /auth/mfa/verify：secretRef 由令牌账号重新拼装，绝不信客户端提交的整段")
    void verifyRebuildsSecretRefFromToken() throws Exception {
        mvc.perform(post("/api/v2/auth/mfa/verify")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "mfa-verify-12345678")
                        .contentType("application/json")
                        .content("{\"method\":\"TOTP\",\"challengeId\":\"" + CHALLENGE.value()
                                + "\",\"code\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true));

        ArgumentCaptor<ConfirmCommand> command = ArgumentCaptor.forClass(ConfirmCommand.class);
        verify(mfa).confirmEnrollment(any(), any(), command.capture());
        org.assertj.core.api.Assertions.assertThat(command.getValue().secretRef())
                .isEqualTo("mfa/" + ACCOUNT.value() + "/" + CHALLENGE.value());
    }

    @Test
    @DisplayName("SMS 二次因子 → 503：没有短信通道就不接受绑定请求")
    void smsMethodRefusesHonestly() throws Exception {
        mvc.perform(post("/api/v2/auth/mfa/enroll")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"method\":\"SMS\",\"currentPassword\":\"Passw0rd-2026\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(mfa);
    }

    @Test
    @DisplayName("未认证 401：用户侧认证入口不接受匿名")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/verifications/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(verifications);
    }

    @Test
    @DisplayName("域内冲突（重复提交）原样翻成 409，不在交付层降级成 500")
    void domainConflictIsPreserved() throws Exception {
        when(verifications.historyFor(any(), any(), any(), any(), anyInt()))
                .thenThrow(ErrorCode.STUDENT_VERIFICATION_DUPLICATE.of("已存在"))
                .thenReturn(CursorPage.empty());
        mvc.perform(get("/api/v2/verifications")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "unused-12345678"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STUDENT_VERIFICATION_DUPLICATE"));
    }

    // ------------------------------------------------------------------ 材料上传位重签

    @Test
    @DisplayName("POST /{id}/evidence-upload-url：重签返回新的上传位与过期时刻，不改动认证状态")
    void reissuesEvidenceUploadUrl() throws Exception {
        when(verifications.reissueEvidenceUpload(any(), any(), any(), eq(1L), eq(1L))).thenReturn(new ApplicationReceipt(
                VERIFICATION, VerificationStatus.PENDING, T0.plusSeconds(86_400),
                "https://upload.test/reissued?sig=2", T0.plusSeconds(1_800), false, 1L, 1L, com.feige.v2.identity.domain.StudentVerification.Progress.MISSING));

        mvc.perform(post("/api/v2/verifications/{id}/evidence-upload-url", VERIFICATION.value()).contentType("application/json").content("{\"expectedVersion\":1,\"evidenceVersion\":1}")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uploadUrl").value("https://upload.test/reissued?sig=2"))
                .andExpect(jsonPath("$.uploadExpiresAt").value("2026-03-01T00:30:00Z"));

        ArgumentCaptor<PublicId> id = ArgumentCaptor.forClass(PublicId.class);
        verify(verifications).reissueEvidenceUpload(any(), any(), id.capture(), eq(1L), eq(1L));
        org.assertj.core.api.Assertions.assertThat(id.getValue()).isEqualTo(VERIFICATION);
    }

    @Test
    @DisplayName("POST /{id}/evidence-upload-url：非本人/他校 404、非 PENDING 409、无材料槽 409，判定留在领域")
    void reissueGuardsStayInTheDomain() throws Exception {
        // 重复打桩用 doThrow（when(mock.call()) 会先真实调一次桩方法，命中上一条 thenThrow）。
        org.mockito.Mockito.doThrow(ErrorCode.RESOURCE_NOT_FOUND.of("学生认证记录不存在"))
                .when(verifications).reissueEvidenceUpload(any(), any(), any(), eq(1L), eq(1L));
        mvc.perform(post("/api/v2/verifications/{id}/evidence-upload-url", VERIFICATION.value()).contentType("application/json").content("{\"expectedVersion\":1,\"evidenceVersion\":1}")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        org.mockito.Mockito.doThrow(ErrorCode.CONFLICT.of("只有待审核（PENDING）的认证可以重签上传位"))
                .when(verifications).reissueEvidenceUpload(any(), any(), any(), eq(1L), eq(1L));
        mvc.perform(post("/api/v2/verifications/{id}/evidence-upload-url", VERIFICATION.value()).contentType("application/json").content("{\"expectedVersion\":1,\"evidenceVersion\":1}")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        org.mockito.Mockito.doThrow(ErrorCode.CONFLICT.of("该认证类型不携带上传材料，没有可重签的上传位"))
                .when(verifications).reissueEvidenceUpload(any(), any(), any(), eq(1L), eq(1L));
        mvc.perform(post("/api/v2/verifications/{id}/evidence-upload-url", VERIFICATION.value()).contentType("application/json").content("{\"expectedVersion\":1,\"evidenceVersion\":1}")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    @DisplayName("POST /{id}/evidence-upload-url：对象存储未装配按既定口径 503，绝不发空 URL 顶替")
    void reissueWithoutStorageIsFailClosed() throws Exception {
        when(verifications.reissueEvidenceUpload(any(), any(), any(), eq(1L), eq(1L)))
                .thenThrow(ErrorCode.CAPABILITY_NOT_CONFIGURED.of("学生认证材料需要对象存储"));

        mvc.perform(post("/api/v2/verifications/{id}/evidence-upload-url", VERIFICATION.value()).contentType("application/json").content("{\"expectedVersion\":1,\"evidenceVersion\":1}")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.uploadUrl").doesNotExist());
    }

    @Test
    @DisplayName("POST /{id}/evidence-upload-url：未认证 401，请求不进领域")
    void reissueRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/verifications/{id}/evidence-upload-url", VERIFICATION.value()).contentType("application/json").content("{\"expectedVersion\":1,\"evidenceVersion\":1}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(verifications);
    }

    @Test
    @DisplayName("POST /{id}/evidence-upload-url：路径 ID 非 UUIDv7 → 400，不进领域")
    void reissueRejectsMalformedId() throws Exception {
        mvc.perform(post("/api/v2/verifications/{id}/evidence-upload-url",
                        "00000000-0000-0000-0000-000000000000").contentType("application/json").content("{\"expectedVersion\":1}")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(verifications);
    }

    // ------------------------------------------------------------------ 材料同源代理写入

    @Test
    @DisplayName("POST /{id}/evidence-bytes：字节原样进领域，204 无体，H5 不必再走预签名直传")
    void proxiesEvidenceBytesSameOrigin() throws Exception {
        mvc.perform(post("/api/v2/verifications/{id}/evidence-bytes?evidenceVersion=1", VERIFICATION.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/octet-stream")
                        .content("png-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        ArgumentCaptor<InputStream> payload = ArgumentCaptor.forClass(InputStream.class);
        verify(verifications).storeProxiedEvidence(any(), any(), eq(VERIFICATION), eq(1L), payload.capture());
        org.assertj.core.api.Assertions.assertThat(new String(payload.getValue().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("png-bytes");
    }

    @Test
    @DisplayName("POST /{id}/evidence-bytes：未认证 401、路径 ID 非 UUIDv7 400，请求都不进领域")
    void proxiedEvidenceBytesGatesStayAtTheEdge() throws Exception {
        mvc.perform(post("/api/v2/verifications/{id}/evidence-bytes?evidenceVersion=1", VERIFICATION.value())
                        .contentType("application/octet-stream")
                        .content("x".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));

        mvc.perform(post("/api/v2/verifications/{id}/evidence-bytes?evidenceVersion=1", "not-a-uuid")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/octet-stream")
                        .content("x".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(verifications);
    }

    private static com.feige.v2.identity.domain.TokenClaims claims(ActorRole role) {
        return new com.feige.v2.identity.domain.TokenClaims("token-1", ACCOUNT, PublicId.random(), TENANT, 1L,
                TENANT, role, T0, T0.plusSeconds(900));
    }

    private static StudentVerification verification(VerificationStatus status) {
        boolean reviewed = status == VerificationStatus.REJECTED || status == VerificationStatus.VERIFIED;
        return new StudentVerification(VERIFICATION, ACCOUNT, TENANT, status, VerificationType.STUDENT_CARD,
                VerificationSource.MANUAL_REVIEW,
                new StudentNumberFingerprint("digest-1", "index-1", "2026****01"), "mfa/evidence/1", 1L,
                T0, T0.plusSeconds(86400), reviewed ? T0.plusSeconds(3600) : null,
                reviewed ? ACCOUNT : null, reviewed ? "毕业信息失效" : null, null, null, null, null, null, 3L);
    }
}

package com.feige.v2.web.rest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.LogoutCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RefreshCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RegistrationResult;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.application.TenantApplicationService.TenantSwitchResult;
import com.feige.v2.identity.domain.AccessTokenDraft;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.identity.domain.TokenMaterial;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 认证交付面的<b>契约形状</b>：请求体按 {@code openapi.yaml} 的字段名发得进来，响应按契约字段读得回去。
 *
 * <p>这条测试此前根本不存在（只有过滤器层的 {@code GatewayGateAndTraceFilterTest} 顺手打过这几个路径），
 * 于是服务端 DTO 与契约各写一套名字也能长期绿：MockMvc 的用例直接构造服务端 DTO，
 * 而前端类型由契约生成，两边谁都没照镜子。结果是<b>按契约生成的客户端注册/登录必然 400</b>。
 * 本文件把两端都钉住：
 * <ul>
 *   <li>入参用契约的 JSON 字段名（{@code credential}/{@code nickname}/{@code scope} 枚举/
 *       {@code deviceId}+{@code deviceFingerprint}），并断言旧的服务端命名（{@code password}、
 *       {@code displayName}、{@code everywhere}）现在会被 {@code fail-on-unknown-properties} 拒成 400
 *       ——这才叫"契约是唯一真源"；</li>
 *   <li>出参断言 {@code AuthTokens} 的四个必填（含 {@code tokenType="Bearer"} 与
 *       {@code expiresInSeconds}）：小程序的刷新逻辑在 {@code tokenType !== 'Bearer'} 时直接清令牌退出，
 *       响应少这一位就是"能登录、令牌过期后全员掉线"。</li>
 * </ul>
 */
@DisplayName("认证交付面：契约请求体进得来、AuthTokens 出得去")
class AuthEndpointTest {

    private static final PublicId ACTOR = PublicId.random();
    private static final PublicId SESSION = PublicId.random();
    private static final PublicId FAMILY = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant ACCESS_EXPIRES = T0.plusSeconds(900);
    private static final String DEVICE_ID = "dev-01a0b9c0-d000-7000-8000-000000000001";
    private static final String OLD_REFRESH_FIXTURE = "refresh-plain-old-value";
    private static final String FINGERPRINT = "fp-9f2c1d0a4b7e8c6d5a3f1e0c9b8a7f6e";
    private static final String TENANT_A = "101";
    private static final String CAPTCHA_ID = "01960000-0000-7000-8000-0000000abc01";

    private IdentityApplicationService identity;
    private TenantApplicationService tenants;
    private com.feige.v2.identity.application.CaptchaService captcha;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        identity = mock(IdentityApplicationService.class);
        tenants = mock(TenantApplicationService.class);
        captcha = mock(com.feige.v2.identity.application.CaptchaService.class);
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);
        when(tenants.authenticate("good-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ACTOR, Long.parseLong(TENANT_A), Long.parseLong(TENANT_A), ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", ACTOR, SESSION, Long.parseLong(TENANT_A), 1L, 1L,
                        ActorRole.STUDENT, T0, ACCESS_EXPIRES)));

        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(identity, tenants, profiles, captcha, true))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new V2AuthenticationFilter(tenants, new JsonMapper(),
                        new V2GatewayProperties(null, false, null, null, null).publicPaths()))
                .build();
    }

    // ------------------------------------------------------------------ 注册

    @Test
    @DisplayName("POST /auth/register：契约字段名进得来，201 出 AuthRegistrationResult（不签发令牌）")
    void registerAcceptsContractFieldNames() throws Exception {
        when(identity.register(any(), any())).thenReturn(new RegistrationResult(ACTOR, PublicId.random(),
                PublicId.random(), Long.parseLong(TENANT_A), "小明", false));

        mvc.perform(post("/api/v2/auth/register").contentType("application/json")
                        .header("Idempotency-Key", "auth-register-0001")
                        .content("""
                                {"phone":"+8613800001111","nickname":"小明","credential":"Passw0rd-2026",
                                 "homeSchoolId":"101",
                                 "consents":[{"docKey":"USER_AGREEMENT","version":"v1.0"},
                                             {"docKey":"PRIVACY_POLICY","version":"v1.0"}]}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accountId").value(ACTOR.value()))
                .andExpect(jsonPath("$.nickname").value("小明"))
                .andExpect(jsonPath("$.tenantId").value(TENANT_A))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.tokens").doesNotExist());

        ArgumentCaptor<RegisterCommand> command = ArgumentCaptor.forClass(RegisterCommand.class);
        verify(identity).register(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().homeSchoolId()).isEqualTo(101L);
        // V-20 同意闭环：契约的 consents 原样进命令（版本校验在 identity 侧 registerInTx 内做）。
        org.assertj.core.api.Assertions.assertThat(command.getValue().consents())
                .extracting(com.feige.v2.identity.application.ConsentInput::docKey,
                            com.feige.v2.identity.application.ConsentInput::version)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("USER_AGREEMENT", "v1.0"),
                                 org.assertj.core.groups.Tuple.tuple("PRIVACY_POLICY", "v1.0"));
    }

    @Test
    @DisplayName("POST /auth/register：缺 consents（V-20 必填）按契约判 400")
    void registerRejectsMissingConsents() throws Exception {
        mvc.perform(post("/api/v2/auth/register").contentType("application/json")
                        .header("Idempotency-Key", "auth-register-0004")
                        .content("""
                                {"phone":"+8613800001111","nickname":"小明","credential":"Passw0rd-2026",
                                 "homeSchoolId":"101"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(identity);
    }

    @Test
    @DisplayName("POST /auth/register：旧的服务端命名（password/displayName）按契约判 400")
    void registerRejectsLegacyServerNaming() throws Exception {
        mvc.perform(post("/api/v2/auth/register").contentType("application/json")
                        .header("Idempotency-Key", "auth-register-0002")
                        .content("""
                                {"identifier":"u-1","password":"Passw0rd-2026","displayName":"小明",
                                 "homeSchoolId":101}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(identity);
    }

    @Test
    @DisplayName("POST /auth/register：homeSchoolId 不是十进制字符串 → 400，而不是 NumberFormatException 冒 500")
    void registerRejectsMalformedTenantId() throws Exception {
        mvc.perform(post("/api/v2/auth/register").contentType("application/json")
                        .header("Idempotency-Key", "auth-register-0003")
                        .content("""
                                {"phone":"+8613800001111","nickname":"小明","credential":"Passw0rd-2026",
                                 "homeSchoolId":"01a0b9c0-d000-7000-8000-000000000009"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(identity);
    }

    // ------------------------------------------------------------------ 登录

    @Test
    @DisplayName("POST /auth/login：200 直接是扁平 AuthTokens（tokenType=Bearer + expiresInSeconds）+ session")
    void loginReturnsContractTokenShape() throws Exception {
        when(identity.login(any(), any())).thenReturn(new LoginResult(ACTOR, "小明", Long.parseLong(TENANT_A),
                ActorRole.STUDENT, issuedTokens()));

        mvc.perform(post("/api/v2/auth/login").contentType("application/json")
                        .header("Idempotency-Key", "auth-login-000001")
                        .content("""
                                {"identifier":"+8613800001111","credential":"Passw0rd-2026",
                                 "deviceId":"%s","deviceFingerprint":"%s","deviceName":"iPhone",
                                 "captchaId":"%s","captchaCode":"ab7d"}"""
                                .formatted(DEVICE_ID, FINGERPRINT, CAPTCHA_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access-plain"))
                .andExpect(jsonPath("$.refreshToken").value("refresh-plain"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresInSeconds").value(900))
                .andExpect(jsonPath("$.tenantId").value(TENANT_A))
                .andExpect(jsonPath("$.tenantVersion").value(1))
                .andExpect(jsonPath("$.session.id").value(SESSION.value()))
                .andExpect(jsonPath("$.session.status").value("ACTIVE"))
                .andExpect(jsonPath("$.session.current").value(true))
                // 旧的嵌套形状（{accountId, displayName, tokens:{...}}）不得再出现：客户端类型是 AuthTokens。
                .andExpect(jsonPath("$.tokens").doesNotExist())
                .andExpect(jsonPath("$.accessTokenId").doesNotExist())
                .andExpect(jsonPath("$.accessExpiresAt").doesNotExist());

        ArgumentCaptor<LoginCommand> command = ArgumentCaptor.forClass(LoginCommand.class);
        verify(identity).login(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().device().deviceId()).isEqualTo(DEVICE_ID);
    }

    @Test
    @DisplayName("POST /auth/login：password 这个旧名字不被接受，缺设备两件套也是 400")
    void loginRejectsLegacyAndMissingDeviceFields() throws Exception {
        mvc.perform(post("/api/v2/auth/login").contentType("application/json")
                        .content("""
                                {"identifier":"u","password":"Passw0rd-2026","deviceId":"%s",
                                 "deviceFingerprint":"%s"}""".formatted(DEVICE_ID, FINGERPRINT)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/auth/login").contentType("application/json")
                        .content("""
                                {"identifier":"+8613800001111","credential":"Passw0rd-2026"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(identity);
    }

    @Test
    @DisplayName("POST /auth/login：验证码闸先于身份用例——captcha 校验失败 400，且 identity 不被触碰")
    void loginRequiresCaptchaBeforeIdentity() throws Exception {
        org.mockito.Mockito.doThrow(ErrorCode.AUTH_CAPTCHA_INVALID.of("图形验证码不正确或已过期，请刷新后重试"))
                .when(captcha).requireValid(any(), any(), any());

        mvc.perform(post("/api/v2/auth/login").contentType("application/json")
                        .header("Idempotency-Key", "auth-login-000002")
                        .content("""
                                {"identifier":"+8613800001111","credential":"Passw0rd-2026",
                                 "deviceId":"%s","deviceFingerprint":"%s",
                                 "captchaId":"%s","captchaCode":"XXXX"}"""
                                .formatted(DEVICE_ID, FINGERPRINT, CAPTCHA_ID)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH_CAPTCHA_INVALID"));
        verifyNoInteractions(identity);

        org.mockito.Mockito.verify(captcha).requireValid(
                eq(com.feige.v2.identity.domain.CaptchaChallenge.PURPOSE_AUTH), eq(CAPTCHA_ID), eq("XXXX"));
    }

    @Test
    @DisplayName("GET /auth/captcha：匿名签发 data URL 图片与有效期（契约 AuthCaptchaIssue 形状）")
    void captchaIssuesContractShape() throws Exception {
        org.mockito.Mockito.when(captcha.issue()).thenReturn(
                new com.feige.v2.identity.application.CaptchaService.IssuedCaptcha(
                        CAPTCHA_ID, "data:image/png;base64,aGVsbG8=", 300));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v2/auth/captcha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.captchaId").value(CAPTCHA_ID))
                .andExpect(jsonPath("$.imagePngDataUrl").value("data:image/png;base64,aGVsbG8="))
                .andExpect(jsonPath("$.expiresInSeconds").value(300));
    }

    // ------------------------------------------------------------------ 刷新

    @Test
    @DisplayName("POST /auth/refresh：轮换同样必须带设备两件套，响应是 AuthTokens")
    void refreshRequiresDevicePair() throws Exception {
        when(identity.refresh(any(), any())).thenReturn(issuedTokens());

        mvc.perform(post("/api/v2/auth/refresh").contentType("application/json")
                        .content("""
                                {"refreshToken":"%s","deviceId":"%s",
                                 "deviceFingerprint":"%s"}""".formatted(OLD_REFRESH_FIXTURE, DEVICE_ID, FINGERPRINT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresInSeconds").value(900));

        ArgumentCaptor<RefreshCommand> command = ArgumentCaptor.forClass(RefreshCommand.class);
        verify(identity).refresh(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().device().deviceId()).isEqualTo(DEVICE_ID);

        mvc.perform(post("/api/v2/auth/refresh").contentType("application/json")
                        .content("{\"refreshToken\":\"refresh-plain-old-value\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // ------------------------------------------------------------------ 登出 / 切校

    @Test
    @DisplayName("POST /auth/logout：scope 枚举翻成 everywhere；未认证的会话 ID 不得替别人撤销")
    void logoutMapsScopeAndRefusesForeignSession() throws Exception {
        mvc.perform(post("/api/v2/auth/logout").header("Authorization", "Bearer good-token")
                        .contentType("application/json").content("{\"scope\":\"ALL_SESSIONS\"}"))
                .andExpect(status().isNoContent());
        ArgumentCaptor<LogoutCommand> command = ArgumentCaptor.forClass(LogoutCommand.class);
        verify(identity).logout(any(), any(), command.capture());
        org.assertj.core.api.Assertions.assertThat(command.getValue().everywhere()).isTrue();
        org.assertj.core.api.Assertions.assertThat(command.getValue().sessionId()).isEqualTo(SESSION);

        mvc.perform(post("/api/v2/auth/logout").header("Authorization", "Bearer good-token")
                        .contentType("application/json")
                        .content("{\"scope\":\"CURRENT_SESSION\",\"sessionId\":\"" + PublicId.random().value() + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("POST /auth/logout：everywhere 布尔不再是线上形状")
    void logoutRejectsLegacyEverywhere() throws Exception {
        mvc.perform(post("/api/v2/auth/logout").header("Authorization", "Bearer good-token")
                        .contentType("application/json").content("{\"everywhere\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(identity);
    }

    @Test
    @DisplayName("POST /auth/schools/switch：targetTenantId 字符串进、AuthTokens 出（新租户与版本在同一个对象里）")
    void switchTenantReturnsFlatTokens() throws Exception {
        when(tenants.switchTenant(any(), any(), any())).thenReturn(new TenantSwitchResult(
                new ActiveTenant(ACTOR, 202L, 202L, ActorRole.STUDENT, 4L, null),
                issuedTokens(202L, 4L), Long.parseLong(TENANT_A), 4L));

        mvc.perform(post("/api/v2/auth/schools/switch").header("Authorization", "Bearer good-token")
                        .contentType("application/json").content("{\"targetTenantId\":\"202\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("202"))
                .andExpect(jsonPath("$.tenantVersion").value(4))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.tokens").doesNotExist());

        ArgumentCaptor<TenantApplicationService.SwitchTenantCommand> command =
                ArgumentCaptor.forClass(TenantApplicationService.SwitchTenantCommand.class);
        verify(tenants).switchTenant(any(), any(), command.capture());
        org.assertj.core.api.Assertions.assertThat(command.getValue().targetSchoolId()).isEqualTo(202L);
    }

    // ------------------------------------------------------------------ 夹具

    private static IssuedTokens issuedTokens() {
        return issuedTokens(Long.parseLong(TENANT_A), 1L);
    }

    private static IssuedTokens issuedTokens(long tenantId, long tenantVersion) {
        AccessTokenDraft draft = new AccessTokenDraft(ACTOR, SESSION, tenantId, tenantVersion, 1L,
                ActorRole.STUDENT, DEVICE_ID, T0, ACCESS_EXPIRES);
        return new IssuedTokens(ACTOR, SESSION, FAMILY, 1, tenantId, tenantVersion, draft, "at-id-1",
                new TokenMaterial("access-plain", ACCESS_EXPIRES), "626d6368616e6765",
                new TokenMaterial("refresh-plain", T0.plusSeconds(2_592_000)), T0);
    }
}

package com.feige.v2.web.rest.social;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 社交互动端点测试的公共台架：无容器 standalone MockMvc + 真过滤器链（trace → Bearer 验签），
 * 应用服务全部 Mockito 替身。与 {@code admin} 包的台架同构但彼此独立——社交路由的身份口径是
 * "任意已验签的普通用户"，不需要管理角色，改一边不该连带影响另一边。
 *
 * <p>令牌语义：{@code student-token} = 101 校的已认证学生；{@code stale-token} 已被撤销。
 * 公开路径集沿用 {@link V2GatewayProperties} 的默认值（登录/注册/回调/健康检查），
 * 因此社交路由全部要求登录——未带令牌的请求在过滤器里就以 401 结束，不会进 Controller。
 *
 * <p>JSON 映射沿用生产模块 {@link V2ValueJsonModule}（{@code PublicId} ↔ UUID 字符串）+
 * {@link JavaTimeModule}（{@code Instant} → RFC3339），并对齐 {@code application.yml} 的两条口径：
 * {@code default-property-inclusion: non_null}（领域里没有的事实<em>不出现在响应里</em>，
 * 因此测试可以用 {@code doesNotExist()} 断言"未编造字段"）与
 * {@code fail-on-unknown-properties: true}（请求体多带一个契约未声明的字段必须 400）。
 */
final class V2SocialEndpointHarness {

    static final PublicId STUDENT = PublicId.random();
    static final long TENANT_A = 101L;
    static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    static final String IDEMPOTENCY_KEY = "social-20260301-a1b2c3d4";

    private V2SocialEndpointHarness() {
    }

    static TenantApplicationService tenants() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(student(TENANT_A),
                claims(STUDENT, TENANT_A, ActorRole.STUDENT)));
        when(tenants.authenticate("stale-token"))
                .thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        return tenants;
    }

    static MockMvc mvc(Object controller) {
        return mvc(controller, tenants());
    }

    static MockMvc mvc(Object controller, TenantApplicationService tenants) {
        ObjectMapper viewMapper = new ObjectMapper()
                .registerModule(new V2ValueJsonModule())
                .registerModule(new JavaTimeModule())
                .setSerializationInclusion(JsonInclude.Include.NON_NULL)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new ObjectMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    /** 预置好的身份快照替身：任何账号在任何学校都返回"已认证、认证学校 101、策略版本 7"。 */
    static StudentVerificationApplicationService profiles() {
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(snapshot());
        return profiles;
    }

    static StudentVerificationApplicationService.VerificationSnapshot snapshot() {
        return new StudentVerificationApplicationService.VerificationSnapshot(STUDENT, TENANT_A,
                VerificationStatus.VERIFIED, TENANT_A, SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL, 7L, null);
    }

    static ActiveTenant student(long tenantId) {
        return new ActiveTenant(STUDENT, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static TokenClaims claims(PublicId actor, long tenantId, ActorRole role) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, role, T0,
                T0.plusSeconds(900));
    }
}

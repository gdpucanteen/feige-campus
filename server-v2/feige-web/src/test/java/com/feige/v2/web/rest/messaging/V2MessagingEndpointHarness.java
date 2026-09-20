package com.feige.v2.web.rest.messaging;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService.VerificationSnapshot;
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
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 私信/通知/隐私端点的公共台架：无容器 standalone MockMvc + 真过滤器链（trace → 认证）+
 * {@link RestErrorHandler}，应用服务一律 Mockito 替身。与 {@code V2AdminEndpointHarness} 同一口径，
 * 差别只有一处：<b>JSON 配置照抄 {@code feige-bootstrap/application.yml} 的三行</b>：
 * <ul>
 *   <li>{@code default-property-inclusion: non_null}——契约里 {@code DmConversation} 等对象是
 *       {@code additionalProperties: false}，视图缺席的字段必须"整个键都不出现"。不在台架里复刻
 *       这条，测试就会对着一份和生产不同的报文点头（多发一个 null 键线上就是契约违规）；</li>
 *   <li>{@code fail-on-unknown-properties: true}——防 Mass Assignment 的那道闸，测试里不打开就
 *       没人发现请求体多带了字段；</li>
 *   <li>{@code write-dates-as-timestamps: false}——时间戳必须是 RFC3339 字符串。</li>
 * </ul>
 *
 * <p>令牌语义："student-token" = 101 校学生（私信双方同校），"stale-token" 已被撤销。
 */
final class V2MessagingEndpointHarness {

    static final PublicId STUDENT = PublicId.random();
    static final PublicId PEER = PublicId.random();
    static final PublicId CONVERSATION = PublicId.random();
    static final PublicId MESSAGE = PublicId.random();
    static final PublicId NOTIFICATION = PublicId.random();
    static final PublicId CONTENT = PublicId.random();

    static final long TENANT = 101L;
    static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    static final Instant T1 = Instant.parse("2026-03-01T00:01:00Z");
    static final String ISO_T0 = "2026-03-01T00:00:00Z";
    static final String ISO_T1 = "2026-03-01T00:01:00Z";

    private V2MessagingEndpointHarness() {
    }

    static MockMvc mvc(Object controller) {
        return mvc(controller, tenants());
    }

    static MockMvc mvc(Object controller, TenantApplicationService tenants) {
        ObjectMapper viewMapper = new ObjectMapper()
                .registerModule(new V2ValueJsonModule())
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new ObjectMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    static TenantApplicationService tenants() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token"))
                .thenReturn(new AuthenticatedRequest(student(TENANT), claims(STUDENT, TENANT)));
        when(tenants.authenticate("peer-token"))
                .thenReturn(new AuthenticatedRequest(peer(TENANT), claims(PEER, TENANT)));
        when(tenants.authenticate("other-school-token")).thenReturn(new AuthenticatedRequest(student(202L),
                claims(STUDENT, 202L)));
        when(tenants.authenticate("stale-token"))
                .thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        return tenants;
    }

    /** 组装根给私信/通知上下文喂的认证快照：已认证、认证校 = 当前校、策略版本 3。 */
    static StudentVerificationApplicationService profiles() {
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(org.mockito.ArgumentMatchers.any(), anyLong())).thenReturn(snapshot());
        return profiles;
    }

    static VerificationSnapshot snapshot() {
        return new VerificationSnapshot(STUDENT, TENANT, VerificationStatus.VERIFIED, TENANT,
                SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL, 3L, PublicId.random());
    }

    static ActiveTenant student(long tenantId) {
        return new ActiveTenant(STUDENT, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static ActiveTenant peer(long tenantId) {
        return new ActiveTenant(PEER, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static TokenClaims claims(PublicId actor, long tenantId) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, ActorRole.STUDENT, T0,
                T0.plusSeconds(900));
    }
}

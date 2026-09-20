package com.feige.v2.web.rest.trade;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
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
 * 交易交付面（商品 + 骑手自助）的公共台架：无容器 standalone MockMvc + 真过滤器链
 * （trace → 认证）+ {@link RestErrorHandler}，应用服务一律 Mockito 替身。
 *
 * <p>与 {@code V2MessagingEndpointHarness} 同一口径，最关键的是<b>照抄生产的三行 JSON 配置</b>：
 * <ul>
 *   <li>{@code default-property-inclusion: non_null}——契约的 {@code SecondhandListing} 与
 *       {@code RiderProfile} 都是 {@code additionalProperties: false}，领域没有事实的字段必须
 *       "整个键都不出现"。台架里多发一个 null 键，测试就会对着一份线上不合法的报文点头；</li>
 *   <li>{@code fail-on-unknown-properties: true}——防 Mass Assignment 的那道闸。
 *       本目录里"提交 qualificationLevel 被拒"的用例完全依赖它，关掉就等于把越权面测试改成空跑；</li>
 *   <li>{@code write-dates-as-timestamps: false}——RFC3339 字符串。</li>
 * </ul>
 *
 * <p>令牌语义："seller-token" / "rider-token" 都是 101 校学生，"stranger-token" 是同校无关第三人，
 * "other-school-token" 是 202 校的同一账号，"stale-token" 已被撤销。
 */
final class V2TradeEndpointHarness {

    static final PublicId SELLER = PublicId.random();
    static final PublicId RIDER = PublicId.random();
    static final PublicId STRANGER = PublicId.random();
    static final PublicId LISTING = PublicId.random();
    static final PublicId MEDIA = PublicId.random();

    static final long TENANT = 101L;
    static final Instant T0 = Instant.parse("2026-09-19T08:00:00Z");
    static final String ISO_T0 = "2026-09-19T08:00:00Z";

    private V2TradeEndpointHarness() {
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
        when(tenants.authenticate("seller-token"))
                .thenReturn(new AuthenticatedRequest(seller(TENANT), claims(SELLER, TENANT)));
        when(tenants.authenticate("rider-token"))
                .thenReturn(new AuthenticatedRequest(rider(TENANT), claims(RIDER, TENANT)));
        when(tenants.authenticate("stranger-token"))
                .thenReturn(new AuthenticatedRequest(student(STRANGER, TENANT), claims(STRANGER, TENANT)));
        when(tenants.authenticate("other-school-token"))
                .thenReturn(new AuthenticatedRequest(seller(202L), claims(SELLER, 202L)));
        when(tenants.authenticate("stale-token")).thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        return tenants;
    }

    static ActiveTenant seller(long tenantId) {
        return student(SELLER, tenantId);
    }

    static ActiveTenant rider(long tenantId) {
        return student(RIDER, tenantId);
    }

    static ActiveTenant student(PublicId actor, long tenantId) {
        return new ActiveTenant(actor, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static TokenClaims claims(PublicId actor, long tenantId) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, ActorRole.STUDENT, T0,
                T0.plusSeconds(900));
    }
}

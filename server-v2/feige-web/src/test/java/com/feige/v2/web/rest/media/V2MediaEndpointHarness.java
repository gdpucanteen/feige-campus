package com.feige.v2.web.rest.media;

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
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import org.springframework.http.converter.ResourceHttpMessageConverter;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 媒体端点的公共台架：无容器 standalone MockMvc + 真过滤器链（trace → Bearer 验签）+
 * {@link RestErrorHandler}，应用服务一律 Mockito 替身（{@code MediaApplicationService} 与
 * {@code StudentVerificationApplicationService} 都是真类型，桩打在方法边界上，交付层不碰任何仓储）。
 *
 * <p>与 {@code V2SocialEndpointHarness}/{@code V2MessagingEndpointHarness} 同构但彼此独立：媒体路由的
 * 身份口径是"任意已验签的普通用户 + 当前租户"，改一边不该连带影响另一边。
 *
 * <p>JSON 口径照抄 {@code feige-bootstrap/application.yml} 三行：{@code non_null}（领域没有的事实
 * <em>整个键都不出现</em>，于是 {@code doesNotExist()} 才是真断言）、
 * {@code fail-on-unknown-properties}（防 Mass Assignment）、{@code write-dates-as-timestamps: false}
 * （RFC3339）。{@link V2ValueJsonModule} 保证 {@code PublicId} 与线上一样是 UUID 字符串。
 *
 * <p>令牌语义：{@code student-token} = 101 校已认证学生；{@code other-school-token} = 202 校；
 * {@code stale-token} 已被撤销。
 */
final class V2MediaEndpointHarness {

    static final PublicId STUDENT = PublicId.random();
    static final PublicId MEDIA = PublicId.random();
    static final long TENANT_A = 101L;
    static final long TENANT_B = 202L;
    static final long POLICY_VERSION = 3L;
    static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    static final Instant STAMPED = Instant.parse("2026-03-01T08:30:00Z");
    /** 签名地址到期时刻：断言它按 RFC3339 字符串出，且不带凭据。 */
    static final Instant URL_EXPIRES = Instant.parse("2026-03-01T08:40:00Z");
    static final String SIGNED_URL = "https://oss.example/signed/t101/ab/cd/abcd.0123456789.jpg";
    static final String ISO_URL_EXPIRES = "2026-03-01T08:40:00Z";
    /** 契约 {@code checksumSha256} 的合法取值（64 位小写十六进制）。 */
    static final String SHA256 = "a".repeat(64);

    private V2MediaEndpointHarness() {
    }

    static MockMvc mvc(Object controller, TenantApplicationService tenants) {
        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new RestErrorHandler())
                // standalone 设置会替换默认转换器：除 JSON 外还要保留 byte[]（application/octet-stream）
                // 绑定能力，否则同源代理上传端点在本台架下会 415，测不到真实行为。
                // ResourceHttpMessageConverter 供 /media/{id}/bytes 的流式入参（CT-D2：byte[] 会让
                // Spring 先整段进堆，控制器已改 Resource + 服务端封顶读取）。
                .setMessageConverters(new ByteArrayHttpMessageConverter(), new ResourceHttpMessageConverter(),
                        new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    static TenantApplicationService tenants() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token"))
                .thenReturn(new AuthenticatedRequest(student(TENANT_A), claims(STUDENT, TENANT_A)));
        when(tenants.authenticate("other-school-token"))
                .thenReturn(new AuthenticatedRequest(student(TENANT_B), claims(STUDENT, TENANT_B)));
        when(tenants.authenticate("stale-token"))
                .thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        return tenants;
    }

    /** 组装根喂给媒体侧的认证快照：已认证、认证校 = 当前校、策略版本 3。 */
    static StudentVerificationApplicationService profiles() {
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new VerificationSnapshot(STUDENT, TENANT_A, VerificationStatus.VERIFIED, TENANT_A,
                        SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL, POLICY_VERSION, PublicId.random()));
        return profiles;
    }

    static ActiveTenant student(long tenantId) {
        return new ActiveTenant(STUDENT, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static TokenClaims claims(PublicId actor, long tenantId) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, ActorRole.STUDENT, T0,
                T0.plusSeconds(900));
    }

    // ------------------------------------------------------------------ 领域替身

    /**
     * 归属人 = 当前学生、已过审、未隔离未删除的媒体行；只有 {@code tenantId} 在各用例间变化，
     * 因为本组测试要判的就是"跨校的一行能不能换到签名"。
     */
    static MediaObject mediaObject(long tenantId) {
        return new MediaObject(MEDIA, tenantId, STUDENT, "t" + tenantId + "/ab/cd/abcd.0123456789.jpg",
                "image/jpeg", 2048L, SHA256, "image/jpeg", MediaObject.APPROVED, false, null, STAMPED,
                null, false, 1L);
    }

    static MediaObject pendingUpload() {
        return new MediaObject(MEDIA, TENANT_A, STUDENT, "t" + TENANT_A + "/ab/cd/abcd.0123456789.jpg",
                "image/jpeg", 2048L, SHA256, "image/jpeg", MediaObject.PENDING_UPLOAD, true, null, STAMPED,
                null, false, 1L);
    }

    /** 存储侧凭据：aclVersion 与 signature 都不属于契约形状，测试要确认它们没被顺手带出去。 */
    static BlobStorageGateway.SignedUrl signedUrl() {
        return new BlobStorageGateway.SignedUrl(SIGNED_URL, URL_EXPIRES, "acl-v1", "sig-abcdef");
    }

    /** 契约 {@code MediaCreateRequest} 的合法实例（测试只在需要制造缺陷时改其中一项）。 */
    static String validCreateBody() {
        return createBody(SHA256, 2048L);
    }

    /** 显式构造请求体：缺陷用例改的是具体那一个槽位，不靠字符串替换的巧合。 */
    static String createBody(String checksumSha256, long sizeBytes) {
        return "{\"fileName\":\"photo.jpg\",\"mimeType\":\"image/jpeg\",\"sizeBytes\":" + sizeBytes
                + ",\"checksumSha256\":\"" + checksumSha256 + "\",\"purpose\":\"CONTENT_IMAGE\"}";
    }
}

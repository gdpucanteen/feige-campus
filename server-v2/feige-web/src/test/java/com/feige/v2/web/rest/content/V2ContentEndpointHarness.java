package com.feige.v2.web.rest.content;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.AuthorPresentation;
import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.application.ContentDetailView;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.application.OutletProjection;
import com.feige.v2.content.domain.ContentOutlet;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.port.MediaAccessPort;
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
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationFeature;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 内容/信息流/检索端点测试的公共台架：无容器 standalone MockMvc + 真过滤器链
 * （trace → 认证），应用服务全部 Mockito 替身。token 语义与 {@code V2AdminEndpointHarness} 一致：
 * {@code student-token}=101 校学生、{@code other-token}=202 校学生、{@code stale-token} 已撤销。
 *
 * <p>视图替身一律满足领域记录的构造期不变式（被拒摘要不得带正文、被拒详情不得带评论、
 * 作者被脱敏时不携带真实 ID），否则异常会在打桩实参求值阶段抛出，报出来的却是下一个测试的
 * UnfinishedStubbing。
 */
final class V2ContentEndpointHarness {

    static final PublicId STUDENT = PublicId.random();
    static final PublicId OTHER_SCHOOL_STUDENT = PublicId.random();
    static final PublicId BOARD = PublicId.random();
    static final PublicId AUTHOR = PublicId.random();
    static final PublicId PSEUDONYM = PublicId.random();
    static final PublicId MEDIA = PublicId.random();
    static final long TENANT_A = 101L;
    static final long TENANT_B = 202L;
    static final long POLICY_VERSION = 3L;
    static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    static final String EXCERPT_TEXT = "摘要文本";
    static final String BODY_TEXT = "正文全文";
    /** 领域在脱敏时给出的展示名，直接引用常量以免与 {@code ContentAccessPolicy} 漂移。 */
    static final String MASKED_HANDLE = ContentAccessPolicy.MASKED_AUTHOR_HANDLE;

    private V2ContentEndpointHarness() {
    }

    static TenantApplicationService tenants() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(
                new AuthenticatedRequest(student(TENANT_A), claims(STUDENT, TENANT_A, ActorRole.STUDENT)));
        when(tenants.authenticate("other-token")).thenReturn(
                new AuthenticatedRequest(student(TENANT_B), claims(OTHER_SCHOOL_STUDENT, TENANT_B, ActorRole.STUDENT)));
        when(tenants.authenticate("stale-token"))
                .thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        return tenants;
    }

    static MockMvc mvc(Object controller, TenantApplicationService tenants) {
        // 序列化口径必须与真机一致（application.yml 的 spring.jackson.default-property-inclusion=non_null）：
        // 否则 null 字段会以 `"body":null` 的形式出现在测试看到的 JSON 里，"策略拒绝时不下发正文"
        // 这类断言就成了空断言——省略与下发 null 在契约里是两回事。
        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL))
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    /** 已认证在本校的学生：写路径的 CommandContext 与读路径的 ViewerAccess 都由它派生。 */
    static StudentVerificationApplicationService.VerificationSnapshot snapshot() {
        return new StudentVerificationApplicationService.VerificationSnapshot(STUDENT, TENANT_A,
                VerificationStatus.VERIFIED, TENANT_A, SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL,
                POLICY_VERSION, PublicId.random());
    }

    static ActiveTenant student(long tenantId) {
        return new ActiveTenant(STUDENT, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static TokenClaims claims(PublicId actor, long tenantId, ActorRole role) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, role, T0,
                T0.plusSeconds(900));
    }

    // ------------------------------------------------------------------ 领域视图替身

    /** 放行列摘要：{@code ContentListItem} 的构造期不变式要求 {@code allowed==true}。 */
    static OutletProjection allowedListProjection() {
        return new OutletProjection(ContentOutlet.LIST, true, null, EXCERPT_TEXT, AUTHOR, "小明", POLICY_VERSION);
    }

    static OutletProjection allowedDetailProjection() {
        return new OutletProjection(ContentOutlet.DETAIL, true, null, BODY_TEXT, AUTHOR, "小明", POLICY_VERSION);
    }

    /** 策略拒绝的详情投影：文本必须是占位文案、作者标识必须为空，否则 {@link OutletProjection} 直接抛错。 */
    static OutletProjection deniedDetailProjection() {
        return new OutletProjection(ContentOutlet.DETAIL, false, ErrorCode.STUDENT_VERIFICATION_REQUIRED,
                AccessDecision.MASKED_EXCERPT, null, null, POLICY_VERSION);
    }

    static ContentListItem item(PublicId contentId, ContentType type, ContentStatus status,
                                AuthorPresentation author) {
        return item(contentId, type, status, author, null);
    }

    /** 带标题的列表项：标题走领域脱敏出口，被拒条目不会出现在列表里，所以这里给的就是真实值。 */
    static ContentListItem item(PublicId contentId, ContentType type, ContentStatus status,
                                AuthorPresentation author, String title) {
        return new ContentListItem(contentId, type, status, allowedListProjection(), author, title, BOARD, T0, T0,
                false, POLICY_VERSION, ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, List.of(), List.of(), null, null);
    }

    static ContentDetailView detail(PublicId contentId, OutletProjection body, AuthorPresentation author) {
        return detail(contentId, body, author, List.of(), ContentStatus.PUBLISHED);
    }

    static ContentDetailView detail(PublicId contentId, OutletProjection body, AuthorPresentation author,
                                    List<MediaAccessPort.SignedMedia> media) {
        return detail(contentId, body, author, media, ContentStatus.PUBLISHED);
    }

    /**
     * 详情出口替身。被拒正文（{@code body.allowed()==false}）时评论与失物招领事实必须为空，
     * 否则 {@link ContentDetailView} 的构造期不变式会抛 {@code CONTENT_VISIBILITY_DENIED}。
     */
    static ContentDetailView detail(PublicId contentId, OutletProjection body, AuthorPresentation author,
                                    List<MediaAccessPort.SignedMedia> media, ContentStatus status) {
        return detail(contentId, body, author, media, status, null);
    }

    /** 带标题的详情视图：{@code body} 被拒时标题必须为 null，否则构造期不变式直接抛错。 */
    static ContentDetailView detail(PublicId contentId, OutletProjection body, AuthorPresentation author,
                                    List<MediaAccessPort.SignedMedia> media, ContentStatus status, String title) {
        return detail(contentId, body, author, media, status, title, null);
    }

    /** 带五格统计的详情视图（V-14）：stats=null 表示出口降级/缺席形状。 */
    static ContentDetailView detail(PublicId contentId, OutletProjection body, AuthorPresentation author,
                                    List<MediaAccessPort.SignedMedia> media, ContentStatus status, String title,
                                    com.feige.v2.content.port.ContentStatsQuery.Stats stats) {
        return new ContentDetailView(contentId, TENANT_A, ContentType.POST, status, 1L,
                POLICY_VERSION, body, null, title, null, author, media, List.of(), BOARD, false, false, T0, T0,
                null, List.of(), null, "outlet:detail", false, ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY,
                null, null, null, stats, false, false);
    }

    static AuthorPresentation realAuthor() {
        return AuthorPresentation.of(AUTHOR, "小明", false,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED);
    }

    /** 匿名/被脱敏：对外标识是别名，真实作者 ID 不在视图里。 */
    static AuthorPresentation maskedAuthor() {
        return AuthorPresentation.of(PSEUDONYM, MASKED_HANDLE, true, null);
    }

    static MediaAccessPort.SignedMedia signedMedia() {
        return new MediaAccessPort.SignedMedia(new MediaRef(new MediaRef.PublicMediaId(MEDIA.value()),
                MediaRef.Kind.IMAGE, 2048L, null), "https://oss.example/signed/1", 300L);
    }
}

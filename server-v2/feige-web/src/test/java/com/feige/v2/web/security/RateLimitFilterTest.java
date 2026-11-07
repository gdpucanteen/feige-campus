package com.feige.v2.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.RateLimitDecision;
import com.feige.v2.platform.port.RateLimitStore;
import com.feige.v2.web.config.V2RateLimitProperties.Rule;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 限流过滤器的交付层语义：429 + Retry-After + 标准 envelope、关闭开关直通、
 * 存储故障 fail-open、装配错误（未登记档位）必须响、按登录态/匿名分别取主体。
 */
class RateLimitFilterTest {

    private static final Instant NOW = Instant.parse("2026-09-19T02:00:00Z");
    private static final List<Rule> RULES = List.of(
            new Rule("/api/v2/auth/login", "login", List.of()),
            new Rule("/api/v2/content/", "publish", List.of()),
            new Rule("/api/v2/contents/{id}/comments", "comment", List.of()));

    private final JsonMapper mapper = new JsonMapper();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private RecordingStore store;

    @BeforeEach
    void setUp() {
        store = new RecordingStore();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("超限：429 + Retry-After + RATE_LIMITED envelope（retryable=true），请求不进入业务")
    void rejectsWhenBucketEmpty() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(authenticatedPrincipal());
        store.next = RateLimitDecision.reject(30);
        MockHttpServletRequest request = loginRequest();
        CountingChain chain = new CountingChain();

        filter(true).doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.entered).isZero();
        assertThat(store.calls).hasValue(1);
        assertThat(store.lastScope.get()).isEqualTo("login");
        assertThat(store.lastTenantId.get()).as("登录态带安全租户").isEqualTo(7L);
    }

    @Test
    @DisplayName("未超限放行；429 响应体是标准 envelope 且带 Retry-After 头")
    void envelopeCarriesRetryAfterWhenRejected() throws Exception {
        MockHttpServletResponse allowed = new MockHttpServletResponse();
        store.next = RateLimitDecision.allow();
        filter(true).doFilter(loginRequest(), allowed, new CountingChain());
        assertThat(allowed.getStatus()).isEqualTo(200);

        store.next = RateLimitDecision.reject(30);
        MockHttpServletResponse rejected = new MockHttpServletResponse();
        CountingChain chain = new CountingChain();
        filter(true).doFilter(loginRequest(), rejected, chain);

        assertThat(chain.entered).isZero();
        assertThat(rejected.getStatus()).isEqualTo(ErrorCode.RATE_LIMITED.httpStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isEqualTo("30");
        JsonNode body = body(rejected);
        assertThat(body.get("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(body.get("retryable").asBoolean()).isTrue();
        assertThat(body.get("traceId").asText()).isNotBlank();
    }

    @Test
    @DisplayName("只有被拒才计数，且按档位分开：告警看的是哪个 scope 在校")
    void countsOnlyRejectionsAndSplitsByScope() throws Exception {
        store.next = RateLimitDecision.reject(30);
        filter(true).doFilter(loginRequest(), new MockHttpServletResponse(), new CountingChain());
        filter(true).doFilter(new MockHttpServletRequest("POST", "/api/v2/content/publish"),
                new MockHttpServletResponse(), new CountingChain());

        assertThat(registry.get(V2RateLimitFilter.REJECTED).tag("scope", "login").counter().count())
                .as("scope 用规则里的档位名，不归一化：写错的 scope 必须一眼看得出没在校")
                .isEqualTo(1.0);
        assertThat(registry.get(V2RateLimitFilter.REJECTED).tag("scope", "publish").counter().count())
                .isEqualTo(1.0);

        store.next = RateLimitDecision.allow();
        filter(true).doFilter(loginRequest(), new MockHttpServletResponse(), new CountingChain());
        store.next = RateLimitDecision.reject(30);
        filter(false).doFilter(loginRequest(), new MockHttpServletResponse(), new CountingChain());
        assertThat(registry.get(V2RateLimitFilter.REJECTED).tag("scope", "login").counter().count())
                .as("放行与关闸都不算被拒：把分母一样的东西记进分子，限流告警就自己把自己抬高")
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("总开关关闭：直通且不触仓储——逃生门不能依赖存储可用性")
    void disabledSwitchPassesThrough() throws Exception {
        CountingChain chain = new CountingChain();

        filter(false).doFilter(loginRequest(), new MockHttpServletResponse(), chain);

        assertThat(chain.entered).isEqualTo(1);
        assertThat(store.calls).hasValue(0);
    }

    @Test
    @DisplayName("未配置的路径直通：机制在，但只作用于命中的规则")
    void unmatchedPathSkipsStore() throws Exception {
        CountingChain chain = new CountingChain();

        filter(true).doFilter(new MockHttpServletRequest("GET", "/api/v2/health/ready"),
                new MockHttpServletResponse(), chain);

        assertThat(chain.entered).isEqualTo(1);
        assertThat(store.calls).hasValue(0);
    }

    @Test
    @DisplayName("存储故障 fail-open + WARN：限流兜底不可用不能把全站拖成 5xx")
    void storeFailureFailsOpen() throws Exception {
        store.failure = new IllegalStateException("connection refused");
        CountingChain chain = new CountingChain();

        filter(true).doFilter(loginRequest(), new MockHttpServletResponse(), chain);

        assertThat(chain.entered).isEqualTo(1);
        assertThat(store.calls).hasValue(1);
    }

    @Test
    @DisplayName("未登记档位是装配错误：500 + 可定位 detail，请求不进入业务也不静默放行")
    void unknownScopeFailsLoud() throws Exception {
        store.failure = new IllegalArgumentException("未登记的限流档位: logn");
        MockHttpServletResponse response = new MockHttpServletResponse();
        CountingChain chain = new CountingChain();

        filter(true).doFilter(loginRequest(), response, chain);

        assertThat(chain.entered).isZero();
        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(body(response).get("code").asText()).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    @DisplayName("匿名请求按客户端地址计桶（地址先过 HMAC 算子），登录态按 actorId 计桶")
    void principalSourceFollowsAuthentication() throws Exception {
        filter(true).doFilter(new MockHttpServletRequest("POST", "/api/v2/auth/login"),
                new MockHttpServletResponse(), new CountingChain());
        assertThat(store.lastHash.get()).as("匿名取 remoteAddr").isEqualTo("hash-of:127.0.0.1");
        assertThat(store.lastTenantId.get()).isNull();

        V2Principal principal = authenticatedPrincipal();
        SecurityContextHolder.getContext().setAuthentication(principal);
        filter(true).doFilter(loginRequest(), new MockHttpServletResponse(), new CountingChain());
        assertThat(store.lastHash.get()).isEqualTo("hash-of:" + principal.tenant().actorId().value());
        assertThat(store.lastTenantId.get()).isEqualTo(7L);
    }

    @Test
    @DisplayName("路径匹配与公开集同一套语义：目录前缀要求结尾斜杠，精确路径不误伤兄弟路径")
    void rulesMatchExactlyOrByDirectory() {
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/auth/login")).isEqualTo(RULES.get(0));
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/content/feed")).isEqualTo(RULES.get(1));
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/auth/loginX")).isNull();
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/health/ready")).isNull();
    }

    @Test
    @DisplayName("路径模板：{id} 命中真实 URI，但不许跨 /、不许空段、不串兄弟路径")
    void templateRulesMatchConcreteRequestUris() {
        Rule comment = RULES.get(2);
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/contents/42/comments"))
                .as("2026-10-15 回归：此前只认精确相等，带 {id} 的规则对真实 URI 永不命中").isEqualTo(comment);
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/contents/42/reports"))
                .as("不串到兄弟端点").isNull();
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/contents/42/comments/99"))
                .as("参数段不许跨 /：/{id}/comments 后还有段就不是这个端点").isNull();
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/contents//comments"))
                .as("空参数段不许命中").isNull();
        assertThat(V2RateLimitFilter.match(RULES, "POST", "/api/v2/contentsX"))
                .as("前缀不能串到不存在的兄弟路径").isNull();
    }

    @Test
    @DisplayName("模板规则对真实 URI 真实生效：命中即计桶，超限即 429")
    void templateRuleThrottlesConcreteUri() throws Exception {
        store.next = RateLimitDecision.reject(30);
        MockHttpServletRequest request =
                new MockHttpServletRequest("POST", "/api/v2/contents/42/comments");
        CountingChain chain = new CountingChain();

        filter(true).doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.entered).isZero();
        assertThat(store.lastScope.get()).isEqualTo("comment");
    }

    // ------------------------------------------------------------------ fixtures

    private V2RateLimitFilter filter(boolean enabled) {
        return new V2RateLimitFilter(store, raw -> "hash-of:" + raw, mapper, RULES, enabled,
                TimeProvider.fixed(NOW), registry);
    }

    private static MockHttpServletRequest loginRequest() {
        return new MockHttpServletRequest("POST", "/api/v2/auth/login");
    }

    private static V2Principal authenticatedPrincipal() {
        ActiveTenant tenant = new ActiveTenant(PublicId.random(), 7L, null, ActorRole.STUDENT, 1L, Set.of());
        TokenClaims claims = new TokenClaims("token-1", tenant.actorId(), PublicId.random(), 7L, 1L, 1L,
                ActorRole.STUDENT, NOW.minusSeconds(60), NOW.plusSeconds(600));
        return new V2Principal(tenant, claims);
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return mapper.readTree(new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    private static final class CountingChain extends MockFilterChain {

        private int entered;

        @Override
        public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response) {
            entered++;
        }
    }

    /** 记录调用参数并按脚本返回裁决/异常的假仓储。 */
    private static final class RecordingStore implements RateLimitStore {

        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicReference<String> lastScope = new AtomicReference<>();
        private final AtomicReference<String> lastHash = new AtomicReference<>();
        private final AtomicReference<Long> lastTenantId = new AtomicReference<>();
        private volatile RateLimitDecision next = RateLimitDecision.allow();
        private volatile RuntimeException failure;

        @Override
        public RateLimitDecision tryAcquire(String scope, String principalHash, Long tenantId, Instant now) {
            calls.incrementAndGet();
            lastScope.set(scope);
            lastHash.set(principalHash);
            lastTenantId.set(tenantId);
            RuntimeException failure = this.failure;
            if (failure != null) {
                throw failure;
            }
            return next;
        }
    }

    @Test
    @DisplayName("P2（频控 method 维度）：methods=[POST] 规则只拦写方法，GET 列表不再进写桶")
    void methodScopedRuleMatchesOnlyDeclaredVerb() {
        Rule scoped = new Rule("/api/v2/withdrawals", "withdraw", List.of("POST"));
        Rule unscoped = new Rule("/api/v2/withdrawals", "withdraw", List.of());
        List<Rule> rules = List.of(scoped);

        assertThat(V2RateLimitFilter.match(rules, "POST", "/api/v2/withdrawals")).isEqualTo(scoped);
        assertThat(V2RateLimitFilter.match(rules, "GET", "/api/v2/withdrawals")).isNull();
        // 未声明 methods 的规则 = 不限方法（向后兼容）
        assertThat(V2RateLimitFilter.match(List.of(unscoped), "GET", "/api/v2/withdrawals")).isEqualTo(unscoped);
    }
}

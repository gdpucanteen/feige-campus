package com.feige.v2.web.security;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.RateLimitDecision;
import com.feige.v2.platform.port.RateLimitStore;
import com.feige.v2.web.config.V2RateLimitProperties.Rule;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.observability.V2MetricsFilter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 分层限流过滤器：命中的路径在进入业务前先向 {@link RateLimitStore} 取一个令牌，
 * 取不到就 429 + {@code Retry-After} + 标准 envelope（{@code RATE_LIMITED}，retryable=true）。
 *
 * <p>位置在认证之后（注册序在 {@code springSecurityFilterChain} 之后）：
 * 登录态请求按 actorId 计桶，匿名请求按客户端 IP 计桶。匿名那一档取的是 {@code getRemoteAddr()}，
 * 而它的值由 {@code server.forward-headers-strategy: framework} 注册的 {@code ForwardedHeaderFilter}
 * 按 {@code X-Forwarded-For} 最左项改写而来——该类没有可信代理白名单，头可不可信只取决于边缘有没有覆写它
 * （缺口与补法见 docs/operations/V2-OPERATIONS.md 第 6 节、第 7 节）。
 * 别在这里写 {@code server.tomcat.remoteip.*}：那是 {@code native} 策略下的键，本进程没走那条路，
 * 而在 {@code framework} 下补 {@code remoteip.remote-ip-header} 只会让 Tomcat 另装一个 RemoteIpValve，
 * 同一份 XFF 被改两轮。
 * 桶 key 一律经 HMAC 摘要（{@code principalHasher}），IP/账号明文不进桶表与日志。

 *
 * <p>失败语义是刻意分档的：
 * <ul>
 *   <li>仓储拒绝（含 CAS 竞争耗尽）→ 429，这是限流器在工作；</li>
 *   <li>仓储故障（连接断、表锁死）→ 放行 + WARN：限流兜底不可用时不能把全站拖成 5xx，
 *       档位目录外的 scope 是装配错误，另当别论；</li>
 *   <li>scope 未登记（{@link IllegalArgumentException}）→ 500 envelope：配置打错必须响，
 *       静默放行等于这条规则从未存在过，而运维以为它存在。</li>
 * </ul>
 *
 * <p>每一次 429 都记一条 {@code feige_v2_rate_limit_rejected_total{scope}}（OBSERVABILITY.md 第 6 节）。
 * 只记被拒、不记放行：这一族的看法是"哪个档位在校"，分母另有 {@code feige_v2_http_requests_total}。
 */
public final class V2RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(V2RateLimitFilter.class);

    /** Micrometer 注册名；Prometheus 侧为 {@code feige_v2_rate_limit_rejected_total}。 */
    public static final String REJECTED = "feige.v2.rate.limit.rejected";

    private final RateLimitStore store;
    private final UnaryOperator<String> principalHasher;
    private final JsonMapper mapper;
    private final List<Rule> rules;
    private final boolean enabled;
    private final TimeProvider time;
    private final MeterRegistry registry;

    public V2RateLimitFilter(RateLimitStore store, UnaryOperator<String> principalHasher, JsonMapper mapper,
                             List<Rule> rules, boolean enabled, TimeProvider time, MeterRegistry registry) {
        this.store = store;
        this.principalHasher = principalHasher;
        this.mapper = mapper;
        this.rules = List.copyOf(rules);
        this.enabled = enabled;
        this.time = time;
        this.registry = registry;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!enabled) {
            chain.doFilter(request, response);
            return;
        }
        // P2（频控 method 维度）：method 参与匹配——写桶不再吞掉同路径的读请求
        Rule rule = match(rules, request.getMethod(), request.getRequestURI());
        if (rule == null) {
            chain.doFilter(request, response);
            return;
        }
        RateLimitDecision decision;
        try {
            decision = store.tryAcquire(rule.scope(), principalHasher.apply(rawPrincipalOf(request)),
                    tenantIdOf(request), time.now());
        } catch (IllegalArgumentException ex) {
            // 档位名打错这类装配错误：响给运维（500 + 可定位 detail），不能当"无限流"处理
            response.setStatus(ErrorCode.INTERNAL_ERROR.httpStatus());
            respond(request, response, ErrorCode.INTERNAL_ERROR, "限流档位未登记: " + rule.scope());
            return;
        } catch (RuntimeException ex) {
            log.warn("限流存储不可用，本次放行 scope={} path={}", rule.scope(), request.getRequestURI(), ex);
            chain.doFilter(request, response);
            return;
        }
        if (!decision.allowed()) {
            reject(request, response, rule, decision);
            return;
        }
        chain.doFilter(request, response);
    }

    /** 已编译路径模板的缓存（模板条数是配置量级，无界增长风险可忽略）。 */
    private static final Map<String, Pattern> TEMPLATE_CACHE = new ConcurrentHashMap<>();

    /**
     * 三种匹配语义，按 prefix 形状分派：
     * <ul>
     *   <li>以 {@code /} 结尾：目录前缀（{@code startsWith}）；</li>
     *   <li>内含 {@code {param}}：路径模板——每个 {@code {param}} 段匹配单个非空 path segment；</li>
     *   <li>其余：精确路径（{@code equals}）。</li>
     * </ul>
     *
     * <p>模板分支是 2026-10-15 补的：此前只有"目录前缀 or 精确相等"两态，而
     * {@code /api/v2/contents/{id}/comments} 这类带路径参数的规则对真实 URI
     * （{@code /api/v2/contents/42/comments}）永远不相等——配置和对账测试都绿着，
     * 评论/举报/资金端点实际上一个请求都没被限流。对账测试的镜像同步改为模板语义。
     */
    static Rule match(List<Rule> rules, String method, String path) {
        for (Rule rule : rules) {
            if (matches(rule.pathPrefix(), path) && methodMatches(rule, method)) {
                return rule;
            }
        }
        return null;
    }

    /** P2（频控 method 维度）：规则未声明 methods = 不限方法；声明了 = 请求方法必须在列。 */
    private static boolean methodMatches(Rule rule, String method) {
        return rule.methods().isEmpty() || rule.methods().contains(method);
    }

    private static boolean matches(String prefix, String path) {
        if (prefix.endsWith("/")) {
            return path.startsWith(prefix);
        }
        if (!prefix.contains("{")) {
            return path.equals(prefix);
        }
        return templateOf(prefix).matcher(path).matches();
    }

    /**
     * 路径模板 → 正则：字面段原样引用，{@code {param}} 段匹配 {@code [^/]+}
     * （不许跨 {@code /}、不许匹配空段——否则 {@code /a//b} 也会命中）。
     * {@code {param}} 必须独占一个 segment；半截模板（{@code /a{id}b}）没有可预期语义，直接炸响。
     *
     * <p>段间用单个 {@code /} 连接（{@code split} 的首个元素是前导斜杠留下的空串，
     * 不能每段再各补一条斜杠——那会拼出 {@code //api/...} 对真实 URI 永不命中）。
     */
    static Pattern templateOf(String prefix) {
        return TEMPLATE_CACHE.computeIfAbsent(prefix, key -> {
            String[] segments = key.split("/", -1);
            String[] parts = new String[segments.length];
            for (int index = 0; index < segments.length; index++) {
                String segment = segments[index];
                if (segment.length() >= 2 && segment.startsWith("{") && segment.endsWith("}")) {
                    parts[index] = "[^/]+";
                } else if (segment.contains("{")) {
                    throw new IllegalStateException("路径模板的 {param} 必须独占一个 path segment: " + key);
                } else {
                    parts[index] = Pattern.quote(segment);
                }
            }
            return Pattern.compile(String.join("/", parts));
        });
    }

    /** 登录态按 actorId 计桶（令牌里的服务端事实）；匿名按客户端地址，两者都会再过 HMAC。 */
    static String rawPrincipalOf(HttpServletRequest request) {
        return V2Principal.from(request)
                .map(principal -> principal.tenant().actorId().value())
                .orElseGet(request::getRemoteAddr);
    }

    private static Long tenantIdOf(HttpServletRequest request) {
        return V2Principal.from(request)
                .map(principal -> principal.tenant().tenantId())
                .orElse(null);
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, Rule rule,
                        RateLimitDecision decision) throws IOException {
        // scope 用规则里的原始档位名，不做归一化：目录里少一个 scope 就是配置打错，
        // 归一化会把这个错洗成"看不见的 429"。
        registry.counter(REJECTED, "scope", rule.scope()).increment();
        response.setStatus(ErrorCode.RATE_LIMITED.httpStatus());
        response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
        respond(request, response, ErrorCode.RATE_LIMITED, null);
    }

    private void respond(HttpServletRequest request, HttpServletResponse response, ErrorCode code, String detail)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        V2MetricsFilter.recordErrorCode(request, code);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        mapper.writeValue(response.getOutputStream(), ApiErrorEnvelope.of(code, detail, TraceIdFilter.of(request)));
    }
}

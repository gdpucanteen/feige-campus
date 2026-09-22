package com.feige.v2.web.observability;

import java.io.IOException;

import com.feige.v2.kernel.error.ErrorCode;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 请求分母计数（OBSERVABILITY.md 第 3.3 节的 {@code feige_v2_http_requests_total}）。
 *
 * <p>它存在的理由不是"看 QPS"，而是比率类告警的分母。但要按规则文件逐条读，不能按"命中率类告警"
 * 这个统称想当然：{@code v2-alerts.yml} 里三条 {@code 分子 / 分母} 形状的告警，
 * <b>只有</b> {@code V2TenantMismatchRate} 用本指标做分母（另两条除的是自己的
 * {@code payment_callback_received_total} 与 {@code content_reads_total}）。
 * 分母不存在时 {@code clamp_min(rate(...), 1)} 会把分母钉成 1，于是那条告警退化成
 * "绝对次数超过阈值"——看起来还在告警，实际判据已经换了，而且换得更灵敏（更容易在流量低谷误报）。
 * 这种"门禁还在但含义变了"的退化，比直接缺指标更难被发现。
 *
 * <p>反过来也要如实：注册好分母并不等于 {@code V2TenantMismatchRate} 就活了——它的分子
 * {@code feige_v2_tenant_mismatch_total} 还没打点，这条 critical 告警今天仍恒不响。
 * "哪条比率告警缺哪一半"由 {@code scripts/v2/check-metrics-contract.mjs} 的 C7 逐条判定，
 * 不靠本注释维护（本注释在 VC-176 就写错过一次，见台账 §16）。
 *
 * <p>{@code route} 取 Spring 匹配到的路径模板（{@code /api/v2/orders/{orderPublicId}}），
 * 不是实际 URI：用 URI 会把每个订单号变成一个时间序列，Prometheus 端会被自己的业务撑爆。
 * 没匹配到处理器（404、被安全过滤器提前拒掉）时记为 {@code UNMAPPED}，
 * 这样"未映射"本身是可数的，而不是悄悄从分母里消失。
 *
 * <p>位置排在所有会拒请求的过滤器之前（traceId 之后一位）：闸门拒掉的请求也要进分母，
 * 否则 426/451/429 这一批会被算成"没发生过"，命中率类告警的分母就只剩成功请求。
 */
public final class V2MetricsFilter extends OncePerRequestFilter {

    /** Micrometer 注册名；Prometheus 侧按 {@code feige_v2_http_requests_total} 暴露（点转下划线 + 计数器后缀）。 */
    public static final String REQUESTS = "feige.v2.http.requests";

    /** 请求属性名：错误响应的产生者用它把错误码交给本过滤器。 */
    public static final String ERROR_CODE_ATTRIBUTE = "feige.v2.metrics.errorCode";

    public static final String UNMAPPED_ROUTE = "UNMAPPED";
    public static final String NO_ERROR = "NONE";

    private final MeterRegistry registry;

    public V2MetricsFilter(MeterRegistry registry) {
        this.registry = registry;
    }

    /**
     * 由写错误响应的地方调用（{@code RestErrorHandler} 与各安全过滤器）。
     *
     * <p>为什么用请求属性而不是在过滤器里解析响应体：错误信封有四个不同的产生点，
     * 让它们各自登记一次结论，比在本过滤器里读一遍响应体再反解 JSON 便宜且不会漏。
     */
    public static void recordErrorCode(HttpServletRequest request, ErrorCode code) {
        if (request != null && code != null) {
            request.setAttribute(ERROR_CODE_ATTRIBUTE, code.code());
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } finally {
            registry.counter(REQUESTS,
                            "route", route(request),
                            "method", request.getMethod(),
                            "status", Integer.toString(response.getStatus()),
                            "errorCode", errorCode(request))
                    .increment();
        }
    }

    static String route(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern == null ? UNMAPPED_ROUTE : pattern.toString();
    }

    static String errorCode(HttpServletRequest request) {
        Object code = request.getAttribute(ERROR_CODE_ATTRIBUTE);
        return code == null ? NO_ERROR : code.toString();
    }
}

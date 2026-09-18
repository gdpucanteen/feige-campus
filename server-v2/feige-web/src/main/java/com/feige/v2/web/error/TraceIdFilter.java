package com.feige.v2.web.error;

import java.io.IOException;

import com.feige.v2.kernel.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * trace 关联：入站 {@code traceparent} 决定本次调用的 traceId，写进 MDC 与响应头。
 *
 * <p>客户端可以自带 traceparent（用于串起自己的重试链），因此这里对长度与字符集做硬校验：
 * 未清洗的值会原样出现在日志与错误响应体里，是日志注入与响应头注入的常见入口。
 */
public final class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Feige-Trace-Id";
    public static final String W3C_HEADER = "traceparent";
    public static final String MDC_KEY = "traceId";
    private static final String ATTRIBUTE = TraceIdFilter.class.getName() + ".traceId";
    private static final int MAX_LENGTH = 64;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = resolve(request);
        request.setAttribute(ATTRIBUTE, traceId);
        MDC.put(MDC_KEY, traceId);
        response.setHeader(HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    /** 供异常处理与控制器读取；缺省时自行生成，保证任何响应都带得走一个可查的标识。 */
    public static String of(HttpServletRequest request) {
        Object value = request.getAttribute(ATTRIBUTE);
        return value instanceof String text && !text.isBlank() ? text : newTraceId();
    }

    private static String resolve(HttpServletRequest request) {
        String incoming = request.getHeader(HEADER);
        if (incoming != null && isSafe(incoming)) {
            return incoming;
        }
        String fromW3c = traceIdFromTraceparent(request.getHeader(W3C_HEADER));
        return fromW3c != null ? fromW3c : newTraceId();
    }

    /** W3C traceparent: {@code 00-<32hex>-<16hex>-<2hex>}，取 32 位 trace-id。 */
    public static String traceIdFromTraceparent(String headerValue) {
        if (headerValue == null) {
            return null;
        }
        String[] parts = headerValue.trim().split("-");
        if (parts.length < 4 || parts[1].length() != 32 || parts[2].length() != 16) {
            return null;
        }
        return isHex(parts[1]) && isHex(parts[2]) ? parts[1] : null;
    }

    private static boolean isSafe(String value) {
        if (value.length() > MAX_LENGTH) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == ':';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return true;
    }

    private static String newTraceId() {
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }

    /** 供过滤器链之外的地方（如 WebSocket 握手）取用；缺省即拒绝，避免"没有 trace 的写操作"。 */
    public static String require(HttpServletRequest request) {
        String traceId = of(request);
        if (traceId == null || traceId.isBlank()) {
            throw ErrorCode.INTERNAL_ERROR.of("缺少 traceId");
        }
        if (traceId.length() > MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("traceId 超过 " + MAX_LENGTH + " 字符");
        }
        return traceId;
    }
}

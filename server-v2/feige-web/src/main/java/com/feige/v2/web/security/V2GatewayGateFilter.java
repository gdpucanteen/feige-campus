package com.feige.v2.web.security;

import java.io.IOException;
import java.util.List;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.observability.V2MetricsFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 发布期闸门：客户端版本下限 + 全局停写。
 *
 * <p>版本闸门的存在理由不是"提示升级"，而是 V1/V2 不能同时在线：旧客户端携带旧字段、旧路由，
 * 放它进来就等于允许两套协议并存。低于下限的请求必须在进入业务前拿到 426。
 *
 * <p>停写放行 GET/HEAD/OPTIONS 与支付回调：回调是渠道对既成事实的通知，拒收会让用户已付的钱
 * 找不到归属，只能靠对账人工补，比继续写入更危险。
 */
public final class V2GatewayGateFilter extends OncePerRequestFilter {

    public static final String CLIENT_VERSION_HEADER = "X-Client-Version";

    private final JsonMapper mapper;
    private final String minimumClientVersion;
    private final WriteGate writeGate;
    private final List<String> exemptPaths;

    public V2GatewayGateFilter(JsonMapper mapper, String minimumClientVersion, WriteGate writeGate,
                               List<String> exemptPaths) {
        this.mapper = mapper;
        this.minimumClientVersion = minimumClientVersion == null ? "2.0.0" : minimumClientVersion.trim();
        this.writeGate = writeGate;
        this.exemptPaths = List.copyOf(exemptPaths);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!exempt(request)) {
            ErrorCode rejection = check(request);
            if (rejection != null) {
                respond(request, response, rejection);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private ErrorCode check(HttpServletRequest request) {
        ErrorCode version = checkVersion(request.getHeader(CLIENT_VERSION_HEADER));
        if (version != null) {
            return version;
        }
        if (writeGate.frozen() && isWrite(request.getMethod())) {
            return ErrorCode.WRITE_FROZEN;
        }
        return null;
    }

    private ErrorCode checkVersion(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return ErrorCode.CLIENT_UPGRADE_REQUIRED;
        }
        try {
            return compare(headerValue.trim(), minimumClientVersion) < 0 ? ErrorCode.CLIENT_UPGRADE_REQUIRED : null;
        } catch (IllegalArgumentException ex) {
            // 版本号解析不了按"旧客户端"处理：宁可拒绝也不放未知协议进来。
            return ErrorCode.CLIENT_UPGRADE_REQUIRED;
        }
    }

    private static boolean isWrite(String method) {
        return switch (method.toUpperCase()) {
            case "GET", "HEAD", "OPTIONS" -> false;
            default -> true;
        };
    }

    private boolean exempt(HttpServletRequest request) {
        String path = request.getRequestURI();
        if ("GET".equals(request.getMethod()) && path.matches(
                "/api/v2/agreements/images/[0-9a-f-]{36}/preview")) return true;
        return exemptPaths.stream().anyMatch(path::startsWith);
    }

    private void respond(HttpServletRequest request, HttpServletResponse response, ErrorCode code) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        V2MetricsFilter.recordErrorCode(request, code);
        response.setStatus(code.httpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        mapper.writeValue(response.getOutputStream(), ApiErrorEnvelope.of(code, null, TraceIdFilter.of(request)));
    }

    /** 点分十进制语义版本比较：只比较数字段，{@code 2.0.0-beta} 与 {@code 2.0.0} 视为同版。 */
    static int compare(String left, String right) {
        int[] a = segments(left);
        int[] b = segments(right);
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int l = i < a.length ? a[i] : 0;
            int r = i < b.length ? b[i] : 0;
            if (l != r) {
                return Integer.compare(l, r);
            }
        }
        return 0;
    }

    private static int[] segments(String version) {
        String numeric = version.split("[-+]", 2)[0];
        String[] parts = numeric.split("\\.");
        int[] result = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            result[i] = Integer.parseInt(parts[i]);
        }
        return result;
    }
}

package com.feige.v2.web.security;

import java.io.IOException;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.config.AdminIpWhitelistProperties;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.observability.V2MetricsFilter;

import java.util.function.Supplier;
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
 * 管理后台 IP 白名单过滤器：仅作用于 {@code /api/v2/admin/**}。
 *
 * <p>位置在 Spring Security 过滤器链<b>之前</b>：被拦的 IP 连认证开销都不花，也不会在登录失败计数里留痕——
 * 它们根本不是来登录的，是在扫管理后台入口。白名单留空时 {@link Matcher#EMPTY} 恒放行，
 * 与"未配置 = 不限制"的默认行为一致。
 *
 * <p>V88 起白名单从 {@code application.yml} 迁到数据库（{@code admin_ip_whitelist}）：
 * matcher 由 {@code matcherSource} 每请求取一次（供应器内部带 5s 短缓存），管理端增删后最多 5 秒
 * 生效，无需重启。供应器为 null 或取不到 matcher 时按 {@link Matcher#EMPTY}（不限制）处理——
 * 白名单读库抖动不能把整个管理后台挡在门外。
 *
 * <p>拒绝响应是标准 envelope（{@link ErrorCode#ACCESS_DENIED}，403），与全局错误格式同形，
 * 前端无需为它单独写解析。
 *
 * <p>R-13 补充：运行期语义未变（空表 fail-open），但 prod 由启动校验
 * {@code AdminIpWhitelistStartupCheck}（{@code feige.v2.admin.require-configured=true}）
 * 在装配期拒绝空表启动——生产不会带着空表跑起来。
 */
public final class AdminIpWhitelistFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AdminIpWhitelistFilter.class);

    private final Supplier<AdminIpWhitelistProperties.Matcher> matcherSource;
    private final JsonMapper mapper;

    public AdminIpWhitelistFilter(Supplier<AdminIpWhitelistProperties.Matcher> matcherSource, JsonMapper mapper) {
        this.matcherSource = matcherSource == null ? () -> AdminIpWhitelistProperties.Matcher.EMPTY : matcherSource;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 前缀判定必须用"与 MVC 路由同一坐标"的规范化路径：容器会解码百分号并剥掉矩阵参数
        // （/api/v2/admin;x/... 仍会路由到 /api/v2/admin/...），只看原始 URI 会让白名单被
        // "/api/v2/%61dmin/..."、"/api/v2/admin;x/..." 这类形状整段跳过。
        String path = normalizedPath(request.getRequestURI());
        if (!path.startsWith("/api/v2/admin/")) {
            chain.doFilter(request, response);
            return;
        }
        String clientIp = request.getRemoteAddr();
        AdminIpWhitelistProperties.Matcher matcher = matcherSource.get();
        if (matcher == null) {
            matcher = AdminIpWhitelistProperties.Matcher.EMPTY;
        }
        if (matcher.allows(clientIp)) {
            chain.doFilter(request, response);
            return;
        }
        // 命中即记一条应用日志：白名单被扫本身就是攻击面信号，但不进登录失败计数。
        log.warn("管理后台 IP 不在白名单: ip={} path={}", clientIp, path);
        V2MetricsFilter.recordErrorCode(request, ErrorCode.ACCESS_DENIED);
        response.setStatus(ErrorCode.ACCESS_DENIED.httpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        mapper.writeValue(response.getOutputStream(),
                ApiErrorEnvelope.of(ErrorCode.ACCESS_DENIED, "访问来源 IP 不在管理后台白名单",
                        TraceIdFilter.of(request)));
    }

    /**
     * 与细闸共用同一套路径规范化（解码 + 剥矩阵参数 + 折叠点段）。
     *
     * <p>畸形编码解不开时退回原始 URI：后面的 MVC/认证仍会拒绝畸形请求，但绝不把它当成
     * "/api/v2/admin/xxx" 的等价物放行；最坏结果也只是这条请求继续走认证，不会绕开 IP 白名单
     * 拿到管理端数据（畸形路径进不了任何 handler）。
     */
    private static String normalizedPath(String rawPath) {
        try {
            return AdminPermissionInterceptor.canonicalize(rawPath);
        } catch (RuntimeException malformed) {
            return rawPath == null ? "" : rawPath;
        }
    }
}

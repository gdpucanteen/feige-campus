package com.feige.v2.web.security;

import java.io.IOException;
import java.util.List;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bearer 令牌验签并建立 {@link V2Principal}；V2 唯一的认证入口。
 *
 * <p>过滤器抛出的异常不会经过 {@code @RestControllerAdvice}（它在 DispatcherServlet 之前），
 * 因此这里自己把 {@link V2Exception} 写成 {@link ApiErrorEnvelope}，保证 401 也带稳定错误码与 traceId。
 *
 * <p>{@code publicPaths} 只表示"没有令牌也允许继续"，不表示"忽略令牌"：带了坏令牌的公开请求仍然被拒，
 * 否则攻击者可以用一个过期令牌把公开接口变成静默降级通道。
 */
public final class V2AuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(V2AuthenticationFilter.class);
    private static final String BEARER = "Bearer ";

    private final TenantApplicationService tenants;
    private final ObjectMapper mapper;
    private final List<String> publicPaths;

    public V2AuthenticationFilter(TenantApplicationService tenants, ObjectMapper mapper, List<String> publicPaths) {
        this.tenants = tenants;
        this.mapper = mapper;
        this.publicPaths = List.copyOf(publicPaths);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || header.isBlank()) {
            if (isPublic(request)) {
                chain.doFilter(request, response);
            } else {
                reject(request, response, ErrorCode.TENANT_CONTEXT_MISSING, "缺少访问令牌");
            }
            return;
        }
        if (!header.startsWith(BEARER)) {
            reject(request, response, ErrorCode.TENANT_CONTEXT_MISSING, "Authorization 头必须是 Bearer 方案");
            return;
        }
        try {
            TenantApplicationService.AuthenticatedRequest authenticated =
                    tenants.authenticate(header.substring(BEARER.length()).trim());
            SecurityContextHolder.getContext().setAuthentication(
                    new V2Principal(authenticated.tenant(), authenticated.claims()));
            chain.doFilter(request, response);
        } catch (V2Exception ex) {
            // 只记错误码与路径：令牌明文、账号名可能出现在 detail 里，不进日志。
            log.warn("令牌验签失败 code={} path={}", ex.errorCode().code(), request.getRequestURI());
            reject(request, response, ex.errorCode(), ex.detail());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private boolean isPublic(HttpServletRequest request) {
        String path = request.getRequestURI();
        for (String prefix : publicPaths) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, ErrorCode code, String detail)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        int status = code.httpStatus();
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        mapper.writeValue(response.getOutputStream(),
                ApiErrorEnvelope.of(code, detail, com.feige.v2.web.error.TraceIdFilter.of(request)));
    }
}

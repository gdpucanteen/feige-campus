package com.feige.v2.web.security;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.domain.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 已验签的请求主体：把 {@link ActiveTenant} 与令牌声明一起交给下游。
 *
 * <p>{@code ActiveTenant} 只从令牌声明构造（见 {@code TenantApplicationService#authenticate}），
 * 因此这里的租户不可能被请求体或查询参数改写——这是全库越权面的第一道收口。
 */
public final class V2Principal implements Authentication {

    private static final long serialVersionUID = 1L;

    private final ActiveTenant tenant;
    private final TokenClaims claims;

    public V2Principal(ActiveTenant tenant, TokenClaims claims) {
        this.tenant = Objects.requireNonNull(tenant, "tenant");
        this.claims = Objects.requireNonNull(claims, "claims");
    }

    public ActiveTenant tenant() {
        return tenant;
    }

    public TokenClaims claims() {
        return claims;
    }

    @Override
    public java.util.Collection<? extends GrantedAuthority> getAuthorities() {
        return java.util.List.of(new SimpleGrantedAuthority("ROLE_" + tenant.role().name()));
    }

    @Override
    public Object getCredentials() {
        // 不把令牌明文放进 Authentication：它会被 Spring Security 的日志与序列化路径带出去。
        return "[redacted]";
    }

    @Override
    public Object getDetails() {
        return claims;
    }

    @Override
    public Object getPrincipal() {
        return tenant;
    }

    @Override
    public boolean isAuthenticated() {
        return true;
    }

    @Override
    public void setAuthenticated(boolean isAuthenticated) {
        if (!isAuthenticated) {
            throw new IllegalArgumentException("已验签主体不能被降级为未认证");
        }
    }

    @Override
    public String getName() {
        return tenant.actorId().value();
    }

    /** 从当前请求解析主体；未登录时 empty，由调用方决定是拒绝还是按匿名处理。 */
    public static Optional<V2Principal> from(HttpServletRequest request) {
        Authentication authentication =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof V2Principal principal) {
            return Optional.of(principal);
        }
        return Optional.empty();
    }

    @Override
    public String toString() {
        return "V2Principal{actor=" + tenant.actorId() + ", tenant=" + tenant.tenantId()
                + ", role=" + tenant.role() + '}';
    }
}

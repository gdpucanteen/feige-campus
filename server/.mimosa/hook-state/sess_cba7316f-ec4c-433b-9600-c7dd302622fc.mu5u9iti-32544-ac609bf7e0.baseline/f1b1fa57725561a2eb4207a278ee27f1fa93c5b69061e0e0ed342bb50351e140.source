package com.feige.web.security;

import com.feige.common.constant.CommonConstants;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.ClientIpUtils;
import com.feige.service.config.BusinessMetrics;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Collections;
import java.util.List;

/**
 * 分布式限流AOP切面 — 基于 Redis + Lua 脚本实现原子滑动窗口限流
 *
 * 支持按 IP / 用户 / 全局 三种维度限流，
 * 适用于多实例部署环境，限流计数共享 Redis。
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {

    private final StringRedisTemplate redisTemplate;

    /**
     * C2-5(可观测性审计): 限流触发计数指标。
     * 字段注入(required=false)不改既有构造器签名（RateLimitAspectTest 按 1 参构造），
     * 单测未注入时为 null，打点处判空跳过。
     */
    @Autowired(required = false)
    private BusinessMetrics businessMetrics;

    /**
     * Lua 脚本: 原子 INCR + EXPIRE 限流
     * 返回 1 = 放行, 0 = 拒绝
     * SVC-013修复: 始终设置 EXPIRE（不检查 current == 1），
     * 防止因外部操作或 Redis 异常导致 key 无 TTL 而永不过期
     */
    private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT;

    static {
        RATE_LIMIT_SCRIPT = new DefaultRedisScript<>();
        RATE_LIMIT_SCRIPT.setScriptText(
            "local key = KEYS[1] " +
            "local limit = tonumber(ARGV[1]) " +
            "local window = tonumber(ARGV[2]) " +
            "local current = redis.call('INCR', key) " +
            "redis.call('EXPIRE', key, window) " +
            "if current > limit then " +
            "  return 0 " +
            "else " +
            "  return 1 " +
            "end"
        );
        RATE_LIMIT_SCRIPT.setResultType(Long.class);
    }

    @Around("@annotation(rateLimit)")
    public Object around(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
        String limiterName = rateLimit.name();
        int limit = rateLimit.limit();
        int window = rateLimit.window();
        String keyType = rateLimit.key();

        // 构建限流 key
        String identity = resolveIdentity(keyType, joinPoint);
        String redisKey = CommonConstants.RATE_LIMIT_KEY + limiterName + ":" + keyType + ":" + identity;

        // 执行 Lua 脚本原子限流
        // INFRA-013修复: Redis宕机时采用fail-close策略，拒绝请求而非放行
        // 安全原则: 限流服务不可用时，受保护端点应拒绝访问，防止被攻击者利用Redis故障绕过限流
        Long allowed;
        try {
            allowed = redisTemplate.execute(
                RATE_LIMIT_SCRIPT,
                Collections.singletonList(redisKey),
                String.valueOf(limit),
                String.valueOf(window)
            );
        } catch (Exception e) {
            log.error("Redis限流服务异常，fail-close拒绝请求: name={}, method={}, err={}",
                    limiterName, joinPoint.getSignature().toShortString(), e.getMessage(), e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR,
                    "服务暂时不可用，请稍后再试");
        }

        if (allowed == null || allowed == 0) {
            log.warn("分布式限流触发: name={}, key={}, limit={}/{}s, method={}",
                    limiterName, redisKey, limit, window,
                    joinPoint.getSignature().toShortString());
            // C2-5(可观测性审计): 限流触发打点 — 供"限流高频触发"告警与撞库/爆破排查使用
            if (businessMetrics != null) {
                businessMetrics.incrementRateLimitRejected(limiterName);
            }
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS,
                    "请求过于频繁，请稍后再试");
        }

        return joinPoint.proceed();
    }

    /**
     * 根据限流维度解析限流标识
     */
    private String resolveIdentity(String keyType, ProceedingJoinPoint joinPoint) {
        switch (keyType) {
            case "ip":
                return getClientIp();
            case "user":
                String userId = getCurrentUserId();
                return userId != null ? userId : getClientIp();
            case "global":
                return "all";
            default:
                return getClientIp();
        }
    }

    /**
     * 获取客户端真实IP — 委托 ClientIpUtils 统一处理可信代理判断
     */
    private String getClientIp() {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) return "unknown";
            return ClientIpUtils.getClientIp(attrs.getRequest());
        } catch (Exception e) {
            log.warn("获取客户端IP失败: {}", e.getMessage());
            return "unknown";
        }
    }

    /**
     * 从当前线程上下文获取登录用户ID
     * JwtAuthenticationFilter 会将 userId 存入 request attribute
     */
    private String getCurrentUserId() {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) return null;

            HttpServletRequest request = attrs.getRequest();
            Object userId = request.getAttribute("userId");
            return userId != null ? userId.toString() : null;
        } catch (Exception e) {
            return null;
        }
    }
}

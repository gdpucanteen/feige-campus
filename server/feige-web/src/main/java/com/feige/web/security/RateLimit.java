package com.feige.web.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 限流注解 — 基于 Redis 分布式限流（按IP/用户维度）
 *
 * 用法示例:
 *   按 IP 限流: @RateLimit(key = "ip", limit = 10, window = 60)  — 每60秒每IP最多10次
 *   全局限流:   @RateLimit(key = "global", limit = 100, window = 1) — 每秒全局100次
 *
 * 常用配置:
 *   - auth 登录:  @RateLimit(key = "ip", limit = 10, window = 60)
 *   - refresh:    @RateLimit(key = "ip", limit = 5, window = 60)
 *   - 发帖:       @RateLimit(key = "user", limit = 3, window = 300)
 *   - 评论:       @RateLimit(key = "user", limit = 5, window = 60)
 *   - 点赞:       @RateLimit(key = "user", limit = 30, window = 60)
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    /**
     * 限流维度:
     * "ip" — 按客户端IP地址限流（适用于公开接口：登录、注册、发送验证码等）
     * "user" — 按当前登录用户ID限流（适用于已认证接口：发帖、评论、点赞等）
     * "global" — 全局限流（不区分IP/用户，保护后端服务）
     */
    String key() default "ip";

    /**
     * 时间窗口内允许的最大请求数
     */
    int limit() default 100;

    /**
     * 时间窗口大小（秒）
     */
    int window() default 60;

    /**
     * 限流器名称（用于日志和监控，可选）
     */
    String name() default "default";
}

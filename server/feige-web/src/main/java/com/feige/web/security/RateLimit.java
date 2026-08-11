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
 * BUG-P2-23修复: 新增预设级别常量，统一限流策略分级:
 *   - 核心写入接口（发帖/评论/支付）: 严格限流，防止滥用
 *   - 查询接口: 适当放宽，保障用户体验
 *   - 公开接口（登录/注册）: 按 IP 限流，防止暴力攻击
 *
 * 常用配置:
 *   - auth 登录:  @RateLimit(key = "ip", limit = 10, window = 60)
 *   - refresh:    @RateLimit(key = "ip", limit = 5, window = 60)
 *   - 发帖:       @RateLimit(key = "user", limit = 3, window = 300)   [STRICT]
 *   - 评论:       @RateLimit(key = "user", limit = 10, window = 60)   [MODERATE]
 *   - 点赞:       @RateLimit(key = "user", limit = 30, window = 60)   [RELAXED]
 *   - 查询:       @RateLimit(key = "user", limit = 30, window = 60)   [RELAXED]
 *   - 支付:       @RateLimit(key = "user", limit = 3, window = 300)   [STRICT]
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    // ============ BUG-P2-23: 限流级别预设常量 ============
    // 核心写入接口: 发帖/评论/支付/转账 — 3次/5分钟，防止滥用
    int STRICT_LIMIT = 3;
    int STRICT_WINDOW = 300;

    // 中等写入接口: 点赞/收藏/私信发送 — 10次/60秒
    int MODERATE_LIMIT = 10;
    int MODERATE_WINDOW = 60;

    // 查询接口: 列表/详情/搜索 — 30次/60秒，保障用户体验
    int RELAXED_LIMIT = 30;
    int RELAXED_WINDOW = 60;

    // 公开接口: 登录/注册/验证码 — 按 IP 限流
    int PUBLIC_LIMIT = 10;
    int PUBLIC_WINDOW = 60;

    /**
     * 限流维度:
     * "ip" — 按客户端IP地址限流（适用于公开接口：登录、注册、发送验证码等）
     * "user" — 按当前登录用户ID限流（适用于已认证接口：发帖、评论、点赞等）
     * "global" — 全局限流（不区分IP/用户，保护后端服务）
     */
    String key() default "ip";

    /**
     * 时间窗口内允许的最大请求数
     * BUG-P2-23修复: 默认值从 100 调整为 30（RELAXED 级别），更保守的默认限流
     */
    int limit() default 30;

    /**
     * 时间窗口大小（秒）
     */
    int window() default 60;

    /**
     * 限流器名称（用于日志和监控，可选）
     */
    String name() default "default";
}

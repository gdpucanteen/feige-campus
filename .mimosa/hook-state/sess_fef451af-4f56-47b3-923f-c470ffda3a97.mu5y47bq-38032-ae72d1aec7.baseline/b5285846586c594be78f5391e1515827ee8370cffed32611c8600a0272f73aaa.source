package com.feige.web.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记公开API接口 — 无需认证即可访问
 *
 * INFRA-049修复: 替代SecurityConfig中30+硬编码URL，改用注解驱动安全配置。
 * 在Controller方法或类上使用此注解，SecurityConfig通过PublicApiAuthorizationManager
 * 在运行时自动识别并放行标记的接口，其余所有接口默认要求认证。
 *
 * 使用方式:
 *   方法级别: @PublicApi @GetMapping("/public/endpoint")
 *   类级别:   @PublicApi @RestController (该Controller所有方法均公开)
 *
 * 注意: 非Controller的公开路径（如WebSocket、Swagger文档、Actuator）仍需在SecurityConfig中显式配置。
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface PublicApi {
}

package com.feige.web.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * API 版本管理注解
 *
 * BUG-P3-3修复: 新增 API 版本管理机制，在 RequestMapping 中统一使用 /v1/ 前缀，
 * 未来 /v2/ 可并行。通过此注解标记 Controller 或方法的 API 版本，便于:
 *   1. 文档自动生成时展示 API 版本
 *   2. 版本废弃时快速定位需迁移的接口
 *   3. 未来支持多版本并行路由
 *
 * 使用方式:
 *   类级别:   @ApiVersion(1)  → 该 Controller 所有接口为 v1 版本
 *   方法级别: @ApiVersion(2)  → 该方法为 v2 版本（覆盖类级别声明）
 *
 * 约定:
 *   - 版本号对应 URL 前缀: v1 → /v1/, v2 → /v2/
 *   - 新版本上线后，旧版本至少维护 2 个迭代周期后可标记 deprecated
 *   - 版本升级时通过 @deprecated 注解标记旧版本
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface ApiVersion {

    /**
     * API 版本号（如 1 对应 /v1/, 2 对应 /v2/）
     */
    int value() default 1;

    /**
     * 是否已废弃（标记后将在 API 文档中显示废弃警告）
     */
    boolean deprecated() default false;

    /**
     * 废弃说明（如 "请使用 /v2/ 接口"）
     */
    String deprecatedMessage() default "";
}

package com.feige.v2.web.security;

import com.feige.v2.identity.application.AdminPermissionCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 管理端权限注册表的守恒断言（V72）。
 *
 * <p>注册表是"路径+方法 → 权限键"的唯一事实，这里钉三条不变量：
 * <ol>
 *   <li>每条规则引用的键都真实存在于目录——手滑写错键等于给该路径发通行证之外再送一个 500；</li>
 *   <li>Ant 风格匹配的关键形状（** 跨段、* 单段、** 结尾吞边界）与预期一致；</li>
 *   <li>更具体的规则先于宽泛规则（/users/{id}/role 必须先于 /users/** 命中）——
 *       首个命中生效的语义下顺序错了，角色指派就会被用户处置键吃掉。</li>
 * </ol>
 */
@DisplayName("AdminPermissionInterceptor：注册表守恒")
class AdminPermissionRegistryTest {

    @Test
    @DisplayName("注册表引用的权限键全部存在于目录")
    void everyRuleKeyExistsInCatalog() {
        for (String key : AdminPermissionInterceptor.registeredKeys()) {
            assertThat(AdminPermissionCatalog.isKnownKey(key))
                    .as("注册表键 %s 必须在 AdminPermissionCatalog 目录内", key)
                    .isTrue();
        }
        // 注册表非空：空表等于细闸不存在，这条防"把输入清空绕过棘轮"。
        assertThat(AdminPermissionInterceptor.registeredRules()).isNotEmpty();
    }

    @Test
    @DisplayName("Ant 风格匹配：** 跨段、* 单段、结尾 ** 吞后续全部")
    void pathMatchingShapes() {
        assertThat(AdminPermissionInterceptor.pathMatches("/api/v2/admin/users/*/role",
                "/api/v2/admin/users/0197abc/role")).isTrue();
        assertThat(AdminPermissionInterceptor.pathMatches("/api/v2/admin/users/*/role",
                "/api/v2/admin/users/0197abc")).isFalse();
        assertThat(AdminPermissionInterceptor.pathMatches("/api/v2/admin/users/**",
                "/api/v2/admin/users")).isTrue();
        assertThat(AdminPermissionInterceptor.pathMatches("/api/v2/admin/errand/**",
                "/api/v2/admin/errand/orders/0197abc/contact")).isTrue();
        assertThat(AdminPermissionInterceptor.pathMatches("/api/v2/admin/secondhand/settings",
                "/api/v2/admin/secondhand/settings")).isTrue();
        assertThat(AdminPermissionInterceptor.pathMatches("/api/v2/admin/secondhand/settings",
                "/api/v2/admin/secondhand/settingsX")).isFalse();
    }

    @Test
    @DisplayName("具体规则先于宽泛规则：users/*/role 排在 users/** 之前命中")
    void specificRuleShadowsBroadRule() {
        var rules = AdminPermissionInterceptor.registeredRules();
        int assignIndex = -1;
        int usersBroadIndex = -1;
        for (int index = 0; index < rules.size(); index++) {
            String rule = rules.get(index);
            if (rule.contains("/users/*/role")) {
                assignIndex = index;
            }
            if (rule.contains("/users/**")) {
                usersBroadIndex = index;
            }
        }
        assertThat(assignIndex).as("users/*/role 规则必须登记").isGreaterThan(-1);
        assertThat(usersBroadIndex).as("users/** 规则必须登记").isGreaterThan(-1);
        assertThat(assignIndex).as("指派规则必须排在用户宽泛规则之前（首个命中生效）")
                .isLessThan(usersBroadIndex);
    }

    @Test
    @DisplayName("路径规范化：// 折叠、尾部 / 去除、. / .. 段解析")
    void canonicalizeHandlesPathConfusion() {
        // 合法路径不变
        assertThat(AdminPermissionInterceptor.canonicalize("/api/v2/admin/roles")).isEqualTo("/api/v2/admin/roles");
        // 双斜杠折叠
        assertThat(AdminPermissionInterceptor.canonicalize("//api/v2//admin//roles")).isEqualTo("/api/v2/admin/roles");
        assertThat(AdminPermissionInterceptor.canonicalize("/api/v2/admin//roles")).isEqualTo("/api/v2/admin/roles");
        // 尾斜杠去除
        assertThat(AdminPermissionInterceptor.canonicalize("/api/v2/admin/roles/")).isEqualTo("/api/v2/admin/roles");
        // . 段移除
        assertThat(AdminPermissionInterceptor.canonicalize("/api/v2/admin/./roles")).isEqualTo("/api/v2/admin/roles");
        // .. 段回退（admin 后回退到 admin）
        assertThat(AdminPermissionInterceptor.canonicalize("/api/v2/admin/users/../roles")).isEqualTo("/api/v2/admin/roles");
        // 根路径
        assertThat(AdminPermissionInterceptor.canonicalize("/")).isEqualTo("/");
        // 规范化后能被注册表正确匹配
        String normalized = AdminPermissionInterceptor.canonicalize("/api/v2/admin//roles/");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", normalized)).isEqualTo("roles.read");
        // 混淆路径被正确收敛：users/../.. 回退到 /api/v2（退出 admin 前缀），不再匹配任何管理端规则
        String bypass = AdminPermissionInterceptor.canonicalize("/api/v2/admin/users/../../feedback");
        assertThat(bypass).isEqualTo("/api/v2/feedback");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", bypass)).isNull();
    }

}

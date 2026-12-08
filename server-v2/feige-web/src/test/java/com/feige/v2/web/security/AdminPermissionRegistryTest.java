package com.feige.v2.web.security;

import com.feige.v2.contracts.tenant.ActorRole;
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
    void errandFundsEntryRulesStayNarrow() {
        String order = "/api/v2/admin/errand/orders/0197abc";
        assertThat(AdminPermissionInterceptor.requiredKey("POST", order + "/dispute/resolve"))
                .isEqualTo("errand.funds.resolve-dispute");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", order + "/post-completion-dispute/resolve"))
                .isEqualTo("errand.funds.resolve-dispute");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", order + "/rider-default"))
                .isEqualTo("errand.funds.rider-default");
        assertThat(AdminPermissionInterceptor.registeredRules()).contains(
                "POST /api/v2/admin/orders -> trade.orders | errand.orders | errand.funds.refund | "
                        + "errand.funds.cancel | errand.funds.complete | errand.funds.retry-earnings | "
                        + "errand.funds.resolve-dispute | errand.funds.rider-default");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", order + "/contact")).isEqualTo("errand.orders");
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
        assertThat(AdminPermissionInterceptor.requiredKey("GET",
                "/api/v2/admin/secondhand/legacy-republish-consents"))
                .isEqualTo("secondhand.review");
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
    @DisplayName("支付渠道别名与用户只读子路径：渠道别名不能落回粗闸，档案读不要求 users.act")
    void aliasAndReadOnlyPathsUseTheRightKey() {
        // WECHAT_FALLBACK 会被控制器映射回主渠道并全局落库：别名必须与 WECHAT 同权。
        assertThat(AdminPermissionInterceptor.requiredKey("PUT",
                "/api/v2/admin/settings/payment-channels/WECHAT_FALLBACK/config"))
                .isEqualTo("settings.payment.manage");
        assertThat(AdminPermissionInterceptor.requiredKey("POST",
                "/api/v2/admin/settings/payment-channels/WECHAT_FALLBACK/enable"))
                .isEqualTo("settings.payment.manage");
        // 读投影与列表同权；处置动作仍走 users.act。
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/users/0197abc"))
                .isEqualTo("users.read");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/users/0197abc/timeline"))
                .isEqualTo("users.read");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/users/0197abc/growth"))
                .isEqualTo("users.read");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/users/0197abc/ban"))
                .isEqualTo("users.act");
    }

    @Test
    @DisplayName("二手闲置跑腿价目表归 secondhand.settings，读写均不落 errand.orders 粗闸")
    void secondhandPricingUsesProductSettingsPermission() {
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/errand/secondhand-pricing"))
                .isEqualTo("secondhand.settings");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/errand/secondhand-pricing"))
                .isEqualTo("secondhand.settings");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/errand/orders"))
                .isEqualTo("errand.orders");
        assertThat(AdminPermissionInterceptor.requiredKey("GET",
                "/api/v2/admin/secondhand/legacy-anonymous-notice-policy"))
                .isEqualTo("secondhand.settings");
        assertThat(AdminPermissionInterceptor.requiredKey("PUT",
                "/api/v2/admin/secondhand/legacy-anonymous-notice-policy"))
                .isEqualTo("secondhand.settings");
        assertThat(AdminPermissionInterceptor.requiredKey("GET",
                "/api/v2/admin/errand/orders/0197abc/handoff/history"))
                .isEqualTo("errand.orders");
        assertThat(AdminPermissionInterceptor.requiredKey("GET",
                "/api/v2/admin/errand/riders/0197abc/finance")).isEqualTo("trade.orders");
    }

    @Test
    void channelFeePreviewRequiresSecondhandSettingsPermission() {
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/secondhand/settings/channel-fee-preview"))
                .isEqualTo("secondhand.settings");
    }

    @Test
    void supportDmEvidenceRequiresBothTicketAndSensitiveMessagePermissions() {
        String path = "/api/v2/admin/feedback/0197abc/dm-evidence";
        assertThat(AdminPermissionInterceptor.requiredKey("GET", path)).isEqualTo("feedback.manage");
        assertThat(AdminPermissionInterceptor.registeredRules()).contains(
                "GET /api/v2/admin/feedback/*/dm-evidence -> feedback.manage | users.dm-view",
                "POST /api/v2/admin/feedback/*/dm-evidence -> feedback.manage | users.dm-view");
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

    /**
     * P0-4：媒体审核权必须能与文字审核权分开授予。
     *
     * <p>为什么这条值得单独钉：媒体审核决策把媒体判成 {@code APPROVED}，而那正是跑腿取货/送达
     * 证据与内容封面的可见前提——判错一次，违规图片进入数十个业务位面。这条路由原先挂在
     * {@code forum.contents} 之下（那时它只覆盖媒体读侧），迁到 {@code media.review} 是把
     * "图片审核"从"文字审核"里拆出来：两者的操作者常常不是同一批人，共用一个键就无法单独收回。
     *
     * <p>没有这条断言时，把键改回 {@code forum.contents} 是一次零红改动——权限测试全部照绿，
     * 而授权面已经静默收回。
     */
    @Test
    @DisplayName("媒体审核走独立权限键 media.review，不寄生在 forum.contents 之下")
    void mediaModerationHasItsOwnPermissionKey() {
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/media/moderation-queue"))
                .as("媒体待审队列（读侧）必须由媒体审核键把闸")
                .isEqualTo("media.review");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/media/0197abc/moderation"))
                .as("媒体审核决策（写侧）必须由媒体审核键把闸")
                .isEqualTo("media.review");
        // 既有读侧端点同键：素材库与预览签名是审核台的一部分，不该分裂成两个授权面。
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/media")).isEqualTo("media.review");
        // 文字审核那条不受影响：拆分是加了一个可授予面，不是挪走了原有的。
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/contents"))
                .isEqualTo("forum.contents");
        assertThat(AdminPermissionCatalog.isKnownKey("media.review"))
                .as("media.review 必须在权限目录内，否则这条规则引用了一个不存在的键")
                .isTrue();
    }

    /**
     * 安全中心（V86/V88/V91）：三组端点必须由平台级权限键把闸。
     *
     * <p>这三条规则是"粗闸放行 MODERATOR/FINANCE_OPERATOR"之外的第二道闸；没有它们，
     * 一个内容版主就能读全校登录日志、改全局登录锁定/密码策略、增删全局 admin IP 白名单。
     * 断言同时钉住内置角色的授权面：全局安全配置只有平台管理员持有，登录审计对校级管理员
     * 保留本校视图读权。
     */
    @Test
    @DisplayName("安全中心三组端点由平台级权限键把闸，校级/版主/财务不得持写权")
    void securityConsoleHasPlatformScopedKeys() {
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/security/login-logs"))
                .isEqualTo("security.login-logs");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/security/policy"))
                .isEqualTo("security.policy");
        assertThat(AdminPermissionInterceptor.requiredKey("PUT", "/api/v2/admin/security/policy"))
                .isEqualTo("security.policy");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/security/ip-whitelist"))
                .isEqualTo("security.ip-whitelist");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/security/ip-whitelist"))
                .isEqualTo("security.ip-whitelist");
        assertThat(AdminPermissionInterceptor.requiredKey("DELETE", "/api/v2/admin/security/ip-whitelist/17"))
                .isEqualTo("security.ip-whitelist");

        assertThat(AdminPermissionCatalog.builtInKeys(ActorRole.PLATFORM_ADMIN))
                .contains("security.login-logs", "security.policy", "security.ip-whitelist");
        assertThat(AdminPermissionCatalog.builtInKeys(ActorRole.SCHOOL_ADMIN))
                .as("校级管理员可看本校登录审计，但不能改全局策略/白名单")
                .contains("security.login-logs")
                .doesNotContain("security.policy", "security.ip-whitelist");
        for (ActorRole lowPrivilege : java.util.List.of(ActorRole.MODERATOR, ActorRole.FINANCE_OPERATOR)) {
            assertThat(AdminPermissionCatalog.builtInKeys(lowPrivilege))
                    .as("%s 与登录安全无关，不得持有安全中心任何键", lowPrivilege)
                    .doesNotContain("security.login-logs", "security.policy", "security.ip-whitelist");
        }
    }

    @Test
    @DisplayName("新接线管理面（广告位/内容批量处置）也必须落细闸，不回粗闸")
    void newlyWiredAdminSurfacesHavePermissionKeys() {
        assertThat(AdminPermissionInterceptor.requiredKey("GET", "/api/v2/admin/ad-slots"))
                .isEqualTo("miniapp.ad-slots");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/ad-slots"))
                .isEqualTo("miniapp.ad-slots");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/ad-slots/17/activate"))
                .isEqualTo("miniapp.ad-slots");
        assertThat(AdminPermissionInterceptor.requiredKey("POST", "/api/v2/admin/content/batch-action"))
                .isEqualTo("forum.contents");
        assertThat(AdminPermissionCatalog.builtInKeys(ActorRole.MODERATOR))
                .as("批量内容处置属于版主职责")
                .contains("forum.contents")
                .doesNotContain("miniapp.ad-slots");
        assertThat(AdminPermissionCatalog.builtInKeys(ActorRole.FINANCE_OPERATOR))
                .as("财务与广告投放无关")
                .doesNotContain("miniapp.ad-slots");
    }

}

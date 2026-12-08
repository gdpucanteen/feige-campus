package com.feige.v2.identity.application;

import java.util.Set;

import com.feige.v2.contracts.tenant.ActorRole;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 内置角色的固定权限集边界（W3-F-P1-001 回归）。
 *
 * <p>钉住的是"跨租户全局配置不归校级管理员"这条线。论坛设置中心写的是
 * {@code forum_setting} 的单行（{@code SINGLETON_ID=1}，V52 建表时没有 tenant_id），
 * 一次保存影响全部学校；因此它必须和 {@code security.policy} /
 * {@code settings.payment.manage} / {@code miniapp.agreements.publish} 同级，
 * 只属于平台管理员。
 *
 * <p>修复前的失败形状：{@code builtInKeys(SCHOOL_ADMIN)} 含 {@code forum.settings}，
 * 且 {@code AdminPermissionInterceptor} 对 {@code /api/v2/admin/forum/**} 挂的正是这枚键，
 * 于是任一学校的管理员都能改全局论坛开关（提现/登录/发帖等 12 枚总开关）。
 */
@DisplayName("AdminPermissionCatalog：校级管理员不得持有跨租户全局配置键")
class AdminPermissionCatalogTest {

    @Test
    void financeCanActOnErrandFundsWithoutFulfillmentOrRiderAccess() {
        assertThat(AdminPermissionCatalog.builtInKeys(ActorRole.FINANCE_OPERATOR)).contains(
                "errand.funds.refund", "errand.funds.cancel", "errand.funds.complete",
                "errand.funds.retry-earnings", "errand.funds.resolve-dispute", "errand.funds.rider-default")
                .doesNotContain("errand.orders", "errand.riders");
    }

    /** 与拦截器注册表 {@code /api/v2/admin/forum/**} 对应的键。 */
    private static final String FORUM_SETTINGS = "forum.settings";

    @Test
    @DisplayName("校级管理员：跨租户全局配置键一律不在固定权限集内")
    void schoolAdminCannotHoldGlobalConfigurationKeys() {
        Set<String> keys = AdminPermissionCatalog.builtInKeys(ActorRole.SCHOOL_ADMIN);

        assertThat(keys)
                .as("论坛设置是全局单行配置，校级管理员持有即等于可改所有学校")
                .doesNotContain(FORUM_SETTINGS);
        assertThat(keys).doesNotContain("security.policy", "security.ip-whitelist");
        assertThat(keys).doesNotContain("settings.payment.manage");
        assertThat(keys).doesNotContain("miniapp.agreements.publish");
        assertThat(keys).as("普通功能面仍然要给校级管理员").contains("forum.contents", "users.read");
    }

    @Test
    @DisplayName("平台管理员：全局配置键必须仍在集内（修复不能误伤平台侧）")
    void platformAdminKeepsGlobalConfigurationKeys() {
        Set<String> keys = AdminPermissionCatalog.builtInKeys(ActorRole.PLATFORM_ADMIN);

        assertThat(keys).contains(FORUM_SETTINGS, "security.policy", "security.ip-whitelist",
                "settings.payment.manage", "miniapp.agreements.publish");
    }

    @Test
    @DisplayName("内容版主与财务运营：更不该拿到论坛设置键")
    void otherBuiltInRolesDoNotHoldForumSettings() {
        assertThat(AdminPermissionCatalog.builtInKeys(ActorRole.MODERATOR)).doesNotContain(FORUM_SETTINGS);
        assertThat(AdminPermissionCatalog.builtInKeys(ActorRole.FINANCE_OPERATOR)).doesNotContain(FORUM_SETTINGS);
        assertThat(AdminPermissionCatalog.builtInKeys(ActorRole.STUDENT)).isEmpty();
    }

    @Test
    @DisplayName("键本身必须仍在目录里（否则设置页会连平台管理员都打不开）")
    void keyStaysInCatalog() {
        assertThat(AdminPermissionCatalog.isKnownKey(FORUM_SETTINGS))
                .as("移出校级集不等于从目录删除；平台管理员仍需在权限目录里看到它")
                .isTrue();
        assertThat(AdminPermissionCatalog.findByKey(FORUM_SETTINGS)).isNotNull();
    }
}

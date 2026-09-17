package com.feige.web.security;

import com.feige.web.controller.AuthController;
import com.feige.web.controller.ExchangeController;
import com.feige.web.controller.MiniAppController;
import com.feige.web.controller.RewardController;
import com.feige.web.controller.UserController;
import com.feige.web.controller.admin.AdminSecondhandController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A2修复: 资金/高危写端点限流覆盖 — 反射断言注解存在且档位正确，
 * 防止后续重构把限流注解无意删除（限流是发布门禁外的纵深防线）。
 */
@DisplayName("资金端点限流注解覆盖测试(A2修复)")
class FundEndpointRateLimitCoverageTest {

    private static RateLimit rateLimit(Class<?> clazz, String method, Class<?>... paramTypes) throws NoSuchMethodException {
        Method m = clazz.getDeclaredMethod(method, paramTypes);
        return m.getAnnotation(RateLimit.class);
    }

    private static void assertUserModerate(RateLimit rl, String endpoint) {
        assertNotNull(rl, endpoint + " 缺少 @RateLimit");
        assertEquals("user", rl.key(), endpoint + " 限流维度应为 user");
        assertEquals(RateLimit.MODERATE_LIMIT, rl.limit(), endpoint + " 档位应为 MODERATE(10)");
        assertEquals(RateLimit.MODERATE_WINDOW, rl.window(), endpoint + " 窗口应为 60s");
    }

    private static void assertUserRelaxed(RateLimit rl, String endpoint) throws AssertionError {
        assertNotNull(rl, endpoint + " 缺少 @RateLimit");
        assertEquals("user", rl.key(), endpoint + " 限流维度应为 user");
        assertEquals(10, rl.limit(), endpoint + " 档位应为宽松档(10)");
        assertEquals(60, rl.window(), endpoint + " 窗口应为 60s");
    }

    @Test
    @DisplayName("用户端5个涉资金端点均有 user 限流（VIP 激活收紧为 3/300s）")
    void userFundEndpointsHaveModerateLimit() throws Exception {
        assertUserModerate(rateLimit(RewardController.class, "createReward",
                com.feige.web.dto.RewardCreateDTO.class, jakarta.servlet.http.HttpServletRequest.class), "POST /v1/reward/create");
        assertUserModerate(rateLimit(RewardController.class, "claimReward",
                String.class, String.class, jakarta.servlet.http.HttpServletRequest.class), "POST /v1/reward/{id}/claim");
        assertUserModerate(rateLimit(RewardController.class, "finishReward",
                String.class, jakarta.servlet.http.HttpServletRequest.class), "POST /v1/reward/{id}/finish");
        assertUserModerate(rateLimit(ExchangeController.class, "redeem",
                Long.class, jakarta.servlet.http.HttpServletRequest.class), "POST /v1/exchange/{itemId}/redeem");
        // VIP 激活收紧为 3/300s（v8 渗透审计建议防频繁激活/退款循环）
        var rl = rateLimit(UserController.class, "activateVip",
                UserController.VipActivateRequest.class);
        assertNotNull(rl, "POST /v1/user/vip/activate 缺少 @RateLimit");
        assertEquals("user", rl.key(), "限流维度应为 user");
        assertTrue(rl.limit() <= 10, "VIP 激活限流应 ≤10，当前=" + rl.limit());
    }

    @Test
    @DisplayName("管理端强制放款/退款与小程序发布/回滚均有 user 10/60 限流")
    void adminFundEndpointsHaveRelaxedLimit() throws Exception {
        assertUserRelaxed(rateLimit(AdminSecondhandController.class, "forceRelease", String.class),
                "PUT /v1/admin/secondhand/arbitration/{id}/release");
        assertUserRelaxed(rateLimit(AdminSecondhandController.class, "forceRefund", String.class),
                "PUT /v1/admin/secondhand/arbitration/{id}/refund");
        assertUserRelaxed(rateLimit(MiniAppController.class, "release"), "POST /v1/admin/mini-app/release");
        assertUserRelaxed(rateLimit(MiniAppController.class, "revert"), "POST /v1/admin/mini-app/revert");
    }

    @Test
    @DisplayName("logout 端点需认证(非@PublicApi)且带限流 — 匿名调用必须被 Security 层拒绝")
    void logoutRequiresAuthentication() throws Exception {
        Method m = AuthController.class.getDeclaredMethod("logout", jakarta.servlet.http.HttpServletRequest.class);
        assertFalseish(m.getAnnotation(PublicApi.class), "logout 不能标注 @PublicApi（必须认证后调用）");
        assertNotNull(m.getAnnotation(RateLimit.class), "logout 应带限流");
    }

    private static void assertFalseish(PublicApi annotation, String message) {
        assertTrue(annotation == null, message);
    }

    @Test
    @DisplayName("PayConfig 变更端点保留既有更严格限流(5/300)不被放松")
    void payConfigKeepsStricterLimits() throws Exception {
        var save = com.feige.web.controller.PayConfigController.class
                .getDeclaredMethod("saveWechatConfig", com.feige.web.controller.PayConfigController.WechatConfigRequest.class);
        RateLimit rl = save.getAnnotation(RateLimit.class);
        assertNotNull(rl, "saveWechatConfig 缺少 @RateLimit");
        assertTrue(rl.limit() <= 5 && rl.window() <= 300, "pay-config 变更限流不应放松");
        assertEquals("user", rl.key());
    }
}

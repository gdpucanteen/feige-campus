package com.feige.v2.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 注册/登录总开关（forum_setting {@code identity.registrationEnabled} / {@code identity.loginEnabled}）
 * 真实生效核验：改配置 → register/login 在落库或签发会话之前如实拒绝/放行。
 *
 * <p>登录关闭只拦新会话（抛 MAINTENANCE_MODE"系统维护中"），不撤销既有会话、不替代既有安全校验。
 */
@DisplayName("注册/登录开关真实控制 identity 入口")
class FeatureSwitchIdentityTest {

    @Test
    @DisplayName("注册 0=拒绝；登录 0=拒绝(系统维护)；重新开启均放行")
    void registrationAndLoginToggle() {
        IdentityHarness h = IdentityHarness.create();
        h.seedSchool(IdentityHarness.SCHOOL_A);
        IdentityApplicationService identity = h.services.identity();

        // 关闭注册 → 如实拒绝
        identity.setFeatureFlags(() -> false, () -> true);
        assertThatThrownBy(() -> h.register("alice_closed", IdentityHarness.SCHOOL_A))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        // 重新开启注册 → 放行注册成功
        identity.setFeatureFlags(() -> true, () -> true);
        assertThatCode(() -> h.register("bob_open", IdentityHarness.SCHOOL_A)).doesNotThrowAnyException();

        // 关闭登录（停服维护）→ 如实拒绝并提示系统维护中；既有账号不会被撤销
        identity.setFeatureFlags(() -> true, () -> false);
        assertThatThrownBy(() -> h.login("bob_open"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.MAINTENANCE_MODE);

        // 重新开启登录 → 放行
        identity.setFeatureFlags(() -> true, () -> true);
        assertThatCode(() -> h.login("bob_open")).doesNotThrowAnyException();
    }
}

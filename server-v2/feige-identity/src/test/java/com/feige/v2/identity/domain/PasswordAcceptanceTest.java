package com.feige.v2.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import com.feige.v2.identity.application.PasswordAcceptance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 口令组成开关的"存了是否真生效"回归（V88 的四个 password_require_*）。
 *
 * <p>旧实现里这四个键只落库、只回显，口令校验恒走硬编码的"含字母与数字"。本测试锁住两点：
 * 1) 缺省组合与 security_policy 种子一致（大写+小写+数字，特殊字符关闭）；
 * 2) 每个开关单独关掉后，对应要求确实被放行——不是"永远要求全部成分"的假执行。
 */
class PasswordAcceptanceTest {

    private static final IdentityPolicy POLICY = IdentityPolicy.standard();

    @Test
    @DisplayName("缺省组合=大写+小写+数字：纯小写或纯字母口令被拒，并一次说清缺什么")
    void defaultsRequireUpperLowerDigit() {
        assertThatThrownBy(() -> PasswordAcceptance.requireAcceptable(
                POLICY, 8, PasswordComposition.DEFAULTS, "abc1234567", "u-1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("大写字母");

        assertThatThrownBy(() -> PasswordAcceptance.requireAcceptable(
                POLICY, 8, PasswordComposition.DEFAULTS, "Abcdefghij", "u-1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("数字");

        PasswordAcceptance.requireAcceptable(POLICY, 8, PasswordComposition.DEFAULTS, "Abc1234567", "u-1");
    }

    @Test
    @DisplayName("关掉某个开关就真的不再要求该成分（不是永远要求全部）")
    void disabledSwitchesAreNotEnforced() {
        PasswordComposition noUpper = new PasswordComposition(false, true, true, false);
        PasswordAcceptance.requireAcceptable(POLICY, 8, noUpper, "abc1234567", "u-1");

        PasswordComposition noDigit = new PasswordComposition(true, true, false, false);
        PasswordAcceptance.requireAcceptable(POLICY, 8, noDigit, "Abcdefghij", "u-1");
    }

    @Test
    @DisplayName("打开特殊字符后，缺符号的口令被拒；带符号口令放行")
    void specialCharSwitchIsReal() {
        PasswordComposition withSpecial = new PasswordComposition(true, true, true, true);
        assertThatThrownBy(() -> PasswordAcceptance.requireAcceptable(
                POLICY, 8, withSpecial, "abc1234567", "u-1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("特殊字符");

        PasswordAcceptance.requireAcceptable(POLICY, 8, withSpecial, "Abc1234567!", "u-1");
    }

    @Test
    @DisplayName("基线不变量：四个开关全关也不能用纯数字/纯符号口令")
    void letterBaselineSurvivesAllSwitchesOff() {
        PasswordComposition allOff = new PasswordComposition(false, false, false, false);
        PasswordAcceptance.requireAcceptable(POLICY, 8, allOff, "Abcdefghij", "u-1");
        assertThatThrownBy(() -> PasswordAcceptance.requireAcceptable(
                POLICY, 8, allOff, "1234567890", "u-1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("字母");
        assertThatThrownBy(() -> PasswordAcceptance.requireAcceptable(
                POLICY, 8, allOff, "!!!!!!!!!!", "u-1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("字母");
    }

    @Test
    @DisplayName("最小长度仍取 policy 与配置值的较严者")
    void minLengthStillStricterWins() {
        assertThatThrownBy(() -> PasswordAcceptance.requireAcceptable(
                POLICY, 12, PasswordComposition.DEFAULTS, "Abc1234567", "u-1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("12");
        PasswordAcceptance.requireAcceptable(POLICY, 4, PasswordComposition.DEFAULTS, "Abc1234567", "u-1");
    }

    @Test
    @DisplayName("security_policy 解析：缺行回落缺省组合，显式 false 被读到")
    void defaultsParserMatchesSeed() {
        assertThat(SecurityPolicyDefaults.passwordComposition(Map.of()))
                .isEqualTo(PasswordComposition.DEFAULTS);

        assertThat(SecurityPolicyDefaults.passwordComposition(Map.of(
                SecurityPolicyDefaults.PASSWORD_REQUIRE_UPPERCASE, "false",
                SecurityPolicyDefaults.PASSWORD_REQUIRE_LOWERCASE, "true",
                SecurityPolicyDefaults.PASSWORD_REQUIRE_DIGIT, "true",
                SecurityPolicyDefaults.PASSWORD_REQUIRE_SPECIAL_CHAR, "true")))
                .isEqualTo(new PasswordComposition(false, true, true, true));

        assertThat(SecurityPolicyDefaults.passwordComposition(SecurityPolicyDefaults.defaults()))
                .isEqualTo(PasswordComposition.DEFAULTS);
    }

    @Test
    @DisplayName("口令不得与登录名相同（既有不变量不回退）")
    void identifierStillRejected() {
        assertThatThrownBy(() -> PasswordAcceptance.requireAcceptable(
                POLICY, 8, PasswordComposition.DEFAULTS, "Alice-2026x", "Alice-2026x"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("登录名");
    }
}

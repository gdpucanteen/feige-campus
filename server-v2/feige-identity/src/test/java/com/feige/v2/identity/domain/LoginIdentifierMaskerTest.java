package com.feige.v2.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link LoginIdentifierMasker}：PII 登录名的展示脱敏规则。 */
@DisplayName("登录标识脱敏")
class LoginIdentifierMaskerTest {

    @Test
    @DisplayName("手机号：保留前 3 后 4，兼容 +86/0086 与空格连字符")
    void masksMainlandPhones() {
        assertThat(LoginIdentifierMasker.mask("13800138000")).isEqualTo("138****8000");
        assertThat(LoginIdentifierMasker.mask("+8613800138000")).isEqualTo("138****8000");
        assertThat(LoginIdentifierMasker.mask("0086 138 0013 8000")).isEqualTo("138****8000");
        assertThat(LoginIdentifierMasker.mask("138-0013-8000")).isEqualTo("138****8000");
    }

    @Test
    @DisplayName("邮箱：本地部分只留首字符，域名保留")
    void masksEmails() {
        assertThat(LoginIdentifierMasker.mask("alice@example.com")).isEqualTo("a***@example.com");
        assertThat(LoginIdentifierMasker.mask("Bob.Smith@Example.COM")).isEqualTo("B***@example.com");
    }

    @Test
    @DisplayName("非 PII/异常输入：原样返回，不因脱敏抛错")
    void keepsNonPiiAndNulls() {
        assertThat(LoginIdentifierMasker.mask("alice")).isEqualTo("alice");
        assertThat(LoginIdentifierMasker.mask("20230001")).isEqualTo("20230001");
        assertThat(LoginIdentifierMasker.mask("张三")).isEqualTo("张三");
        assertThat(LoginIdentifierMasker.mask(null)).isNull();
        assertThat(LoginIdentifierMasker.mask("  ")).isEmpty();
    }
}

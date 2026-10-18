package com.feige.v2.web.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 管理后台 IP 白名单：单 IP / CIDR 网段匹配、空配置不限制、非法条目启动期报错。
 */
class AdminIpWhitelistPropertiesTest {

    @Test
    @DisplayName("空配置 = 不限制，任何 IP 放行（默认行为不影响现有部署）")
    void emptyWhitelistAllowsEveryone() {
        AdminIpWhitelistProperties props = new AdminIpWhitelistProperties("");
        assertThat(props.enabled()).isFalse();
        AdminIpWhitelistProperties.Matcher matcher = props.matcher();
        assertThat(matcher.allows("203.0.113.5")).isTrue();
        assertThat(matcher.allows("10.9.9.9")).isTrue();
        assertThat(matcher.allows(null)).isTrue();
    }

    @Test
    @DisplayName("单 IP 精确匹配：白名单内放行，不在列表拒绝")
    void singleIpExactMatch() {
        AdminIpWhitelistProperties.Matcher matcher =
                new AdminIpWhitelistProperties("203.0.113.10, 198.51.100.7").matcher();
        assertThat(matcher.allows("203.0.113.10")).isTrue();
        assertThat(matcher.allows("198.51.100.7")).isTrue();
        assertThat(matcher.allows("203.0.113.11")).as("同段不同主机不在单 IP 白名单").isFalse();
        assertThat(matcher.allows("10.0.0.1")).isFalse();
    }

    @Test
    @DisplayName("CIDR 网段匹配：/24 内全部放行，网段外拒绝")
    void cidrRangeMatch() {
        AdminIpWhitelistProperties.Matcher matcher =
                new AdminIpWhitelistProperties("10.20.0.0/16, 192.168.5.0/24").matcher();
        assertThat(matcher.allows("10.20.7.99")).isTrue();
        assertThat(matcher.allows("10.20.255.254")).isTrue();
        assertThat(matcher.allows("192.168.5.40")).isTrue();
        assertThat(matcher.allows("10.21.0.1")).as("/16 边界外").isFalse();
        assertThat(matcher.allows("192.168.6.1")).as("/24 边界外").isFalse();
    }

    @Test
    @DisplayName("IPv6 与空地址在白名单启用时不放行")
    void ipv6AndBlankNotAllowedWhenWhitelistOn() {
        AdminIpWhitelistProperties.Matcher matcher =
                new AdminIpWhitelistProperties("203.0.113.0/24").matcher();
        assertThat(matcher.allows("::1")).isFalse();
        assertThat(matcher.allows(null)).isFalse();
        assertThat(matcher.allows("")).isFalse();
    }

    @Test
    @DisplayName("非法 IP 或越界前缀在启动期显式报错，而不是静默放行")
    void invalidEntryFailsFast() {
        assertThatThrownBy(() -> new AdminIpWhitelistProperties("999.1.1.1").matcher())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdminIpWhitelistProperties("10.0.0.0/33").matcher())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdminIpWhitelistProperties("not-an-ip").matcher())
                .isInstanceOf(IllegalArgumentException.class);
    }
}

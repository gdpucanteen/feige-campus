package com.feige.v2.bootstrap.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.feige.v2.identity.port.AdminIpWhitelistPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * R-13：管理后台 IP 白名单空表 fail-closed 启动校验。
 *
 * <p>旧行为复现基线：{@code requireConfigured=false}（历史默认）时空表照常启动、管理端恒放行；
 * 新行为在 {@code requireConfigured=true}（prod profile 默认）时把"空表"和"读不到表"都变成启动失败。
 */
@DisplayName("管理后台 IP 白名单启动校验")
class AdminIpWhitelistStartupCheckTest {

    @Test
    @DisplayName("requireConfigured=false：空表维持旧行为（放行启动，仅提示）")
    void legacyDefaultAllowsEmptyTable() {
        assertThatCode(() -> new AdminIpWhitelistStartupCheck(new FakePort(List.of()), false)
                .afterPropertiesSet()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("requireConfigured=true + 空表：拒绝启动，错误信息必须可操作（给出补数据路径）")
    void requiredEmptyTableFailsStartup() {
        assertThatThrownBy(() -> new AdminIpWhitelistStartupCheck(new FakePort(List.of()), true)
                .afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("admin_ip_whitelist")
                .hasMessageContaining("fail-closed")
                .hasMessageContaining("INSERT INTO admin_ip_whitelist")
                .hasMessageContaining("FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=false");
    }

    @Test
    @DisplayName("requireConfigured=true + 非空白名单：通过启动")
    void requiredNonEmptyTableStarts() {
        AdminIpWhitelistPort.Entry entry = new AdminIpWhitelistPort.Entry("1", "203.0.113.0/24", "ops",
                Instant.parse("2026-10-20T00:00:00Z"));
        assertThatCode(() -> new AdminIpWhitelistStartupCheck(new FakePort(List.of(entry)), true)
                .afterPropertiesSet()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("requireConfigured=true + 读库失败：同样拒绝启动（不能把\"读不到\"解释成\"不需要\"）")
    void requiredReadFailureFailsStartup() {
        AdminIpWhitelistPort broken = new FakePort(List.of()) {
            @Override
            public List<Entry> list() {
                throw new IllegalStateException("db down");
            }
        };
        assertThatThrownBy(() -> new AdminIpWhitelistStartupCheck(broken, true).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("读取 admin_ip_whitelist 失败")
                .hasMessageContaining("fail-closed");
    }

    /** 只实现校验需要的 list()；其余写操作在本测试不该被触碰。 */
    private static class FakePort implements AdminIpWhitelistPort {

        private final List<Entry> entries;

        FakePort(List<Entry> entries) {
            this.entries = List.copyOf(entries);
        }

        @Override
        public List<Entry> list() {
            return entries;
        }

        @Override
        public Entry add(String cidr, String note) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean delete(String id) {
            throw new UnsupportedOperationException();
        }
    }
}

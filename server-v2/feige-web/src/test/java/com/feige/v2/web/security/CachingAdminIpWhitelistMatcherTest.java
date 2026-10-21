package com.feige.v2.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.identity.port.AdminIpWhitelistPort;
import com.feige.v2.web.config.AdminIpWhitelistProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 动态 IP 白名单匹配器：空表放行、增删后 TTL 过期重取、库抖动沿用旧匹配器；
 * require-configured 模式下空表/读库失败 fail-closed（SEC-P2-2）。
 */
class CachingAdminIpWhitelistMatcherTest {

    @Test
    @DisplayName("空表 = 不限制，任何 IP 放行（与旧配置留空一致）")
    void emptyTableAllowsEveryone() {
        AdminIpWhitelistPort.InMemory port = new AdminIpWhitelistPort.InMemory();
        CachingAdminIpWhitelistMatcher matcher =
                new CachingAdminIpWhitelistMatcher(port, 5_000L, () -> 0L);

        assertThat(matcher.get().allows("203.0.113.5")).isTrue();
        assertThat(matcher.get().allows("10.9.9.9")).isTrue();
    }

    @Test
    @DisplayName("新增 CIDR 后 TTL 过期才生效，TTL 内保持旧判定")
    void reloadsAfterTtl() {
        AdminIpWhitelistPort.InMemory port = new AdminIpWhitelistPort.InMemory();
        AtomicLong clock = new AtomicLong(0L);
        CachingAdminIpWhitelistMatcher matcher =
                new CachingAdminIpWhitelistMatcher(port, 5_000L, clock::get);

        // 初始空表 → 全放行。
        assertThat(matcher.get().allows("203.0.113.5")).isTrue();

        // 加白名单只允许 203.0.113.0/24。
        port.add("203.0.113.0/24", "office");

        // TTL 内仍按旧快照（空表）放行。
        assertThat(matcher.get().allows("8.8.8.8")).isTrue();

        // 时钟走过 TTL，重取后 8.8.8.8 被拒，段内放行。
        clock.addAndGet(5_001L);
        assertThat(matcher.get().allows("8.8.8.8")).isFalse();
        assertThat(matcher.get().allows("203.0.113.9")).isTrue();
    }

    @Test
    @DisplayName("删除条目后 TTL 过期重取，段外 IP 恢复被拒/放行正确")
    void deleteTakesEffectAfterTtl() {
        AdminIpWhitelistPort.InMemory port = new AdminIpWhitelistPort.InMemory();
        AdminIpWhitelistPort.Entry entry = port.add("203.0.113.0/24", "office");
        AtomicLong clock = new AtomicLong(0L);
        CachingAdminIpWhitelistMatcher matcher =
                new CachingAdminIpWhitelistMatcher(port, 5_000L, clock::get);

        assertThat(matcher.get().allows("8.8.8.8")).isFalse();

        port.delete(entry.id());
        clock.addAndGet(5_001L);
        assertThat(matcher.get().allows("8.8.8.8")).isTrue();
    }

    @Test
    @DisplayName("Matcher.parse 跳过空条目与非法条目，不整体失败")
    void parseSkipsInvalidEntries() {
        AdminIpWhitelistProperties.Matcher matcher = AdminIpWhitelistProperties.Matcher.parse(
                java.util.List.of("203.0.113.0/24", "", "not-an-ip", "10.0.0.0/8"));

        assertThat(matcher.allows("203.0.113.7")).isTrue();
        assertThat(matcher.allows("10.1.2.3")).isTrue();
        assertThat(matcher.allows("8.8.8.8")).isFalse();
    }

    // ------------------------------------------------------------------ SEC-P2-2

    private static final Instant T0 = Instant.parse("2026-10-22T00:00:00Z");

    @Test
    @DisplayName("SEC-P2-2：require=true 且读库失败、无缓存 → fail-closed 抛错（过滤器据此 403）")
    void readFailureWithoutCacheFailsClosedWhenRequired() {
        AdminIpWhitelistPort broken = mock(AdminIpWhitelistPort.class);
        when(broken.list()).thenThrow(new IllegalStateException("db down"));
        CachingAdminIpWhitelistMatcher matcher =
                new CachingAdminIpWhitelistMatcher(broken, 5_000L, () -> 0L, true);

        assertThatThrownBy(matcher::get)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fail-closed");
    }

    @Test
    @DisplayName("SEC-P2-2：require=true 且库为空、无缓存 → 不能解释成\"不限制\"，fail-closed")
    void emptyTableFailsClosedWhenRequired() {
        AdminIpWhitelistPort empty = mock(AdminIpWhitelistPort.class);
        when(empty.list()).thenReturn(List.of());
        CachingAdminIpWhitelistMatcher matcher =
                new CachingAdminIpWhitelistMatcher(empty, 5_000L, () -> 0L, true);

        assertThatThrownBy(matcher::get)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fail-closed");
    }

    @Test
    @DisplayName("SEC-P2-2：require=true 且有上次快照 → 读库失败/空表继续按旧快照执行（不是放行）")
    void staleSnapshotKeepsEnforcingWhenRequired() {
        AdminIpWhitelistPort port = mock(AdminIpWhitelistPort.class);
        when(port.list()).thenReturn(List.of(new AdminIpWhitelistPort.Entry(
                        "01900000-0000-7000-8000-000000000001", "10.0.0.0/8", null, T0)))
                .thenThrow(new IllegalStateException("db down"));
        AtomicLong clock = new AtomicLong(0L);
        CachingAdminIpWhitelistMatcher matcher =
                new CachingAdminIpWhitelistMatcher(port, 5_000L, clock::get, true);

        assertThat(matcher.get().allows("10.1.2.3")).isTrue();

        clock.addAndGet(5_001L); // TTL 过期后重取失败，但旧快照仍在执行
        assertThat(matcher.get().allows("10.1.2.3")).isTrue();
        assertThat(matcher.get().allows("8.8.8.8")).isFalse();
    }

    @Test
    @DisplayName("SEC-P2-2：require=false（dev/staging 旧语义）读库失败无缓存 → EMPTY 放行，不误伤可用性")
    void legacyModeStillFailsOpenWhenNotRequired() {
        AdminIpWhitelistPort broken = mock(AdminIpWhitelistPort.class);
        when(broken.list()).thenThrow(new IllegalStateException("db down"));
        CachingAdminIpWhitelistMatcher matcher =
                new CachingAdminIpWhitelistMatcher(broken, 5_000L, () -> 0L, false);

        assertThat(matcher.get().allows("203.0.113.5")).isTrue();
    }
}

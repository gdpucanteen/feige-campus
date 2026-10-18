package com.feige.v2.web.security;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import com.feige.v2.identity.port.AdminIpWhitelistPort;
import com.feige.v2.web.config.AdminIpWhitelistProperties;

/**
 * 读库 + 5s 短缓存的管理后台 IP 白名单匹配器供应器（V88）。
 *
 * <p>每 5 秒从 {@code admin_ip_whitelist} 表重取 CIDR 列表并重建 {@link AdminIpWhitelistProperties.Matcher}；
 * 管理端增删条目后最多 5 秒扩散到过滤器，无需重启。空表返回 {@link AdminIpWhitelistProperties.Matcher#EMPTY}
 * （恒放行，与旧配置留空语义一致）。
 *
 * <p>读库失败沿用上次缓存；连上次缓存都没有时按 EMPTY（不限制）——白名单读库抖动不能把整个
 * 管理后台挡在门外，fail-open 优于 fail-closed 于可用性。
 */
public final class CachingAdminIpWhitelistMatcher
        implements Supplier<AdminIpWhitelistProperties.Matcher> {

    private final AdminIpWhitelistPort port;
    private final long ttlMillis;
    private final LongSupplier clock;

    /** null = 尚未从库加载过；首次调用必须读库，不能用初始 EMPTY 直接放行。 */
    private volatile AdminIpWhitelistProperties.Matcher cached;
    private volatile long cachedAtMillis;

    @FunctionalInterface
    public interface LongSupplier {
        long getAsLong();
    }

    public CachingAdminIpWhitelistMatcher(AdminIpWhitelistPort port) {
        this(port, 5_000L, System::currentTimeMillis);
    }

    public CachingAdminIpWhitelistMatcher(AdminIpWhitelistPort port, long ttlMillis, LongSupplier clock) {
        this.port = Objects.requireNonNull(port, "port");
        if (ttlMillis < 0) {
            throw new IllegalArgumentException("缓存 TTL 不得为负");
        }
        this.ttlMillis = ttlMillis;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public AdminIpWhitelistProperties.Matcher get() {
        long now = clock.getAsLong();
        AdminIpWhitelistProperties.Matcher snapshot = cached;
        if (snapshot != null && now - cachedAtMillis < ttlMillis) {
            return snapshot;
        }
        return reload(now);
    }

    private synchronized AdminIpWhitelistProperties.Matcher reload(long now) {
        AdminIpWhitelistProperties.Matcher snapshot = cached;
        if (snapshot != null && now - cachedAtMillis < ttlMillis) {
            return snapshot;
        }
        try {
            List<String> cidrs = port.list().stream().map(AdminIpWhitelistPort.Entry::cidr).toList();
            AdminIpWhitelistProperties.Matcher rebuilt = AdminIpWhitelistProperties.Matcher.parse(cidrs);
            cached = rebuilt;
            cachedAtMillis = now;
            return rebuilt;
        } catch (RuntimeException readFailed) {
            // 库抖动：有旧缓存用旧的，没有才按 EMPTY。
            cachedAtMillis = now;
            return snapshot == null ? AdminIpWhitelistProperties.Matcher.EMPTY : snapshot;
        }
    }
}

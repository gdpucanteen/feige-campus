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
 * <p><b>SEC-P2-2（require-configured 模式）</b>：{@code feige.v2.admin.require-configured=true}
 * （prod 启动校验同一开关）时，本类从"可用性优先"改为"安全优先"：
 * <ul>
 *   <li>库为空 → 不再返回 EMPTY；有上次成功快照就继续按旧快照执行，没有则抛
 *       {@link IllegalStateException}（过滤器按 403 fail-closed，管理面不因"空表"而开放）；</li>
 *   <li>读库失败 → 有上次快照继续用（仍在执行白名单，不是放行）；无快照则抛异常 fail-closed；</li>
 *   <li>无快照的失败态按 TTL 节流，避免库故障期间每个管理请求都打一次库。</li>
 * </ul>
 * {@code require-configured=false}（dev/staging 缺省）时保持旧语义：读库失败/空表 = EMPTY 放行，
 * 以可用性优先；prod 的启动校验会把空表挡在启动期。
 */
public final class CachingAdminIpWhitelistMatcher
        implements Supplier<AdminIpWhitelistProperties.Matcher> {

    private final AdminIpWhitelistPort port;
    private final long ttlMillis;
    private final LongSupplier clock;
    private final boolean requireConfigured;

    /** null = 尚未从库加载过；首次调用必须读库，不能用初始 EMPTY 直接放行。 */
    private volatile AdminIpWhitelistProperties.Matcher cached;
    private volatile long cachedAtMillis;

    /** require-configured 模式下"无快照 + 读库失败/空表"的 fail-closed 节流截止时刻。 */
    private volatile long failClosedUntilMillis;

    @FunctionalInterface
    public interface LongSupplier {
        long getAsLong();
    }

    public CachingAdminIpWhitelistMatcher(AdminIpWhitelistPort port) {
        this(port, 5_000L, System::currentTimeMillis, false);
    }

    /** require-configured 模式（prod）：读库失败/空表且无快照时 fail-closed。 */
    public CachingAdminIpWhitelistMatcher(AdminIpWhitelistPort port, boolean requireConfigured) {
        this(port, 5_000L, System::currentTimeMillis, requireConfigured);
    }

    public CachingAdminIpWhitelistMatcher(AdminIpWhitelistPort port, long ttlMillis, LongSupplier clock) {
        this(port, ttlMillis, clock, false);
    }

    public CachingAdminIpWhitelistMatcher(AdminIpWhitelistPort port, long ttlMillis, LongSupplier clock,
                                          boolean requireConfigured) {
        this.port = Objects.requireNonNull(port, "port");
        if (ttlMillis < 0) {
            throw new IllegalArgumentException("缓存 TTL 不得为负");
        }
        this.ttlMillis = ttlMillis;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.requireConfigured = requireConfigured;
    }

    @Override
    public AdminIpWhitelistProperties.Matcher get() {
        long now = clock.getAsLong();
        AdminIpWhitelistProperties.Matcher snapshot = cached;
        if (snapshot != null && now - cachedAtMillis < ttlMillis) {
            return snapshot;
        }
        if (snapshot == null && now < failClosedUntilMillis) {
            throw failClosed("管理后台 IP 白名单上一次读取失败/为空且尚无可用缓存，处于 fail-closed 状态");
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
            if (requireConfigured && cidrs.isEmpty()) {
                // 空表在强校验下不允许被解释成"不限制"：抛进 catch，走"有旧快照用旧快照，没有则 deny"。
                throw new IllegalStateException("admin_ip_whitelist 为空（require-configured=true）");
            }
            AdminIpWhitelistProperties.Matcher rebuilt = AdminIpWhitelistProperties.Matcher.parse(cidrs);
            cached = rebuilt;
            cachedAtMillis = now;
            failClosedUntilMillis = 0L;
            return rebuilt;
        } catch (RuntimeException readFailed) {
            cachedAtMillis = now;
            if (snapshot != null) {
                // 仍在按上一份成功快照执行白名单（不是放行）：库抖动/空表不回退成"全网可访问"。
                return snapshot;
            }
            if (!requireConfigured) {
                // 旧语义（dev/staging）：读库失败且无快照 = EMPTY 放行，可用性优先。
                return AdminIpWhitelistProperties.Matcher.EMPTY;
            }
            failClosedUntilMillis = now + Math.max(ttlMillis, 1_000L);
            throw failClosed("管理后台 IP 白名单读库失败或为空且无可用缓存，按 fail-closed 拒绝管理端请求",
                    readFailed);
        }
    }

    private static IllegalStateException failClosed(String message) {
        return new IllegalStateException(message + "（feige.v2.admin.require-configured=true）");
    }

    private static IllegalStateException failClosed(String message, Throwable cause) {
        return new IllegalStateException(message + "（feige.v2.admin.require-configured=true）", cause);
    }
}

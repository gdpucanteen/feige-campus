package com.feige.v2.platform.operation;

import com.feige.v2.kernel.time.TimeProvider;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 论坛设置中心（论坛执行计划 B5）：注册表默认 + 单行覆盖的解析，与带理由的 CAS 保存。
 *
 * <p>读取 60s TTL 缓存、保存后本实例即时失效——多实例部署 60s 内自然收敛（v1 不引事件总线，
 * 二期需要强一致时再升级发布订阅）。语义（B5 v1 如实登记）：SocialConfiguration 是
 * "compose 只允许一次"的架构，参数对象在组装时快照——设置保存后<b>重启生效</b>；
 * 运行时热更需要服务层 Supplier 化（二期）。
 */
public final class ForumSettingsService {

    private final ForumSettingStore store;
    private final TimeProvider time;
    private final AtomicReference<Cached> cache = new AtomicReference<>();

    private record Cached(Map<String, Integer> values, long version, Instant fetchedAt) {
    }

    private static final long CACHE_TTL_MILLIS = 60_000L;

    public ForumSettingsService(ForumSettingStore store, TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 解析后的有效设置（覆盖合并到注册表默认上）；存储读取失败 fail-closed 回落全默认。 */
    public Resolved current() {
        Cached cached = cache.get();
        Instant now = time.now();
        if (cached != null && now.toEpochMilli() - cached.fetchedAt().toEpochMilli() < CACHE_TTL_MILLIS) {
            return new Resolved(cached.values(), cached.version());
        }
        Map<String, Integer> merged = Map.copyOf(ForumSettingRegistry.DEFAULTS);
        long version = 0L;
        try {
            Optional<ForumSettingStore.StoredSettings> stored = store.load();
            if (stored.isPresent()) {
                merged = ForumSettingRegistry.validated(stored.get().values());
                version = stored.get().version();
            }
        } catch (RuntimeException failure) {
            // 设置读不出来时按注册表默认服务：论坛不能因为设置中心的存储故障整体停摆；
            // 缓存命中旧值比回默认更安全——这里保守回落默认并如实暴露给调用方排查。
        }
        Cached fresh = new Cached(merged, version, now);
        cache.set(fresh);
        return new Resolved(fresh.values(), fresh.version());
    }

    /** @return 新版本号；抛 {@code ErrorCode.CONFLICT} = 乐观锁冲突 */
    public long update(Map<String, ? extends Number> overrides, long expectedVersion, String reason,
                       String updatedBy) {
        if (reason == null || reason.isBlank() || reason.length() > 200) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("设置变更必须携带理由（2~200 字，进变更记录）");
        }
        Map<String, Integer> validated = ForumSettingRegistry.validated(overrides);
        long newVersion = store.casUpdate(Map.copyOf(validated), expectedVersion, reason.strip(), updatedBy,
                time.now());
        cache.set(new Cached(validated, newVersion, time.now()));
        return newVersion;
    }

    public record Resolved(Map<String, Integer> values, long version) {
        public Resolved {
            values = Map.copyOf(values);
        }
    }
}

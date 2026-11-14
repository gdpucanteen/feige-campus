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

    private record Cached(Map<String, Object> values, long version, Instant fetchedAt) {
    }

    private static final long CACHE_TTL_MILLIS = 60_000L;

    public ForumSettingsService(ForumSettingStore store, TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 解析后的有效设置（覆盖合并到注册表默认上）。存储读取失败时的降级分两档：
     * 有旧缓存 → 沿用旧值（管理员关掉的风控/维护开关不能在 DB 抖动窗口内被"全默认"
     * 无声重开——那是对收紧型开关的 fail-open）；无缓存 → 回落注册表默认
     * （论坛不能因为设置中心的存储故障整体停摆）。两种降级都不把降级结果写进缓存：
     * 本轮不做 fresh 化，下一个请求继续重试读库，恢复后自然收敛。
     */
    public Resolved current() {
        Cached cached = cache.get();
        Instant now = time.now();
        if (cached != null && now.toEpochMilli() - cached.fetchedAt().toEpochMilli() < CACHE_TTL_MILLIS) {
            return new Resolved(cached.values(), cached.version());
        }
        Map<String, Object> merged = null;
        long version = 0L;
        try {
            Optional<ForumSettingStore.StoredSettings> stored = store.load();
            if (stored.isPresent()) {
                merged = ForumSettingRegistry.storedTolerant(stored.get().values());
                version = stored.get().version();
            }
        } catch (RuntimeException failure) {
            if (cached != null) {
                return new Resolved(cached.values(), cached.version());
            }
            // 无缓存可守：按注册表默认服务（不落缓存，下个请求重试）
            return new Resolved(Map.copyOf(ForumSettingRegistry.DEFAULTS), 0L);
        }
        if (merged == null) {
            // 存储无行 = 从未保存过设置：注册表默认即生效值（可以安全 fresh 化）
            merged = Map.copyOf(ForumSettingRegistry.DEFAULTS);
        }
        Cached fresh = new Cached(merged, version, now);
        cache.set(fresh);
        return new Resolved(fresh.values(), fresh.version());
    }

    /** @return 新版本号；抛 {@code ErrorCode.CONFLICT} = 乐观锁冲突 */
    public long update(Map<String, Object> overrides, long expectedVersion, String reason, String updatedBy) {
        return applyChange(overrides, expectedVersion, reason, updatedBy).version();
    }

    /**
     * 与 {@link #update} 同一次 CAS，但把"改之前的值"一起带回来。
     *
     * <p>为什么不能在调用方先 {@code current()} 再 {@code update()}：{@code current()} 有 60s 缓存，
     * 拿到的"改之前"可能已经过期（另一个管理员在这 60s 内改过），审计里就会记成一个假 before；
     * 而这里返回的 before 是本次合并真正用到的底值（{@code current().values()}），与落库结果同源。
     *
     * <p>{@code before}/{@code after} 都是**解析后的全量值**（注册表默认 + 覆盖合并，经校验），
     * 调用方只挑本批改动的键写进审计摘要——全量快照会把几十个键每次都塞进一行审计。
     */
    public Change applyChange(Map<String, Object> overrides, long expectedVersion, String reason,
                              String updatedBy) {
        if (reason == null || reason.isBlank() || reason.length() > 200) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("设置变更必须携带理由（2~200 字，进变更记录）");
        }
        // P1-10 补丁语义：以当前生效值为底合并 overrides，再整体验证落库。旧行为
        // validated(overrides) 以 DEFAULTS 起底 = 全量替换：任何一次保存都会把本次未提交的
        // 键静默重置回默认（昨天经别页关闭的 money.withdrawalEnabled=0 / identity.loginEnabled=0
        // 会被今天的任何一次别键保存无意重开）。当前值来自 current()（缓存 60s 内），并发写者
        // 由 casUpdate 的 expectedVersion 乐观锁兜底——版本不符即 409，不会静默覆盖他人改动。
        // 未知键拒绝与逐键 min/max 校验由 validated 保持不变。
        Map<String, Object> before = current().values();
        Map<String, Object> merged = new java.util.HashMap<>(before);
        merged.putAll(overrides);
        Map<String, Object> validated = ForumSettingRegistry.validated(merged);
        long newVersion = store.casUpdate(Map.copyOf(validated), expectedVersion, reason.strip(), updatedBy,
                time.now());
        cache.set(new Cached(validated, newVersion, time.now()));
        return new Change(before, newVersion, validated);
    }

    /** 一次保存的三段证据：改之前（解析后的全量）、新版本号、改之后（解析后的全量）。 */
    public record Change(Map<String, Object> before, long version, Map<String, Object> after) {
        public Change {
            before = Map.copyOf(before);
            after = Map.copyOf(after);
        }
    }

    public record Resolved(Map<String, Object> values, long version) {
        public Resolved {
            values = Map.copyOf(values);
        }
    }
}

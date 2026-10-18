package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 可配置安全策略端口（{@code security_policy}，V88）。
 *
 * <p>把原先硬编码在 {@code IdentityPolicy}/{@code LoginLockPolicy} 里的安全参数（登录失败阈值、
 * 锁定时长、密码强度规则、异常登录告警开关）落库成 key/value，管理端改库即生效（访问方带短缓存）。
 *
 * <p><b>兜底纪律</b>：库里没有某行、或值解析失败时，调用方必须回落到代码内默认值
 * （{@link com.feige.v2.identity.domain.SecurityPolicyDefaults}），而不是让登录主流程 500——
 * 配置表是"可调参数"，不是"登录前置依赖"。
 */
public interface SecurityPolicyPort {

    /** 全部策略行（按 key 字典序）。 */
    List<PolicyEntry> findAll();

    /** 读单个键；不存在返回 {@code null}（调用方走默认值兜底）。 */
    String value(String key);

    /**
     * 批量 upsert：存在则更新 value 并刷新 updated_at，不存在则插入。
     *
     * <p>只更新调用方显式传入的键；未传入的键保持不动（默认配置不被误删）。
     */
    void saveAll(Map<String, String> values);

    /** 一行策略配置。 */
    record PolicyEntry(String key, String value, String description, Instant updatedAt) {

        public PolicyEntry {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(value, "value");
        }
    }

    /** 内存实现：只用于单测与装配台，进程重启即丢失——生产必须接 jOOQ 适配器。 */
    static SecurityPolicyPort inMemory() {
        return new InMemory();
    }

    /** 与真库同语义的内存版：key 有序、upsert 覆盖。 */
    final class InMemory implements SecurityPolicyPort {

        private final Map<String, PolicyEntry> rows = new ConcurrentHashMap<>();

        @Override
        public List<PolicyEntry> findAll() {
            return rows.values().stream().sorted((a, b) -> a.key().compareTo(b.key())).toList();
        }

        @Override
        public String value(String key) {
            PolicyEntry row = rows.get(key);
            return row == null ? null : row.value();
        }

        @Override
        public void saveAll(Map<String, String> values) {
            Objects.requireNonNull(values, "values");
            Instant now = Instant.now();
            for (Map.Entry<String, String> e : values.entrySet()) {
                String key = e.getKey();
                PolicyEntry existing = rows.get(key);
                rows.put(key, new PolicyEntry(key, e.getValue(),
                        existing == null ? null : existing.description(), now));
            }
        }

        public int size() {
            return rows.size();
        }
    }
}

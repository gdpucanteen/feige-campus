package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 管理后台 IP 白名单端口（{@code admin_ip_whitelist}，V88）。
 *
 * <p>从 {@code application.yml} 的 {@code feige.v2.admin.ip-whitelist} 迁到数据库：增删改经
 * {@code /api/v2/admin/security/ip-whitelist}，过滤器带短缓存读库，改完即生效。
 *
 * <p>空表 = 不限制（与旧配置留空语义一致）：过滤器在白名单为空时恒放行。
 */
public interface AdminIpWhitelistPort {

    /** 全部白名单条目（按 id 升序）。 */
    List<Entry> list();

    /** 新增一个 CIDR/单 IP；重复 cidr 抛唯一键冲突（调用方转 409）。 */
    Entry add(String cidr, String note);

    /** 按 id 删除；不存在返回 false。 */
    boolean delete(String id);

    /** 一条白名单记录。id 是 UUIDv7 字符串（与全库 BINARY(16) 主键规约一致的字符串形态）。 */
    record Entry(String id, String cidr, String note, Instant createdAt) {

        public Entry {
            Objects.requireNonNull(cidr, "cidr");
        }
    }

    /** 内存实现：只用于单测与装配台，进程重启即丢失——生产必须接 jOOQ 适配器。 */
    static AdminIpWhitelistPort inMemory() {
        return new InMemory();
    }

    /** 与真库同语义的内存版：UUID id、cidr 唯一。 */
    final class InMemory implements AdminIpWhitelistPort {

        private final ConcurrentHashMap<String, Entry> rows = new ConcurrentHashMap<>();

        @Override
        public List<Entry> list() {
            return rows.values().stream().sorted((a, b) -> a.id().compareTo(b.id())).toList();
        }

        @Override
        public Entry add(String cidr, String note) {
            String normalized = cidr.trim();
            for (Entry existing : rows.values()) {
                if (existing.cidr().equals(normalized)) {
                    throw new IllegalStateException("CIDR 已存在: " + normalized);
                }
            }
            Entry entry = new Entry(java.util.UUID.randomUUID().toString(), normalized,
                    note == null || note.isBlank() ? null : note.trim(), Instant.now());
            rows.put(entry.id(), entry);
            return entry;
        }

        @Override
        public boolean delete(String id) {
            return rows.remove(id) != null;
        }
    }
}

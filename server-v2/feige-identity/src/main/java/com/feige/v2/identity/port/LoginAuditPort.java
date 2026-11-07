package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 登录安全审计端口：每次账密/微信登录成功或失败都落一行结构化事实。
 *
 * <p>与 {@link AuditTrailPort}（operation_audit）的分工：后者记"谁在何时对哪个目标做了哪个管理动作"，
 * 只有动作码 + /24 IP 前缀 + reason 自由文本；本端口记"一次登录尝试本身"，额外结构化承载
 * 客户端 IP、设备指纹、User-Agent、成功/失败原因与<b>异常登录标记</b>，供
 * {@code GET /api/v2/admin/security/login-logs} 分页查询与安全分析。
 *
 * <p>隐私纪律与 {@code AdminAuditService#ipPrefix} 同源：IP 只以 /24 前缀落库，完整地址不进审计行。
 */
public interface LoginAuditPort {

    /** 记一次登录尝试（成功或失败）；append-only，不更新不删除。 */
    void record(LoginAuditEntry entry);

    /**
     * 异常判定：该账号此前是否出现过"同一设备指纹"或"同一 /24 IP 前缀"的成功登录。
     *
     * <p>两者都没有 → 本次为新设备/新 IP，调用方应把 {@code anomaly} 置真。
     * 账号首次登录天然命中此路（异常=true），这是刻意的：首次登录本身就是需要管理员知晓的事件。
     */
    boolean hasPriorSuccessfulLogin(PublicId accountId, String deviceFingerprint, String ipPrefix);

    /**
     * 按设备维度判定：该账号此前是否在同一设备指纹上成功登录过。
     *
     * <p>{@code deviceFingerprint} 为 null 时返回 true（无法判定即视为"非新设备"，不触发告警）。
     * V91：与新 IP 维度拆分，供两个独立开关分别决定是否告警。
     */
    boolean hasPriorDeviceLogin(PublicId accountId, String deviceFingerprint);

    /**
     * 按 IP 维度判定：该账号此前是否在同一 /24 IP 前缀上成功登录过。
     *
     * <p>{@code ipPrefix} 为 null 时返回 true（无法判定即视为"非新 IP"，不触发告警）。
     * V91：与新设备维度拆分，供两个独立开关分别决定是否告警。
     */
    boolean hasPriorIpLogin(PublicId accountId, String ipPrefix);

    /**
     * 管理端分页查询：按行 ID 倒序（UUIDv7 时间序），游标是上一页最后一条的对外 ID。
     *
     * @param cursor        上一页游标；null = 从最新一页开始
     * @param limit         页大小（1~200）
     * @param tenantId     限定学校；null = 不限（平台管理员跨校视图）
     * @param successFilter true=只看成功 / false=只看失败 / null=全部
     * @param anomalyOnly   true = 只看异常登录（新设备/新 IP）
     * @param accountIdFilter 按账号 UUID 精确过滤（null=不限）；列有 (account_id, occurred_at) 专用索引
     */
    CursorPage<LoginAuditEntry> list(PublicId cursor, int limit, Long tenantId,
                                     Boolean successFilter, boolean anomalyOnly, PublicId accountIdFilter);

    /**
     * 保留期清理：删除 {@code occurredAt < cutoff} 的审计行，单批最多 {@code limit} 行，
     * 返回实际删除行数。
     *
     * <p>append-only 表的 PII 不能永久保留（V86 登记的 retention 是 180 天）：本方法只按时间谓词
     * 删除，多副本同时调用是幂等的——谁先删到就谁删，后到的拿到 0 行，不需要分布式锁。
     * 实现必须带 limit，避免一次大事务锁表；调用方循环直到返回 {@code < limit}。
     */
    int purgeBefore(Instant cutoff, int limit);

    /** 内存实现：只用于单测与装配台，进程重启即丢失——生产必须接 jOOQ 适配器。 */
    static LoginAuditPort inMemory() {
        return new InMemory();
    }

    /** 一次登录尝试的结构化事实。 */
    record LoginAuditEntry(
            PublicId id,
            PublicId accountId,
            long tenantId,
            String identifier,
            boolean success,
            String failureReason,
            String ipPrefix,
            String deviceId,
            String deviceFingerprint,
            String userAgent,
            boolean anomaly,
            String anomalyReason,
            String traceId,
            Instant occurredAt) {

        public LoginAuditEntry {
            Objects.requireNonNull(occurredAt, "occurredAt");
            if (identifier == null || identifier.isBlank()) {
                throw new IllegalArgumentException("登录审计必须携带尝试的登录名");
            }
            tenantId = Math.max(0L, tenantId);
        }
    }

    /** 与真库同语义的内存版：append-only，按 ID 倒序翻页。 */
    final class InMemory implements LoginAuditPort {

        private final ConcurrentLinkedQueue<LoginAuditEntry> rows = new ConcurrentLinkedQueue<>();

        @Override
        public void record(LoginAuditEntry entry) {
            rows.add(Objects.requireNonNull(entry, "entry"));
        }

        @Override
        public boolean hasPriorSuccessfulLogin(PublicId accountId, String deviceFingerprint, String ipPrefix) {
            return hasPriorDeviceLogin(accountId, deviceFingerprint) || hasPriorIpLogin(accountId, ipPrefix);
        }

        @Override
        public boolean hasPriorDeviceLogin(PublicId accountId, String deviceFingerprint) {
            if (accountId == null || deviceFingerprint == null) {
                return accountId == null ? false : true;
            }
            for (LoginAuditEntry row : rows) {
                if (!row.success() || !accountId.equals(row.accountId())) {
                    continue;
                }
                if (deviceFingerprint.equals(row.deviceFingerprint())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean hasPriorIpLogin(PublicId accountId, String ipPrefix) {
            if (accountId == null || ipPrefix == null) {
                return accountId == null ? false : true;
            }
            for (LoginAuditEntry row : rows) {
                if (!row.success() || !accountId.equals(row.accountId())) {
                    continue;
                }
                if (ipPrefix.equals(row.ipPrefix())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public CursorPage<LoginAuditEntry> list(PublicId cursor, int limit, Long tenantId,
                                                Boolean successFilter, boolean anomalyOnly, PublicId accountIdFilter) {
            if (limit < 1 || limit > 200) {
                throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~200");
            }
            List<LoginAuditEntry> filtered = new ArrayList<>();
            for (LoginAuditEntry row : rows) {
                if (tenantId != null && row.tenantId() != tenantId) {
                    continue;
                }
                if (accountIdFilter != null && !accountIdFilter.equals(row.accountId())) {
                    continue;
                }
                if (successFilter != null && row.success() != successFilter) {
                    continue;
                }
                if (anomalyOnly && !row.anomaly()) {
                    continue;
                }
                filtered.add(row);
            }
            filtered.sort((a, b) -> b.occurredAt().compareTo(a.occurredAt()));
            int from = 0;
            if (cursor != null) {
                int idx = -1;
                for (int i = 0; i < filtered.size(); i++) {
                    if (cursor.equals(filtered.get(i).id())) {
                        idx = i;
                        break;
                    }
                }
                if (idx < 0) {
                    throw ErrorCode.VALIDATION_FAILED.of("游标不在当前结果集内");
                }
                from = idx + 1;
            }
            int to = Math.min(filtered.size(), from + limit + 1);
            List<LoginAuditEntry> page = new ArrayList<>(filtered.subList(from, to));
            boolean hasMore = page.size() > limit;
            if (hasMore) {
                page = new ArrayList<>(page.subList(0, limit));
            }
            String nextCursor = hasMore ? page.get(page.size() - 1).id().value() : null;
            return new CursorPage<>(List.copyOf(page), nextCursor, hasMore);
        }

        /** 与真库 DELETE ... WHERE occurred_at < cutoff LIMIT n 同语义。 */
        @Override
        public int purgeBefore(Instant cutoff, int limit) {
            Objects.requireNonNull(cutoff, "cutoff");
            if (limit < 1) {
                throw ErrorCode.VALIDATION_FAILED.of("保留期清理批量必须 >= 1");
            }
            int purged = 0;
            for (LoginAuditEntry row : rows) {
                if (purged >= limit) {
                    break;
                }
                if (row.occurredAt().isBefore(cutoff) && rows.remove(row)) {
                    purged++;
                }
            }
            return purged;
        }

        public int size() {
            return rows.size();
        }
    }
}

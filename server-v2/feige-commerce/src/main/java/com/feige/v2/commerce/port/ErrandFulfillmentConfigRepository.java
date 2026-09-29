package com.feige.v2.commerce.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 跑腿履约配置版本链仓储端口（E08）。
 *
 * <p>一行一个配置版本；DRAFT 行 version 恒 0（不占发布版本号），publish 时才分配
 * {@code max(published)+1}；SUPERSEDED 行保留完整 payload——回滚以历史 payload 发布新版本，
 * 不改写任何旧行。写入走 row_version CAS。
 */
public interface ErrandFulfillmentConfigRepository {

    boolean insert(ConfigRow row);

    /** CAS：状态推进（DRAFT→PUBLISHED、PUBLISHED→SUPERSEDED）；影响行数为 0 表示并发修改。 */
    boolean compareAndSet(ConfigRow next, long expectRowVersion);

    Optional<ConfigRow> find(long tenantId, PublicId id);

    Optional<ConfigRow> findPublished(long tenantId);

    List<ConfigRow> findByStatus(long tenantId, ConfigStatus status);

    /** 版本历史（PUBLISHED + SUPERSEDED），按 version 降序。 */
    List<ConfigRow> history(long tenantId, int limit);

    /** 该租户当前最大已发布版本号；无发布行回 0。 */
    int maxPublishedVersion(long tenantId);

    /** 配置行（与表列一一对应；payload 语义由服务层翻成 {@code ErrandFulfillmentPolicy}）。 */
    record ConfigRow(PublicId id, long tenantId, int version, ConfigStatus status,
                     String pickupEvidenceReq, int pickupEvidenceMin, int pickupEvidenceMax,
                     String deliveryEvidenceReq, int deliveryEvidenceMin, int deliveryEvidenceMax,
                     int phoneVisibleMinutes, int autoCompleteHours, int receiptCodeMaxAttempts,
                     int evidenceRetentionDays, int postSaleWindowDays, boolean riskExempt,
                     String changeReason, PublicId createdBy, PublicId approvedBy, String checksum,
                     java.time.Instant createdAt, java.time.Instant publishedAt, long rowVersion) {

        public ConfigRow {
            id = java.util.Objects.requireNonNull(id, "id");
            if (tenantId <= 0) {
                throw com.feige.v2.kernel.error.ErrorCode.TENANT_CONTEXT_MISSING.of("配置行缺少租户归属");
            }
            status = java.util.Objects.requireNonNull(status, "status");
            createdBy = java.util.Objects.requireNonNull(createdBy, "createdBy");
        }
    }

    /** 配置行状态（V4 第三批词表）。 */
    enum ConfigStatus {
        DRAFT,
        PUBLISHED,
        SUPERSEDED
    }
}

package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 跑腿履约配置版本链仓储端口（E08）。
 *
 * <p>一行一个配置版本；DRAFT 行 version 恒 0（不占发布版本号），publish 时才分配
 * {@code max(published)+1}；SUPERSEDED 行保留完整 payload——回滚以历史 payload 发布新版本，
 * 不改写任何旧行。写入走 row_version CAS。
 *
 * <p>V98 起费用区间（起送价/上限）随 payload 整存整取；发布可携带未来 effective_at 落
 * SCHEDULED 行（待生效），到点由调度 worker 经 CAS 推进为 PUBLISHED——单租户不变量：
 * 至多一条 PUBLISHED（生效中）+ 至多一条 SCHEDULED（待生效）。
 */
public interface ErrandFulfillmentConfigRepository {

    boolean insert(ConfigRow row);

    /** CAS：状态推进（DRAFT→PUBLISHED、PUBLISHED→SUPERSEDED、SCHEDULED→PUBLISHED/SUPERSEDED）；影响行数为 0 表示并发修改。 */
    boolean compareAndSet(ConfigRow next, long expectRowVersion);

    Optional<ConfigRow> find(long tenantId, PublicId id);

    Optional<ConfigRow> findPublished(long tenantId);

    List<ConfigRow> findByStatus(long tenantId, ConfigStatus status);

    /** 全租户已到期的待生效行（SCHEDULED 且 effective_at <= now），按 effective_at 升序；调度 worker 的扫描入口。 */
    List<ConfigRow> findDueScheduled(Instant now);

    /** 版本历史（PUBLISHED + SUPERSEDED + SCHEDULED），按 version 降序。 */
    List<ConfigRow> history(long tenantId, int limit);

    /** 该租户当前最大已发布版本号；无发布行回 0。SCHEDULED 行占用版本号，计入 max。 */
    int maxPublishedVersion(long tenantId);

    /** 配置行（与表列一一对应；payload 语义由服务层翻成 {@code ErrandFulfillmentPolicy}）。 */
    record ConfigRow(PublicId id, long tenantId, int version, ConfigStatus status,
                     String pickupEvidenceReq, int pickupEvidenceMin, int pickupEvidenceMax,
                     String deliveryEvidenceReq, int deliveryEvidenceMin, int deliveryEvidenceMax,
                     int phoneVisibleMinutes, int autoCompleteHours, int receiptCodeMaxAttempts,
                     int evidenceRetentionDays, int postSaleWindowDays, boolean riskExempt,
                     long minFeeMinor, long maxFeeMinor, java.time.Instant effectiveAt,
                     int quoteBaseFeeMinor, int quotePerKmFeeMinor,
                     int urgeCooldownMinutes,
                     com.feige.v2.commerce.domain.errand.ErrandOperationSettings operations,
                     String changeReason, PublicId createdBy, PublicId approvedBy, String checksum,
                     java.time.Instant createdAt, java.time.Instant publishedAt, long rowVersion) {

        public ConfigRow {
            id = java.util.Objects.requireNonNull(id, "id");
            if (tenantId <= 0) {
                throw com.feige.v2.kernel.error.ErrorCode.TENANT_CONTEXT_MISSING.of("配置行缺少租户归属");
            }
            status = java.util.Objects.requireNonNull(status, "status");
            operations = java.util.Objects.requireNonNull(operations, "operations");
            createdBy = java.util.Objects.requireNonNull(createdBy, "createdBy");
            if (minFeeMinor < 0 || maxFeeMinor < 0) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("费用区间不能为负");
            }
            if (status == ConfigStatus.SCHEDULED && effectiveAt == null) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("SCHEDULED 行必须携带生效时刻");
            }
        }
    }

    /** 配置行状态词表（V4 第三批 + V98 定时生效）。 */
    enum ConfigStatus {
        DRAFT,
        PUBLISHED,
        SUPERSEDED,
        SCHEDULED
    }
}

package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/** 历史匿名商品实名重发的不可变同意与来源映射。 */
public interface SecondhandLegacyRepublishPort {

    Optional<ConsentRecord> findBySource(long tenantId, PublicId sourceListingId);

    /** 唯一来源约束负责并发裁决；false 只表示同一历史商品已被其他请求重发。 */
    boolean insert(ConsentRecord record);

    /** 管理端按可信租户分页查看不可变作者同意事实；游标按来源商品 ID 倒序。 */
    CursorPage<ConsentRecord> page(long tenantId, PublicId sellerId, PublicId cursor, int limit);

    record ConsentRecord(long tenantId, PublicId sourceListingId, PublicId republishedListingId,
                         PublicId sellerId, long sourceVersion, String consentVersion, Instant consentedAt) {
        public ConsentRecord {
            if (tenantId <= 0) throw ErrorCode.VALIDATION_FAILED.of("实名重发凭证缺少租户");
            sourceListingId = Objects.requireNonNull(sourceListingId, "sourceListingId");
            republishedListingId = Objects.requireNonNull(republishedListingId, "republishedListingId");
            sellerId = Objects.requireNonNull(sellerId, "sellerId");
            if (sourceVersion < 1) throw ErrorCode.VALIDATION_FAILED.of("同意凭证缺少来源商品版本");
            consentVersion = Objects.requireNonNull(consentVersion, "consentVersion");
            consentedAt = Objects.requireNonNull(consentedAt, "consentedAt");
            if (sourceListingId.equals(republishedListingId)) {
                throw ErrorCode.VALIDATION_FAILED.of("实名重发映射必须指向新商品 ID");
            }
        }
    }
}

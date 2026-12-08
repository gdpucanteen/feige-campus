package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手商品审核记录仓储（V43，append_only）：每次审核决策一行，只增不改。
 *
 * <p>决策的"恰好一次"由商品状态 CAS 承担（非 REVIEWING 一律拒绝），本表只负责
 * <b>留痕</b>——谁、何时、对哪件商品、做了什么决策、为什么。审核记录没有更新与删除语义，
 * 仓储因此不提供任何改写方法。
 */
public interface SecondhandListingReviewRepository {

    void insert(ReviewRecord record);

    default java.util.Optional<ReviewRecord> findLatestForListing(long tenantId, PublicId listingId) {
        return java.util.Optional.empty();
    }

    /** 提交申诉时锁定与商品绑定的决定行，避免审核结论和申诉受理交叉读取。 */
    default java.util.Optional<ReviewRecord> findDecisionForUpdate(long tenantId, PublicId listingId,
                                                                    PublicId reviewDecisionId) {
        return findLatestForListing(tenantId, listingId).filter(record -> record.recordId().equals(reviewDecisionId));
    }

    record ReviewRecord(PublicId recordId, long tenantId, PublicId listingId, PublicId reviewerId,
                        Decision decision, String reason, Instant decisionAt) {

        public ReviewRecord {
            Objects.requireNonNull(recordId, "recordId");
            Objects.requireNonNull(listingId, "listingId");
            Objects.requireNonNull(reviewerId, "reviewerId");
            Objects.requireNonNull(decision, "decision");
            Objects.requireNonNull(decisionAt, "decisionAt");
            Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "审核记录缺少租户归属");
            Invariant.check(!reason.isBlank(), ErrorCode.VALIDATION_FAILED,
                    "审核/下架决策必须写明理由");
        }

        public enum Decision {
            /** 通过上架：REVIEWING → ON_SALE。 */
            APPROVE,
            /** 驳回：REVIEWING → REJECTED（终态，重发走新发布）。 */
            REJECT,
            /**
             * 管理员违规下架：ON_SALE/LOCKED → REMOVED（V2 PM 审查 C 新增）。
             *
             * <p>与卖家主动下架区别：本决策由管理员发起，必带理由并进操作审计；
             * 卖家重发走新发布（与 REJECTED 同口径，不提供"改一改复活"旁路）。
             */
            TAKEDOWN
        }
    }
}

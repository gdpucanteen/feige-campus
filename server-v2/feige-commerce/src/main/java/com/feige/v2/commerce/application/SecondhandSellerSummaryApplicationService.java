package com.feige.v2.commerce.application;

import com.feige.v2.commerce.port.SecondhandSellerDirectoryPort;
import com.feige.v2.commerce.port.SecondhandSellerSummaryRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import java.util.Objects;

/**
 * 卖家成交与评价概览用例（契约 {@code getSecondhandSellerSummary}，V65 批次）。
 *
 * <p>商品详情卖家卡的信任信号：本校可见的成交件数（卖家侧 COMPLETED 订单）与收到的
 * 卖家侧交易评分聚合。两个数字都是只读聚合，无写路径、无幂等键。
 *
 * <p><b>租户闸的裁决口径</b>：seller 必须与查看者同校——归属事实取
 * {@link SecondhandSellerDirectoryPort#findHomeSchool}（{@code account.home_school_id}，
 * 与内容域作者快照同一列）。用户不存在抛 {@code RESOURCE_NOT_FOUND}（404）；
 * 归属学校缺失或与查看者租户不等抛 {@code ACCESS_DENIED}（403）——
 * "这个 ID 在别的学校存在"不能经 403 之外的任何响应被确认，也不允许把跨校卖家的
 * 成交数字透给外校查询者。
 */
public class SecondhandSellerSummaryApplicationService {

    private final SecondhandSellerSummaryRepository summaries;
    private final SecondhandSellerDirectoryPort directory;

    public SecondhandSellerSummaryApplicationService(SecondhandSellerSummaryRepository summaries,
                                                     SecondhandSellerDirectoryPort directory) {
        this.summaries = Objects.requireNonNull(summaries, "summaries");
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /** 契约 {@code SecondhandSellerSummary}：无评分时 ratingAverage 为 {@code null}（键不出现）。 */
    public record SellerSummary(PublicId sellerUserId, long soldCount, Integer ratingAverage, long ratingCount) {

        public SellerSummary {
            Objects.requireNonNull(sellerUserId, "sellerUserId");
        }
    }

    /** 卖家概览：先过租户闸，再聚合两个只读事实。 */
    public SellerSummary summaryOf(ActiveTenant viewer, PublicId sellerUserId) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(sellerUserId, "sellerUserId");
        SecondhandSellerDirectoryPort.HomeSchool home = directory.findHomeSchool(sellerUserId);
        if (!home.exists()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在: " + sellerUserId);
        }
        if (home.schoolId() == null || home.schoolId() != viewer.tenantId()) {
            throw ErrorCode.ACCESS_DENIED.of("卖家不在当前学校: " + sellerUserId);
        }
        long soldCount = summaries.countSold(viewer.tenantId(), sellerUserId);
        SecondhandSellerSummaryRepository.RatingAggregate rating =
                summaries.ratingAggregateFor(viewer.tenantId(), sellerUserId);
        return new SellerSummary(sellerUserId, soldCount, rating.average(), rating.count());
    }
}

package com.feige.v2.commerce.application;

import com.feige.v2.commerce.port.SecondhandSellerDirectoryPort;
import com.feige.v2.commerce.port.SecondhandSellerSummaryRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import java.util.Objects;

/**
 * 卖家公开成交概览用例（契约 {@code getSecondhandSellerSummary}）。
 *
 * <p>商品详情卖家卡只展示本校可见的完成卖单数；评价不作为公开信任信号。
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
    private final SecondhandGlobalSettingRepository settings;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    public SecondhandSellerSummaryApplicationService(SecondhandSellerSummaryRepository summaries,
                                                     SecondhandSellerDirectoryPort directory,
                                                     SecondhandGlobalSettingRepository settings) {
        this.summaries = Objects.requireNonNull(summaries, "summaries");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** 契约 {@code SecondhandSellerSummary}。 */
    public record SellerSummary(PublicId sellerUserId, long soldCount) {

        public SellerSummary {
            Objects.requireNonNull(sellerUserId, "sellerUserId");
        }
    }

    /** 卖家概览：先过租户闸，再读取完成卖单数。 */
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
        if (actionDecisions != null) {
            actionDecisions.require(viewer, sellerUserId, null,
                    com.feige.v2.contracts.access.BusinessAction.SECONDHAND_SELLER_READ);
        }
        var countPolicy = settings.find(viewer.tenantId())
                .map(saved -> saved.settings().operational().sellerCountPolicy())
                .orElse(SecondhandGlobalSettings.SellerCountPolicy.defaults());
        long soldCount = summaries.countSold(viewer.tenantId(), sellerUserId, countPolicy);
        return new SellerSummary(sellerUserId, soldCount);
    }
}

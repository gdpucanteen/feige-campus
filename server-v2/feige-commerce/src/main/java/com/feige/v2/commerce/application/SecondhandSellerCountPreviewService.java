package com.feige.v2.commerce.application;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandSellerSummaryRepository;
import com.feige.v2.kernel.error.ErrorCode;
import java.util.Objects;

/** 学校管理员保存公开成交次数口径前的只读预览。 */
public final class SecondhandSellerCountPreviewService {
    private final SecondhandGlobalSettingRepository settings;
    private final SecondhandSellerSummaryRepository summaries;

    public SecondhandSellerCountPreviewService(SecondhandGlobalSettingRepository settings,
                                               SecondhandSellerSummaryRepository summaries) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.summaries = Objects.requireNonNull(summaries, "summaries");
    }

    public Preview preview(long tenantId, long expectedVersion,
                           SecondhandGlobalSettings.SellerCountPolicy proposed) {
        Objects.requireNonNull(proposed, "proposed");
        var saved = settings.find(tenantId).orElse(null);
        long version = saved == null ? 0 : saved.version();
        if (version != expectedVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("设置版本已变更，请刷新后重新预览");
        }
        var current = saved == null ? SecondhandGlobalSettings.SellerCountPolicy.defaults()
                : saved.settings().operational().sellerCountPolicy();
        return new Preview(version, summaries.previewSoldCount(tenantId, current, proposed));
    }

    public record Preview(long version, SecondhandSellerSummaryRepository.SoldCountPreview counts) { }
}

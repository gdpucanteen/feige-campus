package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手交易节点时限（V183）：兜底放款等待与仲裁举证窗按租户读，调用方每次判定都读当前值。
 *
 * <p>口径与到账期/议价时限一致：<b>改配置只影响之后的判定</b>。已经落库的 {@code receivedAt}、
 * {@code filedAt} 不回改，也不重算已经生成的仲裁案 {@code evidenceDeadline}——否则运营一改数字，
 * 已经开着的案件会凭空变成"举证已过期"。
 */
public class SecondhandTradeNodeSettingsService {

    private final SecondhandTradeNodeSettingsRepository settings;

    public SecondhandTradeNodeSettingsService(SecondhandTradeNodeSettingsRepository settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** 运营是否真的配过（false = 当前显示的是代码里的默认 7 天 / 48 小时）。 */
    public boolean configured(long tenantId) {
        return settings.find(tenantId).isPresent();
    }

    /** 当前生效的节点时限；从未配置过返回默认（7 天 / 48 小时）。 */
    public SecondhandTradeNodeSettings settings(long tenantId) {
        return settings.find(tenantId).orElse(SecondhandTradeNodeSettings.DEFAULTS);
    }

    public record Versioned(SecondhandTradeNodeSettings settings, long version, boolean configured) { }

    public Versioned versioned(long tenantId) {
        return settings.findVersioned(tenantId)
                .map(row -> new Versioned(row.settings(), row.revision(), true))
                .orElseGet(() -> new Versioned(SecondhandTradeNodeSettings.DEFAULTS, 0, false));
    }

    public SecondhandTradeNodeSettings saveSettings(long tenantId, int autoReleaseGraceDays, int evidenceHours,
                                                    int giftClaimHours, PublicId updatedBy, Instant at,
                                                    long expectedVersion) {
        return saveSettings(tenantId, autoReleaseGraceDays, evidenceHours, giftClaimHours,
                settings(tenantId).checkoutQuoteMinutes(), updatedBy, at, expectedVersion);
    }

    public SecondhandTradeNodeSettings saveSettings(long tenantId, int autoReleaseGraceDays, int evidenceHours,
                                                    int giftClaimHours, int checkoutQuoteMinutes,
                                                    PublicId updatedBy, Instant at, long expectedVersion) {
        SecondhandTradeNodeSettings next = new SecondhandTradeNodeSettings(autoReleaseGraceDays, evidenceHours,
                giftClaimHours, checkoutQuoteMinutes);
        if (!settings.saveVersioned(tenantId, next, updatedBy, at, expectedVersion)) {
            throw com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("交易节点设置已被并发修改，请刷新后重试");
        }
        return next;
    }

    /** 兼容现有内部调用方：赠送领取期限使用默认值。 */
    public SecondhandTradeNodeSettings saveSettings(long tenantId, int autoReleaseGraceDays, int evidenceHours,
                                                    PublicId updatedBy, Instant at, long expectedVersion) {
        return saveSettings(tenantId, autoReleaseGraceDays, evidenceHours,
                SecondhandTradeNodeSettings.DEFAULTS.giftClaimHours(), updatedBy, at, expectedVersion);
    }
}

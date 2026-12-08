package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import com.feige.v2.commerce.domain.policy.SecondhandTradeTiming;
import com.feige.v2.commerce.port.SecondhandTradeTimingRepository;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手议价时限：小时数按租户配置读，议价用例每次落库都读当前值（改完只影响之后发出的报价）。
 *
 * <p>与售后冻结同一口径：<b>入单即定死</b>——报价的 {@code expiresAt} 在创建/接受那一刻算好落库，
 * 后台后来改小时数不会回改已有报价（否则买家看到的倒计时会凭空跳变）。
 */
public class SecondhandTradeTimingService {

    private final SecondhandTradeTimingRepository settings;

    public SecondhandTradeTimingService(SecondhandTradeTimingRepository settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** 运营是否真的配过（false = 当前显示的是代码里的默认 24/2 小时）。 */
    public boolean configured(long tenantId) {
        return settings.find(tenantId).isPresent();
    }

    /** 当前生效的议价时限；从未配置过返回默认（24 小时 / 2 小时）。 */
    public SecondhandTradeTiming settings(long tenantId) {
        return settings.find(tenantId).orElse(SecondhandTradeTiming.DEFAULTS);
    }

    public record Versioned(SecondhandTradeTiming settings, long version, boolean configured) { }

    public Versioned versioned(long tenantId) {
        return settings.findVersioned(tenantId)
                .map(row -> new Versioned(row.timing(), row.revision(), true))
                .orElseGet(() -> new Versioned(SecondhandTradeTiming.DEFAULTS, 0, false));
    }

    public SecondhandTradeTiming saveSettings(long tenantId, int offerTtlHours, int acceptedTtlHours,
                                              PublicId updatedBy, Instant at, long expectedVersion) {
        SecondhandTradeTiming next = SecondhandTradeTiming.of(offerTtlHours, acceptedTtlHours);
        if (!settings.saveVersioned(tenantId, next, updatedBy, at, expectedVersion)) {
            throw com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("议价时限已被并发修改，请刷新后重试");
        }
        return next;
    }
}


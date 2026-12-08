package com.feige.v2.commerce.domain.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/** Retention policy frozen into each newly created order image snapshot. */
public record SecondhandOrderImageRetentionSettings(int retentionDays) {

    public static final int MAX_DAYS = 3_650;
    public static final SecondhandOrderImageRetentionSettings DEFAULTS =
            new SecondhandOrderImageRetentionSettings(0);

    public SecondhandOrderImageRetentionSettings {
        Invariant.check(retentionDays >= 0 && retentionDays <= MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                "订单图片保留天数必须在 0.." + MAX_DAYS + " 之间，收到 " + retentionDays);
    }

    public Optional<Instant> releaseAfter(Instant orderCreatedAt) {
        Objects.requireNonNull(orderCreatedAt, "orderCreatedAt");
        return retentionDays == 0 ? Optional.empty()
                : Optional.of(orderCreatedAt.plus(Duration.ofDays(retentionDays)));
    }
}

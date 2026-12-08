package com.feige.v2.social.application;

import java.time.Duration;
import java.util.Map;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/** Business rate limit for a product consultation. */
public final class ConsultationRateLimited extends V2Exception {
    private final String scope;
    private final long retryAfterSeconds;

    private ConsultationRateLimited(String scope, long retryAfterSeconds, String message) {
        super(ErrorCode.RATE_LIMITED, message);
        this.scope = scope;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    static ConsultationRateLimited followUp(Duration wait) {
        long seconds = ceilingSeconds(wait);
        return new ConsultationRateLimited("secondhand.consultation.follow_up", seconds,
                "卖家尚未回复，请在 " + seconds + " 秒后再试");
    }

    static ConsultationRateLimited firstContact(Duration wait) {
        return new ConsultationRateLimited("secondhand.consultation.first_contact", ceilingSeconds(wait),
                "今天发起新商品咨询的次数已达上限，明天可继续");
    }

    private static long ceilingSeconds(Duration wait) {
        return Math.max(1, wait.toSeconds() + (wait.getNano() == 0 ? 0 : 1));
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    public Map<String, Object> details() {
        return Map.of("scope", scope, "retryAfterSeconds", retryAfterSeconds);
    }
}

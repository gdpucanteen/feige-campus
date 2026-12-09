package com.feige.v2.commerce.domain.policy;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.regex.Pattern;

import com.feige.v2.kernel.error.ErrorCode;

/** School-level quiet hours for external delivery of optional marketplace reminders. */
public record SecondhandMarketingQuietHours(boolean enabled, String startsAt, String endsAt) {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern HOUR_AND_MINUTE = Pattern.compile("^(?:[01][0-9]|2[0-3]):[0-5][0-9]$");

    public SecondhandMarketingQuietHours {
        if (startsAt == null || endsAt == null || !HOUR_AND_MINUTE.matcher(startsAt).matches()
                || !HOUR_AND_MINUTE.matcher(endsAt).matches() || (enabled && startsAt.equals(endsAt))) {
            throw ErrorCode.VALIDATION_FAILED.of("二手提醒静默时间须使用 HH:mm，启用时起止时间须不同");
        }
    }

    public static SecondhandMarketingQuietHours defaults() {
        return new SecondhandMarketingQuietHours(false, "22:00", "08:00");
    }

    public Optional<Instant> resumeAt(Instant now) {
        if (!enabled) return Optional.empty();
        var local = now.atZone(SCHOOL_ZONE);
        LocalTime start = LocalTime.parse(startsAt);
        LocalTime end = LocalTime.parse(endsAt);
        boolean atOrAfterStart = !local.toLocalTime().isBefore(start);
        boolean beforeEnd = local.toLocalTime().isBefore(end);
        boolean crossesMidnight = end.isBefore(start);
        boolean quiet = crossesMidnight ? atOrAfterStart || beforeEnd : atOrAfterStart && beforeEnd;
        if (!quiet) return Optional.empty();
        var endDate = crossesMidnight && atOrAfterStart ? local.toLocalDate().plusDays(1) : local.toLocalDate();
        return Optional.of(endDate.atTime(end).atZone(SCHOOL_ZONE).toInstant());
    }
}

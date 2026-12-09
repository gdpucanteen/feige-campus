package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

import com.feige.v2.money.application.MerchantStatementCalendar.Policy;
import org.junit.jupiter.api.Test;

class MerchantStatementCalendarTest {
    @Test
    void appliesLocalReleaseTimeAndEnumeratesOnlyDueDatesWithinLookback() {
        var policy = new Policy(1, true, ZoneId.of("Asia/Shanghai"), LocalTime.of(10, 30), 3, 40, 120);
        var day = LocalDate.parse("2026-12-08");
        var release = Instant.parse("2026-12-09T02:30:00Z");
        assertThat(policy.releaseAt(day)).isEqualTo(release);
        assertThat(policy.dueDates(release.minusSeconds(1))).containsExactly(day.minusDays(2), day.minusDays(1));
        assertThat(policy.dueDates(release)).containsExactly(day.minusDays(2), day.minusDays(1), day);
    }

    @Test
    void honoursIanaZoneTransitionsAndASeparateMissingDeadline() {
        var policy = new Policy(1, true, ZoneId.of("America/New_York"), LocalTime.of(2, 30), 1, 15, 120);
        var day = LocalDate.parse("2026-03-07");
        assertThat(policy.releaseAt(day)).isEqualTo(Instant.parse("2026-03-08T07:30:00Z"));
        assertThat(policy.missingAt(day)).isEqualTo(Instant.parse("2026-03-08T09:30:00Z"));
    }
}

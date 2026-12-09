package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.Test;

class SecondhandMarketingQuietHoursTest {
    @Test
    void overnightUsesBeijingDateAndExcludesTheEnd() {
        var hours = new SecondhandMarketingQuietHours(true, "22:00", "08:00");
        var end = Instant.parse("2026-12-09T00:00:00Z");
        assertThat(hours.resumeAt(Instant.parse("2026-12-08T13:59:59Z"))).isEmpty();
        assertThat(hours.resumeAt(Instant.parse("2026-12-08T14:00:00Z"))).contains(end);
        assertThat(hours.resumeAt(Instant.parse("2026-12-08T22:00:00Z"))).contains(end);
        assertThat(hours.resumeAt(end)).isEmpty();
    }

    @Test
    void daytimeWindowAndDisabledDefaultHaveSeparateBoundaries() {
        var now = Instant.parse("2026-12-08T05:00:00Z");
        var hours = new SecondhandMarketingQuietHours(true, "12:00", "14:00");
        assertThat(hours.resumeAt(now)).contains(Instant.parse("2026-12-08T06:00:00Z"));
        assertThat(SecondhandMarketingQuietHours.defaults().resumeAt(now)).isEmpty();
        assertThatThrownBy(() -> new SecondhandMarketingQuietHours(true, "13:00", "13:00"))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new SecondhandMarketingQuietHours(true, "24:00", "08:00"))
                .isInstanceOf(V2Exception.class);
    }
}

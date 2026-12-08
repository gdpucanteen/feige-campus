package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class SecondhandOrderImageRetentionSettingsTest {

    @Test
    void zeroDaysKeepsOrderImagesPermanently() {
        var settings = new SecondhandOrderImageRetentionSettings(0);

        assertThat(settings.releaseAfter(Instant.parse("2026-12-07T00:00:00Z"))).isEmpty();
    }

    @Test
    void configuredDaysFreezeReleaseTimeFromOrderCreation() {
        var settings = new SecondhandOrderImageRetentionSettings(30);

        assertThat(settings.releaseAfter(Instant.parse("2026-12-07T00:00:00Z")))
                .contains(Instant.parse("2027-01-06T00:00:00Z"));
    }

    @Test
    void rejectsRetentionOutsideSupportedRange() {
        assertThatThrownBy(() -> new SecondhandOrderImageRetentionSettings(-1))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecondhandOrderImageRetentionSettings(3651))
                .isInstanceOf(RuntimeException.class);
    }
}

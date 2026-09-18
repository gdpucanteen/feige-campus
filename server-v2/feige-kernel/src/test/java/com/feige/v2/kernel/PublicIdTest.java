package com.feige.v2.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class PublicIdTest {

    @Test
    void carriesCreationTimestamp() {
        Instant createdAt = Instant.parse("2026-09-18T10:00:00Z");
        PublicId id = PublicId.random(createdAt.toEpochMilli(), new SecureRandom());
        assertThat(id.createdAtMillis()).isEqualTo(createdAt.toEpochMilli());
        assertThat(id.value().charAt(14)).isEqualTo('7');
    }

    @Test
    void sortsByCreationTimeThenEntropy() {
        SecureRandom random = new SecureRandom();
        List<PublicId> ids = new ArrayList<>();
        for (long minute = 0; minute < 30; minute++) {
            ids.add(PublicId.random(Instant.parse("2026-09-18T10:00:00Z")
                    .plus(minute, ChronoUnit.MINUTES).toEpochMilli(), random));
        }
        List<PublicId> shuffled = new ArrayList<>(ids);
        shuffled.sort(Comparator.comparing(PublicId::toString));
        assertThat(shuffled).containsExactlyElementsOf(ids);
        assertThat(PublicId.compare(ids.get(0), ids.get(ids.size() - 1))).isNegative();
        assertThat(PublicId.compare(ids.get(ids.size() - 1), ids.get(0))).isPositive();
    }

    @Test
    void rejectsNonV7AndGarbage() {
        assertThatThrownBy(() -> PublicId.of(UUID.randomUUID())).isInstanceOf(IllegalArgumentException.class);
        assertThat(PublicId.isValid("not-an-id")).isFalse();
        assertThat(PublicId.isValid(null)).isFalse();
        assertThat(PublicId.isValid(UUID.randomUUID().toString())).isFalse();
        assertThatThrownBy(() -> PublicId.parse("0198ed44-4a1d-6abc-8def-0123456789ab"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsItsOwnRoundTrip() {
        PublicId id = PublicId.random();
        assertThat(PublicId.isValid(id.value())).isTrue();
        assertThat(PublicId.parse(id.value())).isEqualTo(id);
    }
}

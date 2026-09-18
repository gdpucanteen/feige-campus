package com.feige.v2.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;

import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.Test;

class CursorCodecTest {

    private static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");

    private final CursorCodec codec = new CursorCodec(SECRET, Duration.ofHours(1));

    @Test
    void roundTripsPayload() {
        String cursor = codec.encode("2026-09-18T09:59:00Z|0198ed44", NOW);
        assertThat(codec.decode(cursor, NOW.plus(Duration.ofMinutes(5)))).isEqualTo("2026-09-18T09:59:00Z|0198ed44");
    }

    @Test
    void rejectsTamperedPayload() {
        String cursor = codec.encode("sortKey-A", NOW);
        String forged = cursor.substring(0, cursor.indexOf('.')) + ".AAAA";
        assertThatThrownBy(() -> codec.decode(forged, NOW)).isInstanceOf(IllegalArgumentException.class);
        // 直接改负载而保留原签名
        String otherCursor = codec.encode("sortKey-B", NOW);
        assertThatThrownBy(() -> codec.decode(
                otherCursor.substring(0, otherCursor.lastIndexOf('.')) + cursor.substring(cursor.lastIndexOf('.')), NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsCursorSignedWithAnotherKey() {
        CursorCodec other = new CursorCodec(
                "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8), Duration.ofHours(1));
        String cursor = other.encode("sortKey-A", NOW);
        assertThatThrownBy(() -> codec.decode(cursor, NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("签名");
    }

    @Test
    void rejectsExpiredCursor() {
        String cursor = codec.encode("sortKey-A", NOW);
        assertThatIllegalStateException()
                .isThrownBy(() -> codec.decode(cursor, NOW.plus(Duration.ofHours(2))))
                .withMessageContaining("过期");
    }

    @Test
    void rejectsMalformedAndOversizedInput() {
        assertThatThrownBy(() -> codec.decode("garbage", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.encode(" ", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.encode("x".repeat(513), NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CursorCodec(new byte[]{1, 2, 3}, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cursorPageIsImmutableAndDerivesHasMore() {
        CursorPage<String> page = CursorPage.of(Arrays.asList("a", "b"), "next");
        assertThat(page.hasMore()).isTrue();
        assertThat(page.size()).isEqualTo(2);
        assertThatThrownBy(() -> page.items().add("c")).isInstanceOf(UnsupportedOperationException.class);
        assertThat(CursorPage.empty().hasMore()).isFalse();
    }
}

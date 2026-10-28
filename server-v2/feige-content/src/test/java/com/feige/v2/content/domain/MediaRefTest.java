package com.feige.v2.content.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MediaRefTest {

    @Test
    void rejectsNullParts() {
        assertThatThrownBy(() -> new MediaRef(null, MediaRef.Kind.IMAGE, 10L, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new MediaRef(new MediaRef.PublicMediaId("m-1"), null, 10L, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejectsNonPositiveSize() {
        assertThatThrownBy(() -> new MediaRef(new MediaRef.PublicMediaId("m-1"), MediaRef.Kind.IMAGE, 0L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void imageDoesNotRequireDuration() {
        MediaRef ref = new MediaRef(new MediaRef.PublicMediaId("m-1"), MediaRef.Kind.IMAGE, 2048L, null);
        assertThat(ref.kind()).isEqualTo(MediaRef.Kind.IMAGE);
        assertThat(ref.durationSeconds()).isNull();
    }

    @Test
    void videoAndAudioRequirePositiveDuration() {
        assertThatThrownBy(() -> new MediaRef(new MediaRef.PublicMediaId("m-1"), MediaRef.Kind.VIDEO, 10L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MediaRef(new MediaRef.PublicMediaId("m-1"), MediaRef.Kind.AUDIO, 10L, 0))
                .isInstanceOf(IllegalArgumentException.class);

        MediaRef video = new MediaRef(new MediaRef.PublicMediaId("m-9"), MediaRef.Kind.VIDEO, 10L, 30);
        assertThat(video.durationSeconds()).isEqualTo(30);
    }

    @Test
    void publicMediaIdRejectsBlank() {
        assertThatThrownBy(() -> new MediaRef.PublicMediaId(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MediaRef.PublicMediaId("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(new MediaRef.PublicMediaId("m-1").value()).isEqualTo("m-1");
    }
}

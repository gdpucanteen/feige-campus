package com.feige.v2.social.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class CommentPinTest {
    @Test void sourceSlotsRemainIndependent() {
        var content = PublicId.random();
        var author = new CommentPin(7L, content, PublicId.random(), CommentPin.Source.AUTHOR,
                PublicId.random(), 1L, Instant.EPOCH);
        var admin = new CommentPin(7L, content, PublicId.random(), CommentPin.Source.ADMIN,
                PublicId.random(), 1L, Instant.EPOCH);
        assertThat(author.source()).isNotEqualTo(admin.source());
        assertThat(author.contentId()).isEqualTo(admin.contentId());
    }

    @Test void invalidScopeOrRevisionCannotBePersisted() {
        assertThatThrownBy(() -> new CommentPin(-1, PublicId.random(), PublicId.random(),
                CommentPin.Source.AUTHOR, PublicId.random(), 1, Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CommentPin(7, PublicId.random(), PublicId.random(),
                CommentPin.Source.AUTHOR, PublicId.random(), 0, Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

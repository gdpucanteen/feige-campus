package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

/** Historical anonymous personas remain stored for moderation, but cannot be issued again. */
class CommentPersonaTest {

    @Test
    void anonymousPostAndReplyAreRejectedEvenWithPersonaCapabilityConfigured() {
        var world = new SocialFixtures.World();
        PublicId contentId = SocialFixtures.id("c7");
        world.contentAccess.register(contentId, SocialFixtures.CONTENT_OWNER, SocialFixtures.SCHOOL_A,
                true, SchoolAccessPolicyMode.OFF, null);
        world.commentService.setAnonymousPersonaSecretSupplier(
                () -> "0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var root = world.commentService.post(world.owner("persona-root"), contentId, "实名楼层", false);

        assertThatThrownBy(() -> world.commentService.post(world.owner("persona-post"), contentId, "匿名", true))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> world.commentService.replyTo(world.owner("persona-reply"),
                root.commentId(), "匿名回复", true))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(world.comments.all()).hasSize(1);
    }
}

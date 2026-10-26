package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 私信正文长度口径（IM 打磨 2026-10-24 P1-6）：领域上限 2000 <b>码点</b>——不是 UTF-16 字符数。
 * 2026-10-24 起 REST（@Size 2000 字符）、WS 帧（2000 码点）与领域三方一致；此前
 * "契约/交付层 4000 字符 vs 领域 2000 码点"的双口径会让 2500 汉字过交付层、被领域 400 拒。
 */
@DisplayName("私信正文长度：2000 码点口径（领域为真源）")
class DirectMessageBodyLimitTest {

    private final SocialFixtures.World world = new SocialFixtures.World();

    @Test
    @DisplayName("2001 码点：领域拒绝（VALIDATION_FAILED），不落库")
    void rejectsAbove2000Codepoints() {
        int before = world.messages.size();
        String body = "汉".repeat(2_001);

        assertThatCode(() -> world.messageService.send(world.sender("dm-len-over"),
                SocialFixtures.DM_RECEIVER, body, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(world.messages.size()).isEqualTo(before);
    }

    @Test
    @DisplayName("恰好 2000 码点（4000 个 UTF-16 字符的 emoji 串）：必须放行——口径是码点不是字符")
    void allowsExactly2000CodepointsEvenInUtf16Chars() {
        // 😀 是补充平面字符：1 码点 = 2 个 UTF-16 字符。2000 码点 = 4000 字符——
        // 若实现误用 length() 判定，这条会被错拒（这正是 2026-10-24 之前 WS 帧 4000 字符口径的镜像）。
        String body = "😀".repeat(2_000);

        var receipt = world.messageService.send(world.sender("dm-len-edge"),
                SocialFixtures.DM_RECEIVER, body, null);

        assertThat(receipt.messageId()).as("2000 码点必须正常落库").isNotNull();
        assertThat(world.messages.size()).isEqualTo(1);
    }
}

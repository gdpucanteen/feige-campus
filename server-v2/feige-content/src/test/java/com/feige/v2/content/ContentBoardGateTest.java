package com.feige.v2.content;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.BoardAccessPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 论坛审查 P2-12：发布/转发侧 boardId 存在性+租户+active 校验（幽灵板块收口）。 */
@DisplayName("板块发布闸（P2-12）")
class ContentBoardGateTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final PublicId BOARD = PublicId.parse(ContentFixtures.BOARD_ID);
    private static final PublicId GHOST_BOARD = PublicId.parse("01991306-7c39-7000-8000-0000000000bb");

    /** 装好活跃板块 fake 端口的世界；liveBoards 为放行集合。 */
    private ContentFixtures.World worldWithBoards(java.util.Set<PublicId> liveBoards) {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.service.setBoardAccessPort((tenantId, boardId) -> liveBoards.contains(boardId));
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return world;
    }

    private static ContentCommands.Publish publishCmd(PublicId boardId) {
        return new ContentCommands.Publish(ContentType.POST, boardId, null, List.of(),
                ContentFixtures.SECRET_BODY, List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false,
                null, null);
    }

    @Test
    @DisplayName("活跃板块放行；幽灵板块 400")
    void activeBoardPassesAndGhostRejected() {
        ContentFixtures.World world = worldWithBoards(java.util.Set.of(BOARD));
        var ok = world.service.publish(writerCtx("p12-ok-key").context(), publishCmd(BOARD));
        assertThat(ok.status()).isEqualTo(ContentStatus.UNDER_REVIEW);

        ContentFixtures.World world2 = worldWithBoards(java.util.Set.of(BOARD));
        assertThatThrownBy(() -> world2.service.publish(writerCtx("p12-ghost-key").context(), publishCmd(GHOST_BOARD)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("端口缺席（既有台架形态）行为不变：boardId 照旧透传")
    void missingPortKeepsLegacyBehavior() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var result = world.service.publish(writerCtx("p12-legacy-key").context(), publishCmd(GHOST_BOARD));
        assertThat(result.contentId()).isNotNull();
    }

    private ContentFixtures.CommandFixture writerCtx(String key) {
        return new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, key);
    }
}

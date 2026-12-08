package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.AppealApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.Appeal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 内容治理申诉用例（W2-I-P1-002）：受理闸、OPEN 唯一、裁决终态与反转指令。 */
@DisplayName("内容治理申诉")
class AppealApplicationServiceTest {

    private SocialFixtures.World world;
    private PublicId contentId;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
        contentId = SocialFixtures.id("e0");
    }

    /** 作者上下文（内容作者=内容作者夹具账号）。 */
    private SocialCommandContext owner(String key) {
        return world.owner(key);
    }

    @Test
    @DisplayName("受理：HIDDEN 内容的作者可申诉，SLA=提交+7 天固化；重复提交转重放返回既有行")
    void authorFilesAndReplays() {
        world.contentAccess.registerGoverned(contentId, SocialFixtures.CONTENT_OWNER, SocialFixtures.SCHOOL_A,
                true, false);

        var filed = world.appealService.file(owner("ap-key-001"), "CONTENT", contentId, "内容没有违规");
        assertThat(filed.created()).isTrue();
        assertThat(filed.appeal().status()).isEqualTo(Appeal.Status.OPEN);
        assertThat(filed.appeal().originalState()).isEqualTo("HIDDEN");
        assertThat(filed.appeal().dueAt()).isEqualTo(filed.appeal().createdAt().plus(Appeal.DECISION_SLA));

        var replay = world.appealService.file(owner("ap-key-002"), "CONTENT", contentId, "再提一次");
        assertThat(replay.created()).as("OPEN 唯一：重复提交返回既有行").isFalse();
        assertThat(replay.appeal().id()).isEqualTo(filed.appeal().id());
        assertThat(world.appeals.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("受理闸：非作者 403；目标不在治理态 400；理由过短 400")
    void filingGates() {
        world.contentAccess.registerGoverned(contentId, SocialFixtures.CONTENT_OWNER, SocialFixtures.SCHOOL_A,
                true, false);
        assertThatThrownBy(() -> world.appealService.file(world.verifiedCommenter("ap-key-003"), "CONTENT",
                contentId, "别人的内容也想申诉"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        world.contentAccess.registerGoverned(SocialFixtures.id("e1"), SocialFixtures.CONTENT_OWNER,
                SocialFixtures.SCHOOL_A, false, false);
        assertThatThrownBy(() -> world.appealService.file(owner("ap-key-004"), "CONTENT",
                SocialFixtures.id("e1"), "内容好好的也想申诉"))
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        world.contentAccess.registerGoverned(SocialFixtures.id("e2"), SocialFixtures.CONTENT_OWNER,
                SocialFixtures.SCHOOL_A, false, true);
        assertThatThrownBy(() -> world.appealService.file(owner("ap-key-005"), "CONTENT",
                SocialFixtures.id("e2"), "短"))
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("裁决：成立给 UNHIDE 反转指令，终态不可翻转；维持给空指令")
    void decideReversalAndTerminalGuard() {
        world.contentAccess.registerGoverned(contentId, SocialFixtures.CONTENT_OWNER, SocialFixtures.SCHOOL_A,
                true, false);
        var appeal = world.appealService.file(owner("ap-key-006"), "CONTENT", contentId, "内容没有违规").appeal();

        SocialCommandContext admin = world.ctx(SocialFixtures.id("e5"),
                com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN, SocialFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, "ap-key-007");
        var upheld = world.appealService.decide(admin, appeal.id(), true, "申诉成立，恢复展示");
        assertThat(upheld.reversal()).as("HIDDEN 内容成立 → UNHIDE 反转指令")
                .isEqualTo(java.util.Optional.of(AppealApplicationService.Reversal.UNHIDE_CONTENT));
        assertThat(upheld.appeal().status()).isEqualTo(Appeal.Status.UPHELD);

        assertThatThrownBy(() -> world.appealService.decide(admin, appeal.id(), false, "再改一次口供"))
                .as("终态不可翻转")
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED);

        world.contentAccess.registerGoverned(SocialFixtures.id("e3"), SocialFixtures.CONTENT_OWNER,
                SocialFixtures.SCHOOL_A, false, true);
        var collapsedAppeal = world.appealService.file(owner("ap-key-008"), "CONTENT",
                SocialFixtures.id("e3"), "折叠有误").appeal();
        var rejected = world.appealService.decide(admin, collapsedAppeal.id(), false, "维持折叠判定");
        assertThat(rejected.reversal()).as("维持原判不给反转指令").isEmpty();
        assertThat(rejected.appeal().status()).isEqualTo(Appeal.Status.REJECTED);
    }

    @Test
    @DisplayName("评论申诉：举报折叠层受理，作者自删层 400；成立给 UNFOLD 指令")
    void commentAppeals() {
        SocialFixtures.World fresh = new SocialFixtures.World();
        PublicId gatedContent = SocialFixtures.id("e4");
        fresh.gatedContent(gatedContent, SocialFixtures.CONTENT_OWNER,
                SchoolAccessPolicyMode.VERIFIED_ONLY);
        var comment = fresh.commentService.post(fresh.verifiedCommenter("ap-key-009"), gatedContent,
                "被举报折叠的楼层", false).commentId();
        // 折叠该楼层：用举报域折叠（与生产联动同口径）
        fresh.commentService.foldByReport(fresh.owner("ap-key-010"), comment);

        var filed = fresh.appealService.file(
                SocialFixtures.World.ctx(SocialFixtures.VERIFIED_COMMENTER,
                        com.feige.v2.contracts.tenant.ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, "ap-key-011"),
                "COMMENT", comment, "我的评论没有违规");
        assertThat(filed.appeal().originalState()).isEqualTo("HIDDEN_BY_REPORT");
        var decided = fresh.appealService.decide(
                fresh.ctx(SocialFixtures.id("e6"), com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN,
                        SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A,
                        "ap-key-012"),
                filed.appeal().id(), true, "折叠有误，恢复展示");
        assertThat(decided.reversal())
                .isEqualTo(java.util.Optional.of(AppealApplicationService.Reversal.UNFOLD_COMMENT));

        // 作者自删的评论：终态不受理
        PublicId selfDeleted = fresh.commentService.post(fresh.verifiedCommenter("ap-key-013"), gatedContent,
                "自己删掉的楼层", false).commentId();
        fresh.commentService.delete(fresh.verifiedCommenter("ap-key-014"), selfDeleted);
        assertThatThrownBy(() -> fresh.appealService.file(fresh.verifiedCommenter("ap-key-015"), "COMMENT",
                selfDeleted, "想恢复删除的评论"))
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}

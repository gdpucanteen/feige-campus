package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 举报裁决（解除折叠）的租户边界。
 *
 * <p>举报达到阈值会<b>自动折叠</b>评论/内容，而驳回举报是把它们放出来的唯一正规出口。
 * 此前 {@code decide} 只看"是不是管理员"，不看"这条举报是哪所学校的"，而折叠动作本身
 * （{@code foldByReport}/{@code unfold}）连操作者都不传——于是任一学校的管理员拿到别校的
 * 举报 ID，就能驳回它并把对方被折叠的违规评论恢复可见。
 *
 * <p>同一条规则在相邻的治理动作上早就有了（{@code hideByModeration} 要求同校），这里补齐的是
 * 举报联动那条支路：裁决按举报所属学校把住，折叠与解除再各自按评论所属学校把第二道。
 */
@DisplayName("举报裁决：成立维持折叠，驳回解除折叠，且只能在本校范围内")
class ReportAdjudicationTest {

    private SocialFixtures.World world;
    private PublicId commentId;
    private PublicId reportId;

    @BeforeEach
    void foldCommentByThreeReports() {
        world = new SocialFixtures.World();
        PublicId contentId = SocialFixtures.id("c0");
        world.gatedContent(contentId, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.VERIFIED_ONLY);
        world.contentSummaries.seed(contentId, SocialFixtures.SECRET_BODY);
        commentId = world.commentService.post(world.verifiedCommenter("adj00key001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();

        world.reportService.file(world.owner("adj01key001"), commentId, ReactionTargetType.COMMENT,
                Report.Reason.SPAM, "广告");
        world.reportService.file(world.verifiedCommenter("adj02key001"), commentId, ReactionTargetType.COMMENT,
                Report.Reason.SPAM, "广告");
        ReportApplicationService.Filing third = world.reportService.file(
                world.ctx(SocialFixtures.OTHER_SCHOOL_READER, ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_B, "adj03key001"),
                commentId, ReactionTargetType.COMMENT, Report.Reason.SPAM, "广告");
        assertThat(third.foldedByThreshold()).as("阈值 3 条不同举报人应触发自动折叠").isTrue();
        reportId = third.report().reportId();
        assertThat(world.comments.findById(commentId).orElseThrow().status())
                .isEqualTo(CommentStatus.HIDDEN_BY_REPORT);
    }

    private SocialCommandContext adminOf(long school, String key) {
        return world.ctx(SocialFixtures.id("ad"), ActorRole.SCHOOL_ADMIN, school,
                VerificationStatus.VERIFIED, school, key);
    }

    @Test
    @DisplayName("举报人结果列表：只出本人举报；裁决后带理由；他人列表看不到这条")
    void myReportsScopesToReporterAndExposesDecisionReason() {
        var reporter = world.ctx(SocialFixtures.OTHER_SCHOOL_READER, ActorRole.STUDENT,
                SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_B, "myrep0001");
        var before = world.reportService.myReports(reporter, null, 10);
        assertThat(before.items()).extracting(ReportApplicationService.MyReportView::reportId)
                .as("第三条举报由 OTHER_SCHOOL_READER 提交，结果页必须能看到")
                .contains(reportId);
        var otherReporter = world.ctx(SocialFixtures.CONTENT_OWNER, ActorRole.STUDENT,
                SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, "myrep0002");
        assertThat(world.reportService.myReports(otherReporter, null, 10).items())
                .extracting(ReportApplicationService.MyReportView::reportId)
                .as("举报人只能看到自己的举报")
                .doesNotContain(reportId);

        world.reportService.decide(adminOf(SocialFixtures.SCHOOL_A, "myrep0003"), reportId,
                Report.Status.REJECTED, "复核不构成违规");
        var after = world.reportService.myReports(reporter, null, 10);
        ReportApplicationService.MyReportView row = after.items().stream()
                .filter(item -> item.reportId().equals(reportId))
                .findFirst().orElseThrow();
        assertThat(row.status()).isEqualTo(Report.Status.REJECTED);
        assertThat(row.decidedAt()).isNotNull();
        assertThat(row.decisionReason()).as("驳回理由必须回到举报人眼前").isEqualTo("复核不构成违规");
    }

    @Test
    @DisplayName("举报队列只出待裁决两态：折叠举报在列，裁决后离场；非管理员不可见")
    void queueListsPendingAndFoldedOnly() {
        var admin = adminOf(SocialFixtures.SCHOOL_A, "queue00001");
        var queueStates = java.util.List.of(Report.Status.PENDING, Report.Status.FOLDED);

        var queue = world.reportService.queue(admin, queueStates, null, 20);
        assertThat(queue.items())
                .extracting(ReportApplicationService.ReportAdminView::reportId)
                .as("阈值折叠的举报必须出现在待裁决队列里（这是解封工作台的数据源）")
                .contains(reportId);

        world.reportService.decide(admin, reportId, Report.Status.REJECTED, "复核不构成违规");
        var after = world.reportService.queue(admin, queueStates, null, 20);
        assertThat(after.items())
                .extracting(ReportApplicationService.ReportAdminView::reportId)
                .as("已裁决（REJECTED）的举报离开待裁决队列")
                .doesNotContain(reportId);

        assertThatThrownBy(() -> world.reportService.queue(world.owner("queue00002"), queueStates, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("本校管理员驳回：目标上全部未决举报裁完才解封；仍有未决时维持折叠（论坛审查 2026-10-01 P2-7）")
    void rejectingReportRestoresComment() {
        // 第一份驳回：同目标还有 2 份未决举报，折叠必须维持——此前第 1 份被驳回即解封，
        // 其余举报"挂着但已解封"
        Report decided = world.reportService.decide(adminOf(SocialFixtures.SCHOOL_A, "decide0001"), reportId,
                Report.Status.REJECTED, "复核不构成违规");
        assertThat(decided.status()).isEqualTo(Report.Status.REJECTED);
        assertThat(world.comments.findById(commentId).orElseThrow().status())
                .as("仍有未决举报时不得提前解封")
                .isEqualTo(CommentStatus.HIDDEN_BY_REPORT);

        // 待裁决队列逐份裁完 → 解封
        var admin = adminOf(SocialFixtures.SCHOOL_A, "decide0001");
        var pending = world.reportService.queue(admin,
                java.util.List.of(Report.Status.PENDING, Report.Status.FOLDED), null, 20).items();
        for (int index = 0; index < pending.size(); index++) {
            world.reportService.decide(admin, pending.get(index).reportId(), Report.Status.REJECTED,
                    "批量复核不构成违规 " + index);
        }
        assertThat(world.comments.findById(commentId).orElseThrow().status()).isEqualTo(CommentStatus.VISIBLE);
        assertThat(world.commentService.thread(world.verifiedViewer(), SocialFixtures.id("c0"), null, 20).items())
                .singleElement()
                .extracting(CommentApplicationService.CommentView::body)
                .isEqualTo(SocialFixtures.SECRET_COMMENT);
    }

    @Test
    @DisplayName("终态守卫：已裁决的举报不可再裁（此前 UPHELD⇄REJECTED 可反复翻转，论坛审查 P2-6）")
    void decidedReportCannotBeReDecided() {
        var admin = adminOf(SocialFixtures.SCHOOL_A, "guard00001");
        world.reportService.decide(admin, reportId, Report.Status.UPHELD, "确认违规内容");

        assertThatThrownBy(() -> world.reportService.decide(admin, reportId, Report.Status.REJECTED, "改判尝试"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("折叠阈值只数未决举报（B2 / D5）：已裁决举报不再贡献阈值，误伤解封不被一人翻案")
    void decidedReportsDoNotCountTowardThreshold() {
        // 全部 3 份驳回 → 解封（沿用 P2-7 的批量裁决路径）
        var admin = adminOf(SocialFixtures.SCHOOL_A, "thresh0001");
        var pending = world.reportService.queue(admin,
                java.util.List.of(Report.Status.PENDING, Report.Status.FOLDED), null, 20).items();
        for (var row : pending) {
            world.reportService.decide(admin, row.reportId(), Report.Status.REJECTED, "批量复核不构成违规");
        }
        assertThat(world.comments.findById(commentId).orElseThrow().status()).isEqualTo(CommentStatus.VISIBLE);

        // 第 4 人一人举报：已裁决的 3 份不计入阈值（阈值 3）——旧口径下立即再次折叠
        ReportApplicationService.Filing fourth = world.reportService.file(
                world.verifiedCommenter("thresh0002"), commentId, ReactionTargetType.COMMENT,
                Report.Reason.SPAM, "个人恩怨举报");
        assertThat(fourth.foldedByThreshold())
                .as("已裁决举报不得计入阈值：解封后不该被一个新举报翻回折叠")
                .isFalse();
        assertThat(world.comments.findById(commentId).orElseThrow().status()).isEqualTo(CommentStatus.VISIBLE);
    }

    @Test
    @DisplayName("本校管理员认定成立：折叠维持原样，不是裁决就顺手放开")
    void upholdingReportKeepsCommentFolded() {
        world.reportService.decide(adminOf(SocialFixtures.SCHOOL_A, "decide0002"), reportId,
                Report.Status.UPHELD, "确认违规内容");

        assertThat(world.comments.findById(commentId).orElseThrow().status())
                .isEqualTo(CommentStatus.HIDDEN_BY_REPORT);
    }

    @Test
    @DisplayName("跨校管理员裁决被拒：举报结论不落库，被折叠的评论也不会被放出")
    void crossSchoolAdminCannotAdjudicate() {
        assertThatThrownBy(() -> world.reportService.decide(adminOf(SocialFixtures.SCHOOL_B, "decide0003"),
                reportId, Report.Status.REJECTED, "越权尝试"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        Report stored = world.reports.findById(reportId).orElseThrow();
        assertThat(stored.status()).as("越权裁决不得改写举报结论").isEqualTo(Report.Status.FOLDED);
        assertThat(world.comments.findById(commentId).orElseThrow().status())
                .as("越权裁决不得解除折叠").isEqualTo(CommentStatus.HIDDEN_BY_REPORT);
    }

    @Test
    @DisplayName("非管理员不能裁决：举报人自己无法自审自批")
    void nonAdminCannotAdjudicate() {
        assertThatThrownBy(() -> world.reportService.decide(world.owner("decide0004"), reportId,
                Report.Status.REJECTED, "自己举报自己放行"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("第二道闸门：直接调 unfold 也认评论自己的学校，不靠调用方自律")
    void unfoldIsTenantScopedOnTheCommentItself() {
        assertThatThrownBy(() -> world.commentService.unfold(adminOf(SocialFixtures.SCHOOL_B, "unfold0001"),
                commentId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        world.commentService.unfold(adminOf(SocialFixtures.SCHOOL_A, "unfold0002"), commentId);
        assertThat(world.comments.findById(commentId).orElseThrow().status()).isEqualTo(CommentStatus.VISIBLE);
    }

    @Test
    @DisplayName("用户目标举报按归属学校收口：本校可开单，跨校被租户闸拒绝（论坛审查 2026-10-12 P2-2）")
    void reportingUserIsTenantScopedByTargetHomeSchool() {
        // A 校学生举报 A 校用户（homeSchoolId == 当前租户）：受理，duplicate=false
        ReportApplicationService.Filing same = world.reportService.file(world.owner("userrpt0001"),
                SocialFixtures.VERIFIED_COMMENTER, ReactionTargetType.USER, Report.Reason.HARASSMENT, "骚扰");
        assertThat(same.duplicate()).as("本校用户举报应被受理而不是当重复").isFalse();

        // A 校学生举报 B 校用户（homeSchoolId=B ≠ 当前租户 A）：被拒，不得跨校建单
        assertThatThrownBy(() -> world.reportService.file(world.owner("userrpt0002"),
                SocialFixtures.OTHER_SCHOOL_READER, ReactionTargetType.USER, Report.Reason.HARASSMENT, "骚扰"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("裁决落定后给举报人发站内信（闭环通知，eventId 幂等防重复扇出）")
    void decidingReportNotifiesReporter() {
        // 第三条举报的举报人是 OTHER_SCHOOL_READER（@BeforeEach 里 file 时的 actor）。
        world.reportService.decide(adminOf(SocialFixtures.SCHOOL_A, "notify0001"), reportId,
                Report.Status.REJECTED, "复核不构成违规");

        Notification toReporter = world.notifications.findFirstFor(SocialFixtures.OTHER_SCHOOL_READER)
                .orElseThrow(() -> new AssertionError("举报人在裁决后应收到站内信"));
        assertThat(toReporter.recipientId()).isEqualTo(SocialFixtures.OTHER_SCHOOL_READER);
        assertThat(toReporter.action()).isEqualTo(Notification.NotificationAction.SYSTEM);
        assertThat(toReporter.targetType()).isEqualTo(Notification.NotificationTargetType.COMMENT);
        assertThat(toReporter.eventId()).isEqualTo("report:outcome:" + reportId.value());
    }
}

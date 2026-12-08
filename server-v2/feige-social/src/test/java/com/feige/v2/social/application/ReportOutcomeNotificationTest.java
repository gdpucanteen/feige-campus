package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.application.NotificationApplicationService.NotificationView;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.ReportOutcomeQueryPort;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 举报结果通知必须自带结论（PMX-P1-12）。
 *
 * <p>此前裁决落库后只扇出一条 {@code SYSTEM} 通知，标题恒为「系统通知」：举报人收到"有一条通知"
 * 却不知道成立还是驳回，只能去问客服——而结论其实早就在 {@code content_report} 行上
 * （{@code GET /api/v2/reports/mine} 已能读到 status/decisionReason）。缺的是把结论与落地页
 * 一并放进通知负载，让通知自己把话说完。
 *
 * <p>结论只在读侧现算（不落第二份治理文本）：理由的唯一真源仍是举报行，通知只是指针；
 * 因此这里的断言同时钉住两条隐私边界——被举报正文不外传、裁决人账号不外传。
 */
@DisplayName("举报结果通知：结论、路由与脱敏")
class ReportOutcomeNotificationTest {

    private SocialFixtures.World world;
    private PublicId commentId;
    private PublicId reportId;

    @BeforeEach
    void reporterFilesOneCommentReport() {
        world = new SocialFixtures.World();
        PublicId contentId = SocialFixtures.id("c0");
        world.gatedContent(contentId, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.VERIFIED_ONLY);
        world.contentSummaries.seed(contentId, SocialFixtures.SECRET_BODY);
        // 被举报的评论由"认证同学"发布，举报人是内容作者：两者都不能出现在通知文案里。
        commentId = world.commentService.post(world.verifiedCommenter("pmx12key001"), contentId,
                SocialFixtures.SECRET_COMMENT, false).commentId();
        reportId = world.reportService.file(world.owner("pmx12key002"), commentId, ReactionTargetType.COMMENT,
                Report.Reason.SPAM, "广告导流").report().reportId();
    }

    private SocialCommandContext adminOfSchoolA(String key) {
        return world.ctx(SocialFixtures.id("ad"), ActorRole.SCHOOL_ADMIN, SocialFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, SocialFixtures.SCHOOL_A, key);
    }

    /** 举报人收件箱里的那条裁决通知。 */
    private NotificationView outcomeNotification() {
        return outcomeNotification(world.ownerViewer());
    }

    private NotificationView outcomeNotification(com.feige.v2.contracts.access.ViewerAccess reporter) {
        List<NotificationView> items = world.notificationService
                .pageOf(reporter, SocialFixtures.SCHOOL_A, false, null, 20).items();
        return items.stream()
                .filter(view -> view.action() == com.feige.v2.social.domain.Notification.NotificationAction.SYSTEM)
                .findFirst()
                .orElseThrow(() -> new AssertionError("裁决后举报人应收到一条 SYSTEM 通知，实际收件箱：" + items));
    }

    @Test
    @DisplayName("举报成立：通知文案自己说出「成立」，不要求举报人再去找客服")
    void upheldNotificationStatesTheConclusion() {
        world.reportService.decide(adminOfSchoolA("pmx12key003"), reportId, Report.Status.UPHELD, "确认违规导流");

        assertThat(outcomeNotification().body())
                .as("举报人必须从通知本身读到结论")
                .contains("成立");
    }

    @Test
    @DisplayName("举报驳回：通知文案自己说出「驳回」，与成立给出不同结论")
    void rejectedNotificationStatesTheConclusion() {
        world.reportService.decide(adminOfSchoolA("pmx12key004"), reportId, Report.Status.REJECTED, "复核不构成违规");

        String body = outcomeNotification().body();
        assertThat(body).as("驳回也必须写清楚，不能一律「系统通知」").contains("驳回");
    }

    @Test
    @DisplayName("结论脱敏：通知既不带被举报正文，也不带裁决人账号")
    void outcomeTextCarriesNoPrivatePayload() {
        world.reportService.decide(adminOfSchoolA("pmx12key005"), reportId, Report.Status.UPHELD, "确认违规导流");

        NotificationView view = outcomeNotification();
        String rendered = view.body() + " " + view.snippet();
        assertThat(rendered)
                .as("通知文案是结论，不是被举报内容本身")
                .doesNotContain(SocialFixtures.SECRET_COMMENT)
                .doesNotContain(SocialFixtures.SECRET_BODY);
        assertThat(rendered)
                .as("裁决人账号不外发（与 MyReportView 同一口径）")
                .doesNotContain(SocialFixtures.id("ad").value())
                .doesNotContain(SocialFixtures.id("ad").value().substring(0, 8));
    }

    @Test
    @DisplayName("负载结构化：结论枚举 + 理由摘要 + 举报结果页路由一起下发，前端无需二次猜测")
    void payloadCarriesOutcomeReasonAndRoute() {
        world.reportService.decide(adminOfSchoolA("pmx12key006"), reportId, Report.Status.UPHELD, "确认违规导流");

        NotificationView view = outcomeNotification();
        assertThat(view.outcome()).as("结论词汇与举报行同一套（UPHELD/REJECTED）").isEqualTo(Report.Status.UPHELD);
        assertThat(view.decisionReason()).as("理由摘要直接来自举报行，不在通知里另存一份").isEqualTo("确认违规导流");
        assertThat(view.route())
                .as("路由直达已有的举报结果页（/v2/pages/reports/index），不是被举报对象")
                .isEqualTo("/v2/pages/reports/index");
    }

    @Test
    void reporterKeepsTheirDecisionWhenOriginalCommentBecomesInaccessible() {
        world.reportService.decide(adminOfSchoolA("pmx12key015"), reportId, Report.Status.UPHELD, "确认违规导流");
        world.notificationService.setReferenceAccess(viewer -> notice -> {
            throw ErrorCode.CONTENT_VISIBILITY_DENIED.of("评论已收紧");
        });
        var view = outcomeNotification();
        assertThat(view.allowed()).isTrue();
        assertThat(view.outcome()).isEqualTo(Report.Status.UPHELD);
        assertThat(view.decisionReason()).isEqualTo("确认违规导流");
        assertThat(view.route()).isEqualTo("/v2/pages/reports/index");
        assertThat(view.targetId()).isNull();
        assertThat(view.exposedActorId()).isNull();
    }

    @Test
    @DisplayName("驳回给出 REJECTED：与成立的结论不能是同一个值")
    void rejectedPayloadCarriesRejectedOutcome() {
        world.reportService.decide(adminOfSchoolA("pmx12key007"), reportId, Report.Status.REJECTED, "复核不构成违规");

        NotificationView view = outcomeNotification();
        assertThat(view.outcome()).isEqualTo(Report.Status.REJECTED);
        assertThat(view.decisionReason()).isEqualTo("复核不构成违规");
    }

    @Test
    @DisplayName("裁决理由过长时按摘要口径截断（契约 decisionReason maxLength=120）")
    void longDecisionReasonIsSummarisedNotTruncatedMidCodePoint() {
        String longReason = "长".repeat(200);
        world.reportService.decide(adminOfSchoolA("pmx12key008"), reportId, Report.Status.UPHELD, longReason);

        NotificationView view = outcomeNotification();
        assertThat(view.decisionReason()).hasSize(120);
        assertThat(longReason).startsWith(view.decisionReason().replace("…", ""));
    }

    @Test
    @DisplayName("列表渲染按页批量取结论：三条举报通知只问一次，不许每行一次查询")
    void pageRenderingBatchesTheOutcomeLookup() {
        PublicId contentId = SocialFixtures.id("c0");
        SocialCommandContext admin = adminOfSchoolA("pmx12key009");
        List<PublicId> reports = new java.util.ArrayList<>();
        for (int index = 0; index < 3; index++) {
            PublicId comment = world.commentService.post(world.verifiedCommenter("pmx12batch" + index), contentId,
                    "第 " + index + " 条广告评论", false).commentId();
            reports.add(world.reportService.file(world.owner("pmx12batch" + index), comment,
                    ReactionTargetType.COMMENT, Report.Reason.SPAM, "广告导流").report().reportId());
        }
        for (PublicId id : reports) {
            world.reportService.decide(admin, id, Report.Status.UPHELD, "确认违规");
        }
        world.reportService.decide(admin, reportId, Report.Status.REJECTED, "复核不构成违规");

        CountingOutcomes counting = new CountingOutcomes(new ReportOutcomeQuery(world.reports));
        world.notificationService.setReportOutcomes(counting);

        List<NotificationView> items = world.notificationService
                .pageOf(world.ownerViewer(), SocialFixtures.SCHOOL_A, false, null, 20).items();
        List<NotificationView> decided = items.stream()
                .filter(view -> view.action()
                        == com.feige.v2.social.domain.Notification.NotificationAction.SYSTEM)
                .toList();
        assertThat(decided).as("四条裁决 → 四条通知（同一举报人的不同目标不互相吞掉）").hasSize(4);
        assertThat(counting.calls).as("整页只允许一次批量查询（N+1 会把列表读打成 4 次）").isEqualTo(1);
        assertThat(counting.lastRequested).as("批量只收举报结果通知的行 ID，不给无关行做查询").hasSize(4);
        assertThat(decided).allSatisfy(view -> assertThat(view.outcome()).isNotNull());
    }

    @Test
    @DisplayName("同一次裁决重放只扇出一条：幂等键形状不变，路由随重放回读")
    void replayKeepsSingleRowAndRoute() {
        world.reportService.decide(adminOfSchoolA("pmx12key010"), reportId, Report.Status.UPHELD, "确认违规导流");
        NotificationView view = outcomeNotification();

        NotificationApplicationService.Issuance sameShape = new NotificationApplicationService.Issuance(
                SocialFixtures.CONTENT_OWNER, null,
                com.feige.v2.social.domain.Notification.NotificationAction.SYSTEM,
                com.feige.v2.social.domain.Notification.NotificationTargetType.COMMENT,
                commentId, null, SocialFixtures.SCHOOL_A,
                "report:outcome:" + reportId.value(), null, null, null, view.route());
        int before = world.notifications.size();
        NotificationApplicationService.Receipt replay = world.notificationService.issue(sameShape);

        assertThat(replay.outcome()).isEqualTo(NotificationApplicationService.Receipt.Outcome.REPLAY);
        assertThat(world.notifications.size()).as("重放不得多落一行").isEqualTo(before);
    }

    @Test
    @DisplayName("跨校与未决都拿不到结论：查询按租户收窄，只认终态裁决")
    void outcomeLookupIsTenantScopedAndTerminalOnly() {
        ReportOutcomeQuery query = new ReportOutcomeQuery(world.reports);
        world.reportService.decide(adminOfSchoolA("pmx12key011"), reportId, Report.Status.UPHELD, "确认违规导流");

        assertThat(query.outcomesOf(SocialFixtures.SCHOOL_A, List.of(reportId))).containsKey(reportId);
        assertThat(query.outcomesOf(SocialFixtures.SCHOOL_B, List.of(reportId)))
                .as("别的学校读不到这条举报的结论")
                .isEmpty();

        // 未裁决（PENDING）与自动折叠（FOLDED）不是结论，不进结果
        PublicId pending = world.reportService.file(world.verifiedCommenter("pmx12key012"), commentId,
                ReactionTargetType.COMMENT, Report.Reason.HARASSMENT, "骚扰").report().reportId();
        assertThat(query.outcomesOf(SocialFixtures.SCHOOL_A, List.of(pending)))
                .as("待处理的举报没有结论可下发")
                .isEmpty();
    }

    @Test
    @DisplayName("LISTING 商品举报裁决同样通知举报人（W2-I-P2-005 收口）：结论/理由/路由齐备")
    void listingReportOutcomeNotifiesReporter() {
        PublicId listingId = SocialFixtures.id("d1");
        PublicId listingReportId = world.reportService.file(world.owner("lstkey001"), listingId,
                ReactionTargetType.LISTING, Report.Reason.FRAUD, "疑似假货").report().reportId();
        world.reportService.decide(adminOfSchoolA("lstkey002"), listingReportId, Report.Status.UPHELD, "确认假货");

        NotificationView view = outcomeNotification();
        assertThat(view.targetType()).as("商品举报结论通知带 LISTING 目标类型")
                .isEqualTo(com.feige.v2.social.domain.Notification.NotificationTargetType.LISTING);
        assertThat(view.outcome()).isEqualTo(Report.Status.UPHELD);
        assertThat(view.decisionReason()).isEqualTo("确认假货");
        assertThat(view.route()).isEqualTo("/v2/pages/reports/index");
    }

    @Test
    @DisplayName("私信消息举报结论通知不含正文，且落举报结果页")
    void directMessageReportOutcomeNotifiesReporterWithoutCopyingBody() {
        PublicId messageId = PublicId.random();
        world.reportableMessages.add(messageId);
        var reporter = SocialFixtures.World.ctx(SocialFixtures.DM_RECEIVER,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, null, "dmout001key");
        PublicId reportId = world.reportService.file(reporter, messageId, ReactionTargetType.DIRECT_MESSAGE,
                Report.Reason.HARASSMENT, null).report().reportId();
        world.reportService.decide(adminOfSchoolA("dmout002key"), reportId, Report.Status.UPHELD, "骚扰成立");

        NotificationView view = outcomeNotification(world.newViewer(SocialFixtures.DM_RECEIVER,
                com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, null));
        assertThat(view.targetType()).isEqualTo(Notification.NotificationTargetType.DIRECT_MESSAGE);
        assertThat(view.targetId()).isEqualTo(messageId);
        assertThat(view.route()).isEqualTo("/v2/pages/reports/index");
        assertThat(view.decisionReason()).isEqualTo("骚扰成立");
    }

    @Test
    @DisplayName("被挡下来的通知不许只换正文、结论照发：可见性结论对整行生效")
    void deniedViewRefusesToCarryConclusionOrRoute() {
        assertThatThrownBy(() -> new NotificationView(SocialFixtures.id("d0"),
                com.feige.v2.social.domain.Notification.NotificationAction.COMMENT, false,
                ErrorCode.CONTENT_VISIBILITY_DENIED, com.feige.v2.contracts.access.AccessDecision.MASKED_EXCERPT,
                null, null, com.feige.v2.social.domain.Notification.NotificationTargetType.CONTENT,
                SocialFixtures.id("c0"), false, java.time.Instant.now(), null, null, null,
                "/v2/pages/reports/index", Report.Status.UPHELD, "确认违规导流"))
                .as("无权行携带裁决结论/路由必须当场阻断，而不是静默少一列")
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONTENT_VISIBILITY_DENIED);
    }

    /** 计数代理：批量口径只有在这里才可见（否则一次一问也能给出同样的页面）。 */
    private static final class CountingOutcomes implements ReportOutcomeQueryPort {

        private final ReportOutcomeQueryPort delegate;
        private int calls;
        private java.util.Collection<PublicId> lastRequested = List.of();

        private CountingOutcomes(ReportOutcomeQueryPort delegate) {
            this.delegate = delegate;
        }

        @Override
        public java.util.Map<PublicId, ReportOutcomeQueryPort.Outcome> outcomesOf(long tenantId,
                                                                                 java.util.Collection<PublicId> ids) {
            calls++;
            lastRequested = ids;
            return delegate.outcomesOf(tenantId, ids);
        }
    }
}

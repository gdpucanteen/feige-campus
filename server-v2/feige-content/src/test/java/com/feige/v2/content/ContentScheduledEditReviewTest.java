package com.feige.v2.content;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.MachineDecision;
import com.feige.v2.content.port.ContentSecurityScanPort;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P0-01：定时发布走"过审持有"模型——审核通过但未到点仍停在 UNDER_REVIEW，
 * 此时作者仍可编辑。旧实现只在 PUBLISHED 时清审核结论，导致改完违规正文后
 * 旧的 APPROVED 结论与 publish_at 原样保留，到点 publishIfDue 直接发布未经重审的正文。
 */
@DisplayName("P0-01 定时过审帖编辑后必须重新审核")
class ContentScheduledEditReviewTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final String CLEAN_BODY = "改过的干净正文-新版本";
    private static final String RISKY_BODY = "改过的违规正文-待重审";

    /** 进程内机审桩：结论可编程，判定逻辑仍走真实 applyMachineOutcome。 */
    private static final class ProgrammableScanPort implements ContentSecurityScanPort {

        final List<String> scannedTexts = new CopyOnWriteArrayList<>();
        private final AtomicReference<ScanResult> verdict = new AtomicReference<>();

        void willReturn(ScanResult result) {
            this.verdict.set(result);
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public ScanResult scanText(long tenantId, PublicId authorId, String text) {
            scannedTexts.add(text);
            return verdict.get();
        }
    }

    private static ContentFixtures.CommandFixture writer() {
        return new ContentFixtures.CommandFixture(AUTHOR,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                "sched-edit-" + System.nanoTime());
    }

    private static ContentFixtures.World worldWithScan(ProgrammableScanPort scan) {
        ContentFixtures.World world = new ContentFixtures.World();
        world.service.setSecurityScanPort(scan);
        return world;
    }

    @Test
    @DisplayName("场景 1（域层）：过审持有的定时帖编辑后清空 review/publishAt/machineDecision，到点不发布")
    void editingApprovedScheduledContentClearsApprovalAndSchedule() {
        ContentFixtures.World world = new ContentFixtures.World();
        Instant due = world.time.now().plus(Duration.ofHours(1));
        PublicId contentId = world.publishScheduled(AUTHOR, due, ContentFixtures.SECRET_BODY);
        world.approve(contentId);

        Content approvedHold = world.contents.findById(contentId).orElseThrow();
        assertThat(approvedHold.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(approvedHold.review()).isNotNull();
        assertThat(approvedHold.publishAt()).isEqualTo(due);

        approvedHold.editContent(RISKY_BODY, null, null, null, world.time);

        assertThat(approvedHold.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(approvedHold.review())
                .as("旧 APPROVED 结论对应旧正文，编辑后不得继续为新正文背书").isNull();
        assertThat(approvedHold.publishAt())
                .as("没有审核结论就不能保留发布时刻").isNull();
        assertThat(approvedHold.machineDecision()).isNull();
        assertThat(approvedHold.submittedAt()).isEqualTo(world.time.now());
        assertThat(approvedHold.reviewDueAt()).isEqualTo(world.time.now().plus(Content.REVIEW_SLA));
        // 域级防线：到点也不得翻 PUBLISHED
        assertThat(approvedHold.publishIfDue(due.plusSeconds(60))).isNull();
    }

    @Test
    @DisplayName("场景 1（服务层）：编辑后机审 RISKY → 无 review、无 publishAt，到点扫描为空且不发布")
    void riskyEditAfterApprovalCannotPublishAtDueTime() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.risky("label=20002"));
        ContentFixtures.World world = worldWithScan(scan);
        Instant due = world.time.now().plus(Duration.ofHours(1));
        PublicId contentId = world.publishScheduled(AUTHOR, due, ContentFixtures.SECRET_BODY);
        world.approve(contentId);

        world.service.edit(writer().context(), contentId, new ContentCommands.Edit(RISKY_BODY, null, null, null));

        Content edited = world.contents.findById(contentId).orElseThrow();
        assertThat(edited.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(edited.review()).isNull();
        assertThat(edited.publishAt()).isNull();
        assertThat(edited.machineDecision()).isEqualTo(MachineDecision.RISKY);

        world.time.set(due.plusSeconds(1));
        assertThat(world.service.dueScheduledPublishes(50))
                .as("无审核结论的定时帖不得进入发布扫描").isEmpty();
        assertThat(world.contents.findById(contentId).orElseThrow().status())
                .isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(world.search.docs).as("未经重审的正文不得进检索索引").doesNotContainKey(contentId.value());
    }

    @Test
    @DisplayName("场景 2：编辑干净正文 + 机审 PASS → 重新过审并按原 scheduledAt 发布新正文")
    void cleanEditRepassesMachineReviewAndKeepsOriginalSchedule() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.pass("label=100"));
        ContentFixtures.World world = worldWithScan(scan);
        Instant due = world.time.now().plus(Duration.ofHours(1));
        PublicId contentId = world.publishScheduled(AUTHOR, due, ContentFixtures.SECRET_BODY);
        world.approve(contentId);

        world.service.edit(writer().context(), contentId, new ContentCommands.Edit(CLEAN_BODY, null, null, null));

        Content reapproved = world.contents.findById(contentId).orElseThrow();
        assertThat(reapproved.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(reapproved.review()).isNotNull();
        assertThat(reapproved.review().approved()).isTrue();
        assertThat(reapproved.machineDecision()).isEqualTo(MachineDecision.PASS);
        assertThat(reapproved.publishAt())
                .as("重审通过与首次过审同口径：按原定时时刻重新持有").isEqualTo(due);
        assertThat(scan.scannedTexts).as("编辑必须重扫新正文").anyMatch(text -> text.contains(CLEAN_BODY));
        assertThat(world.search.docs).as("重审通过前不进索引").doesNotContainKey(contentId.value());

        world.time.set(due);
        var tasks = world.service.dueScheduledPublishes(50);
        assertThat(tasks).hasSize(1);
        var applied = world.service.applyScheduledPublish(tasks.get(0), "trace-sched-edit");
        assertThat(applied).isPresent();
        assertThat(applied.get().status()).isEqualTo(ContentStatus.PUBLISHED);
        assertThat(world.search.docs.get(contentId.value()).excerpt()).contains(CLEAN_BODY);
    }

    @Test
    @DisplayName("回归：已发布帖编辑仍强制下线重审（PUBLISHED → UNDER_REVIEW，review/publishAt 清空）")
    void editingPublishedContentStillReturnsToReview() {
        ContentFixtures.World world = new ContentFixtures.World();
        PublicId contentId = world.publishPublished(AUTHOR,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);

        world.service.edit(writer().context(), contentId, new ContentCommands.Edit("已发布帖改正文", null, null, null));

        Content edited = world.contents.findById(contentId).orElseThrow();
        assertThat(edited.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(edited.review()).isNull();
        assertThat(edited.publishAt()).isNull();
    }

    @Test
    @DisplayName("回归：本来就待人工审核（review 为空）的定时帖编辑不伪造发布时刻")
    void editingPendingReviewContentDoesNotInventSchedule() {
        ContentFixtures.World world = new ContentFixtures.World();
        Instant due = world.time.now().plus(Duration.ofHours(1));
        PublicId contentId = world.publishScheduled(AUTHOR, due, ContentFixtures.SECRET_BODY);

        world.service.edit(writer().context(), contentId, new ContentCommands.Edit("待审帖改正文", null, null, null));

        Content edited = world.contents.findById(contentId).orElseThrow();
        assertThat(edited.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(edited.review()).isNull();
        assertThat(edited.publishAt()).isNull();
        assertThat(world.service.dueScheduledPublishes(50)).isEmpty();
    }
}

package com.feige.v2.content.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.ContentFixtures;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.MachineDecision;
import com.feige.v2.content.domain.ReviewRecord;
import com.feige.v2.content.port.ContentSecurityScanPort;
import com.feige.v2.kernel.id.PublicId;

/**
 * 机审管线（V69）回归：发布/转发/编辑在机审端口三种结论（PASS/RISKY/ERROR）与"扫描通道故障"
 * 下的落点。机审通过必须以 AUTO_MODEL 证据落系统操作者的审核行并自动发布；RISKY/ERROR/扫描失败
 * 一律留在人工队列（绝不静默放行）；定时帖过审后保持"过审持有"；编辑打回重扫必须覆盖旧结论。
 *
 * <p>机审桩 {@code available()=true}、结论可编程，判定逻辑全部走真实的
 * {@link ContentApplicationService#applyMachineOutcome}——测的是应用服务接线，不是桩自己。
 */
@DisplayName("机审管线（V69）：发布/转发/编辑的扫描结论与降级")
class MachineReviewPipelineTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final String BODY = "普通校园动态正文";

    /** 进程内机审桩：装配即 available，结论可编程；也可编程为扫描通道抛异常。 */
    private static final class ProgrammableScanPort implements ContentSecurityScanPort {

        final List<String> scannedTexts = new CopyOnWriteArrayList<>();
        private final AtomicReference<ScanResult> verdict = new AtomicReference<>();
        private volatile RuntimeException failure;

        void willReturn(ScanResult result) {
            this.failure = null;
            this.verdict.set(result);
        }

        void willThrow(RuntimeException boom) {
            this.failure = boom;
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public ScanResult scanText(long tenantId, PublicId authorId, String text) {
            scannedTexts.add(text);
            if (failure != null) {
                throw failure;
            }
            return verdict.get();
        }
    }

    /** 装好机审桩与作者的世界；调用方再按用例编程桩的结论。 */
    private static ContentFixtures.World worldWithScan(ProgrammableScanPort scan) {
        ContentFixtures.World world = new ContentFixtures.World();
        world.service.setSecurityScanPort(scan);
        world.authors.registerIfAbsent(AUTHOR, "机审作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return world;
    }

    private static ContentFixtures.CommandFixture writer(String idempotencyValue) {
        return new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, idempotencyValue);
    }

    private static ContentOperationResult publishPost(ContentFixtures.World world, String idempotencyValue,
                                                      String body) {
        return world.service.publish(writer(idempotencyValue).context(),
                new ContentCommands.Publish(ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null,
                        List.of(), body, List.of(), Visibility.PUBLIC, false, null, null));
    }

    @Test
    @DisplayName("机审 PASS：自动发布，审核行证据 AUTO_MODEL、审核人是系统操作者，SLA 到期时刻清空")
    void machinePassAutoPublishesWithAutoModelEvidence() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.pass("label=20001"));
        ContentFixtures.World world = worldWithScan(scan);

        ContentOperationResult result = publishPost(world, "machine-pass", BODY);

        assertThat(result.status()).as("机审通过自动发布，不占人工队列").isEqualTo(ContentStatus.PUBLISHED);
        assertThat(result.requiresReview()).isFalse();
        assertThat(scan.scannedTexts).as("扫描确实发生过，文本为标题+正文拼文").hasSize(1);
        assertThat(scan.scannedTexts.get(0)).contains(BODY);

        ContentRecord record = world.contents.findRecordById(result.contentId()).orElseThrow();
        assertThat(record.status()).isEqualTo(ContentStatus.PUBLISHED);
        assertThat(record.publishedAt()).isNotNull();
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.PASS);
        assertThat(record.machineScannedAt()).isEqualTo(world.time.now());
        assertThat(record.machineReason()).isEqualTo("label=20001");
        // 机审通过的 APPROVED 审核行：AUTO_MODEL 证据 + 系统操作者，人不在环
        assertThat(record.review()).isNotNull();
        assertThat(record.review().approved()).isTrue();
        assertThat(record.review().evidenceType()).isEqualTo(ReviewRecord.EvidenceType.AUTO_MODEL);
        assertThat(record.review().reviewerId())
                .isEqualTo(ContentApplicationService.MACHINE_REVIEW_SYSTEM_ACTOR);
        assertThat(record.reviewDueAt()).as("出审核态后人工 SLA 到期时刻被清空").isNull();
        // 机审自动发布同样要触达作者（不是只有人工审核才发结论通知）
        assertThat(world.events.eventTypes()).contains(EventKind.CONTENT_REVIEWED.eventType());
    }

    @Test
    @DisplayName("P2-9：草稿提交审核补机审——PASS 自动发布、RISKY 留队列带机器标签")
    void submitForReviewScansAndAppliesMachineOutcome() {
        // PASS 场景：草稿保存不扫描（既有口径），提交审核时补扫描并按结论裁决
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.pass("label=20001"));
        ContentFixtures.World world = worldWithScan(scan);
        PublicId draftId = world.service.publish(writer("p29-draft").context(),
                new ContentCommands.Publish(ContentType.DRAFT, PublicId.parse(ContentFixtures.BOARD_ID), null,
                        List.of(), BODY, List.of(), Visibility.PUBLIC, false, null, null)).contentId();
        assertThat(scan.scannedTexts).as("草稿保存不扫描（既有口径不变）").isEmpty();

        ContentOperationResult result = world.service.submitForReview(writer("p29-submit").context(), draftId);
        assertThat(result.status()).as("机审 PASS 自动发布（与发布同口径）").isEqualTo(ContentStatus.PUBLISHED);
        assertThat(scan.scannedTexts).as("提交审核补扫描：最常用入口不再整体绕过自动化过滤层").hasSize(1);
        ContentRecord record = world.contents.findRecordById(draftId).orElseThrow();
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.PASS);

        // RISKY 场景：留人工队列 + 机器标签随行
        ProgrammableScanPort risky = new ProgrammableScanPort();
        risky.willReturn(ContentSecurityScanPort.ScanResult.risky("label=20002"));
        ContentFixtures.World world2 = worldWithScan(risky);
        PublicId draft2 = world2.service.publish(writer("p29-draft2").context(),
                new ContentCommands.Publish(ContentType.DRAFT, PublicId.parse(ContentFixtures.BOARD_ID), null,
                        List.of(), BODY, List.of(), Visibility.PUBLIC, false, null, null)).contentId();
        ContentOperationResult r2 = world2.service.submitForReview(writer("p29-submit2").context(), draft2);
        assertThat(r2.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        // DRAFT 类型的 requiresReview() 恒 false（resultOf 语义），队列归属以 status 为准
        assertThat(world2.contents.findRecordById(draft2).orElseThrow().machineDecision())
                .isEqualTo(MachineDecision.RISKY);
        assertThat(world2.contents.findRecordById(draft2).orElseThrow().review()).as("RISKY 无过审结论").isNull();
    }

    @Test
    @DisplayName("机审 RISKY：留在 UNDER_REVIEW 人工队列，机器不替人做决定")
    void machineRiskyHoldsForHumanReview() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.risky("label=20002"));
        ContentFixtures.World world = worldWithScan(scan);

        ContentOperationResult result = publishPost(world, "machine-risky", BODY);

        assertThat(result.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(result.requiresReview()).isTrue();
        ContentRecord record = world.contents.findRecordById(result.contentId()).orElseThrow();
        assertThat(record.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.RISKY);
        assertThat(record.machineReason()).isEqualTo("label=20002");
        assertThat(record.review()).as("人工未裁决，不得提前落审核行").isNull();
        assertThat(record.reviewDueAt())
                .as("进入人工队列即固化 now+SLA（固定时钟下精确相等）")
                .isEqualTo(world.time.now().plus(Content.REVIEW_SLA));
    }

    @Test
    @DisplayName("机审 ERROR（能力侧报错）：显式降级进人工队列并留下解释标签")
    void machineErrorHoldsForHumanReview() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.error("wechat-unbound"));
        ContentFixtures.World world = worldWithScan(scan);

        ContentOperationResult result = publishPost(world, "machine-error", BODY);

        assertThat(result.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        ContentRecord record = world.contents.findRecordById(result.contentId()).orElseThrow();
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.ERROR);
        assertThat(record.machineReason()).isEqualTo("wechat-unbound");
        assertThat(record.reviewDueAt()).isNotNull();
        assertThat(record.publishedAt()).as("ERROR 不放行").isNull();
    }

    @Test
    @DisplayName("扫描通道抛异常：发布主链路不炸，内容按 ERROR 落人工队列（scan-failed 兜底）")
    void scanFailureFallsBackToErrorReviewQueue() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willThrow(new IllegalStateException("微信网关 502"));
        ContentFixtures.World world = worldWithScan(scan);

        ContentOperationResult result = publishPost(world, "machine-boom", BODY);

        assertThat(result.status()).as("扫描故障不阻断发布主链路").isEqualTo(ContentStatus.UNDER_REVIEW);
        ContentRecord record = world.contents.findRecordById(result.contentId()).orElseThrow();
        assertThat(record.machineDecision()).as("绝不静默放行，故障必须显式记 ERROR")
                .isEqualTo(MachineDecision.ERROR);
        assertThat(record.machineReason()).isEqualTo("scan-failed");
        assertThat(record.reviewDueAt()).isNotNull();
        assertThat(record.publishedAt()).isNull();
    }

    @Test
    @DisplayName("定时帖 + 机审 PASS：过审持有——保持 UNDER_REVIEW、publish_at 固化，到点由调度翻 PUBLISHED")
    void scheduledPublishWithMachinePassHoldsUntilDue() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.pass("label=20001"));
        ContentFixtures.World world = worldWithScan(scan);
        Instant due = world.time.now().plusSeconds(3_600);

        PublicId contentId = world.service.publish(writer("machine-sched").context(),
                new ContentCommands.Publish(ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null,
                        List.of(), BODY, List.of(), Visibility.PUBLIC, false, null, due)).contentId();

        ContentRecord record = world.contents.findRecordById(contentId).orElseThrow();
        assertThat(record.status()).as("过审持有：到点前保持 UNDER_REVIEW（读路径天然不可见）")
                .isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.PASS);
        assertThat(record.review()).isNotNull();
        assertThat(record.review().approved()).isTrue();
        assertThat(record.review().evidenceType()).isEqualTo(ReviewRecord.EvidenceType.AUTO_MODEL);
        assertThat(record.publishAt()).as("生效发布时刻 = 作者声明的 scheduledAt").isEqualTo(due);
        assertThat(record.publishedAt()).isNull();

        // 未到点：调度扫描面为空，手动 apply 也干净跳过
        assertThat(world.service.dueScheduledPublishes(50)).isEmpty();
        assertThat(world.service.applyScheduledPublish(
                new ContentApplicationService.ScheduledPublishTask(contentId, ContentFixtures.SCHOOL_A, due),
                "trace-hold")).isEmpty();

        // 到点：调度扫描翻 PUBLISHED，机审事实保持 PASS
        world.time.set(due);
        var tasks = world.service.dueScheduledPublishes(50);
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).contentId()).isEqualTo(contentId);
        var applied = world.service.applyScheduledPublish(tasks.get(0), "trace-due");
        assertThat(applied).isPresent();
        assertThat(applied.get().status()).isEqualTo(ContentStatus.PUBLISHED);
        assertThat(world.contents.findRecordById(contentId).orElseThrow().machineDecision())
                .isEqualTo(MachineDecision.PASS);
        // "已发布"结论只在真正公开的时点发一次，不在过审持有时提前发
        assertThat(world.events.eventTypes()).contains(EventKind.CONTENT_REVIEWED.eventType());
    }

    @Test
    @DisplayName("已发布帖编辑正文：打回 UNDER_REVIEW 并重扫，RISKY 覆盖旧 PASS 结论（V69 补口）")
    void editWithBodyChangeRescansAndReentersReview() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.pass("label=20001"));
        ContentFixtures.World world = worldWithScan(scan);
        PublicId contentId = publishPost(world, "machine-edit", BODY).contentId();
        assertThat(world.contents.findRecordById(contentId).orElseThrow().status())
                .isEqualTo(ContentStatus.PUBLISHED);

        scan.willReturn(ContentSecurityScanPort.ScanResult.risky("label=20006"));
        ContentOperationResult result = world.service.edit(writer("machine-edit").context(), contentId,
                new ContentCommands.Edit("编辑后的新正文", null, null, null));

        assertThat(result.status()).as("正文变更必须打回人工审核").isEqualTo(ContentStatus.UNDER_REVIEW);
        ContentRecord record = world.contents.findRecordById(contentId).orElseThrow();
        assertThat(record.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(record.machineDecision()).as("旧结论对应旧正文，必须被重扫结论覆盖")
                .isEqualTo(MachineDecision.RISKY);
        assertThat(record.machineReason()).isEqualTo("label=20006");
        assertThat(record.review()).as("旧 AUTO_MODEL 审核行随打回清空").isNull();
        assertThat(record.reviewDueAt())
                .as("重新进入人工队列即固化新的 SLA 到期时刻")
                .isEqualTo(world.time.now().plus(Content.REVIEW_SLA));
        assertThat(scan.scannedTexts).hasSize(2);
        assertThat(scan.scannedTexts.get(1)).as("重扫的是编辑后的新正文").contains("编辑后的新正文");
    }

    @Test
    @DisplayName("转发附言机审 RISKY：转发同样进人工队列，扫描对象是附言文本")
    void repostNoteWithRiskyVerdictEntersHumanQueue() {
        ProgrammableScanPort scan = new ProgrammableScanPort();
        scan.willReturn(ContentSecurityScanPort.ScanResult.pass("label=20001"));
        ContentFixtures.World world = worldWithScan(scan);
        PublicId sourceId = publishPost(world, "machine-src", BODY).contentId();

        scan.willReturn(ContentSecurityScanPort.ScanResult.risky("label=20007"));
        ContentOperationResult result = world.service.repost(writer("machine-repost").context(),
                new ContentCommands.Repost(sourceId, "转发附言正文", PublicId.parse(ContentFixtures.BOARD_ID),
                        List.of(), List.of(), Visibility.PUBLIC, false));

        assertThat(result.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        ContentRecord record = world.contents.findRecordById(result.contentId()).orElseThrow();
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.RISKY);
        assertThat(record.reviewDueAt()).isNotNull();
        assertThat(record.publishedAt()).isNull();
        assertThat(scan.scannedTexts).hasSize(2);
        assertThat(scan.scannedTexts.get(1)).as("转发扫描的是附言而不是源正文").contains("转发附言正文");
    }
}

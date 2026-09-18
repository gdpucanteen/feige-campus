package com.feige.v2.platform.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 10 审核验收：机审决策队列、人工三态与状态迁移合法性。
 */
@DisplayName("审核队列：机审分流 + 人工可追溯")
class ModerationFlowTest {

    private static final Instant T0 = Instant.parse("2026-06-10T03:00:00Z");

    private final PublicId contentId = V2PlatformTestFakes.id();
    private final PublicId moderator = V2PlatformTestFakes.id();
    private final ActiveTenant schoolAdmin = new ActiveTenant(moderator, V2PlatformTestFakes.SCHOOL_A,
            V2PlatformTestFakes.SCHOOL_A, ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
    private final ActiveTenant platformAdmin = new ActiveTenant(moderator, V2PlatformTestFakes.SCHOOL_A,
            V2PlatformTestFakes.SCHOOL_A, ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of());
    private final ActiveTenant moderatorTenant = new ActiveTenant(moderator, V2PlatformTestFakes.SCHOOL_A,
            V2PlatformTestFakes.SCHOOL_A, ActorRole.MODERATOR, 1L, java.util.Set.of());

    private V2PlatformTestFakes.FakeModerationQueue queue;
    private V2PlatformTestFakes.FakeReports reports;
    private V2PlatformTestFakes.RecordingEvents events;
    private V2PlatformTestFakes.FakeAudit audit;
    private TimeProvider.MutableTimeProvider clock;
    private ModerationApplicationService service;

    @BeforeEach
    void setUp() {
        queue = new V2PlatformTestFakes.FakeModerationQueue();
        reports = new V2PlatformTestFakes.FakeReports();
        events = new V2PlatformTestFakes.RecordingEvents();
        audit = new V2PlatformTestFakes.FakeAudit();
        clock = TimeProvider.mutable(T0);
        service = new ModerationApplicationService(queue, reports, events, audit, clock);
    }

    private ModerationItem submit(ModerationItem.Machine machine) {
        return service.submitMachineDecision(V2PlatformTestFakes.SCHOOL_A, "CONTENT", contentId,
                "porn.v1", machine);
    }

    @Test
    @DisplayName("机审 PASS 自动结案且带可追溯时间；不进人工队列")
    void machinePassAutoCloses() {
        ModerationItem item = submit(ModerationItem.Machine.PASS);

        assertThat(item.closed()).isTrue();
        assertThat(item.decision()).isEqualTo(ModerationItem.Human.APPROVE);
        assertThat(item.reviewerId()).as("CLOSED 行必须可追溯，机审结案登记系统主体")
                .isEqualTo(ModerationItem.SYSTEM_REVIEWER);
        assertThat(item.decidedAt()).isEqualTo(T0);
        assertThat(service.openCount(schoolAdmin)).isZero();
        assertThat(queue.countOpen(V2PlatformTestFakes.SCHOOL_A)).isZero();
    }

    @Test
    @DisplayName("机审 REVIEW/BLOCK 进人工队列；同一目标重复送审不产生第二条")
    void machineReviewAndBlockQueueOnce() {
        ModerationItem first = submit(ModerationItem.Machine.REVIEW);
        ModerationItem again = submit(ModerationItem.Machine.BLOCK);

        assertThat(queue.rows).hasSize(1);
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(service.pendingQueue(schoolAdmin, null, null, 20).items()).hasSize(1);
        assertThat(service.openCount(schoolAdmin)).isEqualTo(1);
    }

    @Test
    @DisplayName("人工 APPROVE：记录审核人与时间并驱动内容状态事件")
    void approveRecordsReviewerAndPublishesEvent() {
        ModerationItem item = submit(ModerationItem.Machine.REVIEW);
        clock.advance(java.time.Duration.ofMinutes(3));

        ModerationItem decided = service.decide(schoolAdmin, item.id(), ModerationItem.Human.APPROVE,
                "复核无违规内容", ActorRole.SCHOOL_ADMIN, 7L);

        assertThat(decided.state()).isEqualTo(ModerationItem.STATE_CLOSED);
        assertThat(decided.reviewerId()).isEqualTo(moderator);
        assertThat(decided.decidedAt()).isEqualTo(T0.plus(java.time.Duration.ofMinutes(3)));
        var published = events.ofKind(EventKind.CONTENT_STATE_CHANGED);
        assertThat(published).hasSize(1);
        ModerationOutcome outcome = (ModerationOutcome) published.get(0).payload();
        assertThat(outcome.outcomeState()).isEqualTo(ModerationOutcome.STATE_PUBLISHED);
        assertThat(outcome.reviewerId()).isEqualTo(moderator.value());
        assertThat(outcome.policyVersion()).isEqualTo(7L);
        assertThat(audit.entries).hasSize(1);
        assertThat(audit.entries.get(0).action()).isEqualTo("MODERATION_APPROVE");
    }

    @Test
    @DisplayName("人工 REJECT：内容转 HIDDEN，CONTENT 目标同时投递索引删除事件")
    void rejectHidesContentAndDropsIndex() {
        ModerationItem item = submit(ModerationItem.Machine.REVIEW);
        reports.insert(com.feige.v2.platform.port.ContentReportRepository.Report.open(V2PlatformTestFakes.id(),
                V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.id(), "CONTENT", contentId, "SPAM", null, T0));

        ModerationItem decided = service.decide(schoolAdmin, item.id(), ModerationItem.Human.REJECT,
                "命中广告 spam 规则", ActorRole.SCHOOL_ADMIN, 7L);

        assertThat(decided.state()).isEqualTo(ModerationItem.STATE_CLOSED);
        var outcome = (ModerationOutcome) events.ofKind(EventKind.CONTENT_STATE_CHANGED).get(0).payload();
        assertThat(outcome.outcomeState()).isEqualTo(ModerationOutcome.STATE_HIDDEN);
        assertThat(events.countOf(EventKind.SEARCH_INDEX_DELETE)).isEqualTo(1);
        assertThat(reports.rows.values().iterator().next().state()).isEqualTo("UPHELD");
        assertThat(reports.rows.values().iterator().next().handlerId()).isEqualTo(moderator);
    }

    @Test
    @DisplayName("ESCALATE 不结案，且升级链只允许一层")
    void escalationKeepsItemOpenAndConverges() {
        ModerationItem item = submit(ModerationItem.Machine.REVIEW);
        ModerationItem escalated = service.decide(moderatorTenant, item.id(), ModerationItem.Human.ESCALATE,
                "涉及校史争议需校方定夺", ActorRole.MODERATOR, 7L);

        assertThat(escalated.open()).as("升级不终结条目").isTrue();
        assertThat(escalated.decision()).isEqualTo(ModerationItem.Human.ESCALATE);
        assertThat(escalated.reviewerId()).isEqualTo(moderator);
        assertThat(escalated.alreadyEscalated()).isTrue();
        assertThat(events.ofKind(EventKind.CONTENT_STATE_CHANGED)).isEmpty();

        assertThatThrownBy(() -> service.decide(moderatorTenant, item.id(), ModerationItem.Human.ESCALATE,
                "再往上踢一次试试", ActorRole.MODERATOR, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("状态迁移非法：重复决策、机审 PASS 条目、不存在条目")
    void illegalTransitionsRejected() {
        ModerationItem item = submit(ModerationItem.Machine.REVIEW);
        service.decide(schoolAdmin, item.id(), ModerationItem.Human.APPROVE, "合规内容通过审核",
                ActorRole.SCHOOL_ADMIN, 7L);

        assertThatThrownBy(() -> service.decide(schoolAdmin, item.id(), ModerationItem.Human.REJECT,
                "再来一次也不允许", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED);

        ModerationItem autoClosed = service.submitMachineDecision(V2PlatformTestFakes.SCHOOL_A, "CONTENT",
                V2PlatformTestFakes.id(), "porn.v1", ModerationItem.Machine.PASS);
        assertThatThrownBy(() -> service.decide(schoolAdmin, autoClosed.id(), ModerationItem.Human.REJECT,
                "机审已放行仍需复核", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("已结案");

        // 队列里出现的 PASS 条目（例如策略回滚遗留）不允许再被人工决策
        ModerationItem queuedPass = ModerationItem.queued(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_A,
                "CONTENT", V2PlatformTestFakes.id(), "porn.v1", ModerationItem.Machine.PASS, T0);
        queue.insert(queuedPass);
        assertThatThrownBy(() -> service.decide(schoolAdmin, queuedPass.id(), ModerationItem.Human.REJECT,
                "机审已放行仍需复核", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("机审 PASS");

        assertThatThrownBy(() -> service.decide(schoolAdmin, V2PlatformTestFakes.id(),
                ModerationItem.Human.APPROVE, "不存在的条目", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("权限与留痕：普通学生与无审核角色不可处置；缺理由被拒")
    void authorizationAndReasonRequired() {
        ModerationItem item = submit(ModerationItem.Machine.REVIEW);
        ActiveTenant student = new ActiveTenant(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.SCHOOL_A, ActorRole.STUDENT, 1L, java.util.Set.of());

        assertThatThrownBy(() -> service.decide(student, item.id(), ModerationItem.Human.APPROVE,
                "学生不该能审核", ActorRole.STUDENT, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> service.decide(schoolAdmin, item.id(), ModerationItem.Human.APPROVE,
                "x", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(queue.rows.get(item.id()).open()).isTrue();
    }

    @Test
    @DisplayName("机审 BLOCK 条目只有校级/平台管理员可放行；版主只能拒绝或升级")
    void machineBlockNeedsPrivilegedOverride() {
        ModerationItem item = submit(ModerationItem.Machine.BLOCK);

        assertThatThrownBy(() -> service.decide(moderatorTenant, item.id(), ModerationItem.Human.APPROVE,
                "版主没有放行权限", ActorRole.MODERATOR, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        ModerationItem released = service.decide(platformAdmin, item.id(), ModerationItem.Human.APPROVE,
                "平台管理员复核确认误判", ActorRole.PLATFORM_ADMIN, 7L);
        assertThat(released.decision()).isEqualTo(ModerationItem.Human.APPROVE);
    }

    @Test
    @DisplayName("并发处置同一条目：后提交者 CAS 失败")
    void concurrentDecisionLosesCas() {
        ModerationItem item = submit(ModerationItem.Machine.REVIEW);
        queue.failNextUpdate = true;

        assertThatThrownBy(() -> service.decide(schoolAdmin, item.id(), ModerationItem.Human.REJECT,
                "我还是想拒绝", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("跨校条目不可处置")
    void crossTenantItemRejected() {
        ModerationItem item = submit(ModerationItem.Machine.REVIEW);
        ActiveTenant other = new ActiveTenant(moderator, V2PlatformTestFakes.SCHOOL_B,
                V2PlatformTestFakes.SCHOOL_B, ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        assertThatThrownBy(() -> service.decide(other, item.id(), ModerationItem.Human.APPROVE,
                "别校管理员越权", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("CLOSED 条目必须自带审核人与时间（类型层约束）")
    void closedItemRequiresReviewerTrace() {
        assertThatThrownBy(() -> new ModerationItem(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_A,
                "CONTENT", contentId, "porn.v1", ModerationItem.Machine.REVIEW, null,
                ModerationItem.Human.APPROVE, null, null, ModerationItem.STATE_CLOSED, 0, T0, 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("审核人");
    }

    @Test
    @DisplayName("入参校验：缺租户/缺策略编码被拒")
    void validatesSubmission() {
        assertThatThrownBy(() -> service.submitMachineDecision(0L, "CONTENT", contentId, "porn.v1",
                ModerationItem.Machine.REVIEW))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.submitMachineDecision(V2PlatformTestFakes.SCHOOL_A, " ", contentId,
                "porn.v1", ModerationItem.Machine.REVIEW))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> service.submitMachineDecision(V2PlatformTestFakes.SCHOOL_A, "CONTENT", contentId,
                null, ModerationItem.Machine.REVIEW))
                .isInstanceOf(V2Exception.class);
        assertThat(List.of()).isEmpty();
    }
}

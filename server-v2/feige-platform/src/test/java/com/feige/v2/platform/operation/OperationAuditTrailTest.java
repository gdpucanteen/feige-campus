package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.AdSlotRepository;
import com.feige.v2.platform.port.AnnouncementRepository;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DomainEventPublisher;
import com.feige.v2.platform.port.FeedbackTicketRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 运营域六个动作的审计留痕形状（{@code OperationApplicationService} 此前没有任何审计用例）。
 *
 * <p>动作码收进 {@link AdminAuditService.SensitiveAction} 之后，编译器管住了"码是什么"；
 * 管不住的是"目标类型写没写对"——原先这里用 {@code action.split("_")[0]} 推导 targetType，
 * 于是 {@code AD_SLOT_ACTIVATE} 记成 "AD"、{@code FEEDBACK_HANDLE} 记成 "FEEDBACK"，
 * 而真实表名是 {@code ad_slot} 与 {@code feedback_ticket}。按 target_type 聚合的审计查询因此
 * 一直查不到广告位与反馈这两类动作，而没有任何一条测试发现过。这条用例就是让那个形状回不来。
 */
@DisplayName("运营域动作审计：动作码出自目录，target_type 是真实表名")
class OperationAuditTrailTest {

    private static final Instant T0 = Instant.parse("2026-09-21T02:00:00Z");
    private static final long SCHOOL = V2PlatformTestFakes.SCHOOL_A;

    private final PublicId announcementId = PublicId.random();
    private final PublicId slotId = PublicId.random();
    private final PublicId ticketId = PublicId.random();

    private Announcement announcementsValue;
    private AdSlot slotValue;
    private FeedbackTicket ticketValue;

    private AnnouncementRepository announcements;
    private AdSlotRepository adSlots;
    private FeedbackTicketRepository feedback;
    private V2PlatformTestFakes.FakeAudit audit;
    private OperationApplicationService service;
    private ActiveTenant admin;

    @BeforeEach
    void setUp() {
        admin = new ActiveTenant(PublicId.random(), SCHOOL, SCHOOL, ActorRole.SCHOOL_ADMIN, 1L,
                java.util.Set.of());
        announcementsValue = Announcement.draft(announcementId, SCHOOL, "期中周调整", "请同学们注意",
                admin.actorId(), T0);
        slotValue = AdSlot.draft(slotId, SCHOOL, "HOME_BANNER", null, null, T0, T0.plusSeconds(3600), null);
        ticketValue = FeedbackTicket.open(ticketId, SCHOOL, PublicId.random(), "BUG", "点击闪退", null, T0);

        announcements = mock(AnnouncementRepository.class);
        adSlots = mock(AdSlotRepository.class);
        feedback = mock(FeedbackTicketRepository.class);
        // 状态机要求"发布过才能撤回、激活过才能暂停"，所以替身必须像仓储一样把新状态留住
        when(announcements.findById(announcementId)).thenAnswer(call -> Optional.of(announcementsValue));
        when(announcements.update(any(Announcement.class), anyLong())).thenAnswer(call -> {
            announcementsValue = call.getArgument(0);
            return true;
        });
        when(adSlots.findById(slotId)).thenAnswer(call -> Optional.of(slotValue));
        when(adSlots.update(any(AdSlot.class), anyLong())).thenAnswer(call -> {
            slotValue = call.getArgument(0);
            return true;
        });
        when(feedback.findByIdInTenant(SCHOOL, ticketId)).thenAnswer(call -> Optional.of(ticketValue));
        when(feedback.update(any(FeedbackTicket.class), anyLong())).thenAnswer(call -> {
            ticketValue = call.getArgument(0);
            return true;
        });

        ContentAccessGateway access = mock(ContentAccessGateway.class);
        when(access.currentPolicyVersion(anyLong())).thenReturn(1L);
        audit = new V2PlatformTestFakes.FakeAudit();
        service = new OperationApplicationService(announcements, adSlots, feedback,
                access, audit, mock(DomainEventPublisher.class), TimeProvider.fixed(T0),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough(),
                mock(com.feige.v2.platform.port.NotificationFactGateway.class),
                mock(com.feige.v2.platform.port.FeedbackFollowUpRepository.class), (school, assignee) -> false);
    }

    @Test
    @DisplayName("六个动作各记一行：动作码回解得回目录，target_type 是真实表名而不是动作码前缀")
    void everyOperationActionRecordsOneRowWithRealTargetType() {
        service.publishAnnouncement(admin, announcementId, T0, T0.plusSeconds(86400));
        service.withdrawAnnouncement(admin, announcementId);
        service.activateAdSlot(admin, slotId);
        service.pauseAdSlot(admin, slotId);
        service.startHandlingFeedback(admin, ticketId);
        service.closeFeedback(admin, ticketId);

        assertThat(audit.entries).extracting(entry -> entry.action() + " -> " + entry.targetType())
                .containsExactly("ANNOUNCEMENT_PUBLISH -> announcement",
                        "ANNOUNCEMENT_WITHDRAW -> announcement",
                        "AD_SLOT_ACTIVATE -> ad_slot",
                        "AD_SLOT_PAUSE -> ad_slot",
                        "FEEDBACK_HANDLE -> feedback_ticket",
                        "FEEDBACK_CLOSE -> feedback_ticket");
        assertThat(audit.entries).allSatisfy(entry -> {
            assertThat(entry.tenantId()).isEqualTo(SCHOOL);
            assertThat(entry.actorId()).isEqualTo(admin.actorId());
            assertThat(AdminAuditService.SensitiveAction.valueOf(entry.action()))
                    .as("码必须回解得回目录：列值域与目录同源，valueOf 抛异常就是又造了游离码")
                    .isNotNull();
        });
    }

    @Test
    @DisplayName("私信证据锁定读取按可信租户收窄，服务层仍执行租户一致性校验")
    void lockFeedbackForEvidenceLinkUsesTrustedTenantAndRetainsTenantCheck() {
        when(feedback.findByIdForUpdate(SCHOOL, ticketId)).thenReturn(Optional.of(ticketValue));

        FeedbackTicket loaded = service.lockFeedbackForEvidenceLink(admin, ticketId).orElseThrow();

        assertThat(loaded.id()).isEqualTo(ticketId);
        verify(feedback).findByIdForUpdate(SCHOOL, ticketId);

        FeedbackTicket unexpectedCrossTenantTicket = FeedbackTicket.open(ticketId, SCHOOL + 1,
                ticketValue.accountId(), "BUG", "跨租户记录", null, T0);
        when(feedback.findByIdForUpdate(SCHOOL, ticketId)).thenReturn(Optional.of(unexpectedCrossTenantTicket));
        assertThatThrownBy(() -> service.lockFeedbackForEvidenceLink(admin, ticketId))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("运营动作不带审批引用：门槛是状态机（未发布的公告撤不掉），不是二次确认单")
    void operationRowCarriesNoApprovalRef() {
        service.publishAnnouncement(admin, announcementId, null, null);

        assertThat(audit.entries).singleElement().satisfies(entry -> {
            assertThat(entry.approvalRef()).isNull();
            assertThat(entry.beforeSummary()).isEqualTo(Announcement.DRAFT);
            assertThat(entry.afterSummary()).isEqualTo(Announcement.PUBLISHED);
        });
    }

    @Test
    @DisplayName("立即发布链路：过去的 expireAt 必须被拒——此前只在显式 publishAt 时比对，会发布出生而已过期的公告")
    void immediatePublishRejectsPastExpireAt() {
        assertThatThrownBy(() -> service.publishAnnouncement(admin, announcementId, null, T0.minusSeconds(60)))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED))
                .hasMessageContaining("过期时间必须晚于发布时间");
        assertThat(audit.entries).isEmpty();
    }

    @Test
    @DisplayName("V36 reply 落库：受理/结单携带的回复文本留在工单事实里，空白回复不产生假事实")
    void feedbackReplyIsPersistedOnTheTicket() {
        service.startHandlingFeedback(admin, ticketId, "已复现，排期修复");
        assertThat(ticketValue.reply()).as("V36 之前 reply 被丢弃，工单上没有这一格").isEqualTo("已复现，排期修复");
        assertThat(ticketValue.repliedAt()).isEqualTo(T0);
        assertThat(ticketValue.state()).isEqualTo(FeedbackTicket.HANDLING);

        service.closeFeedback(admin, ticketId, "已修复，请升级到新版本");
        assertThat(ticketValue.reply()).isEqualTo("已修复，请升级到新版本");
        assertThat(ticketValue.closedAt()).isEqualTo(T0);
        assertThat(ticketValue.outcome()).as("旧的三参结单按已解决处理，但仍落明确结论")
                .isEqualTo(FeedbackTicket.OUTCOME_RESOLVED);

        // 结单不写回复：保留受理阶段已写下的答复，而不是抹掉
        ticketValue = FeedbackTicket.open(ticketId, SCHOOL, PublicId.random(), "BUG", "再次闪退", null, T0);
        service.startHandlingFeedback(admin, ticketId, "先看日志");
        service.closeFeedback(admin, ticketId, "  ");
        assertThat(ticketValue.reply()).isEqualTo("先看日志");
        assertThat(ticketValue.repliedAt()).isEqualTo(T0);
        assertThat(ticketValue.outcome()).isEqualTo(FeedbackTicket.OUTCOME_RESOLVED);
    }

    @Test
    @DisplayName("V166 结单结论：驳回与解决是两种事实，审计 reason 带结论而不是同一个 CLOSED")
    void feedbackOutcomeDistinguishesResolvedAndRejected() {
        service.startHandlingFeedback(admin, ticketId, "已复现");
        service.closeFeedback(admin, ticketId, "不符合受理范围", FeedbackTicket.OUTCOME_REJECTED);

        assertThat(ticketValue.state()).isEqualTo(FeedbackTicket.CLOSED);
        assertThat(ticketValue.outcome()).isEqualTo(FeedbackTicket.OUTCOME_REJECTED);
        assertThat(ticketValue.reply()).isEqualTo("不符合受理范围");
        assertThat(audit.entries).last()
                .satisfies(entry -> assertThat(entry.reason()).contains(FeedbackTicket.OUTCOME_REJECTED));
    }

    @Test
    @DisplayName("OPEN 直接结单只推进一次版本，审计 before 仍是 OPEN")
    void openFeedbackCanBeClosedDirectly() {
        long version = ticketValue.version();
        service.closeFeedback(admin, ticketId, "重复提交，直接驳回", FeedbackTicket.OUTCOME_REJECTED);

        assertThat(ticketValue.state()).isEqualTo(FeedbackTicket.CLOSED);
        assertThat(ticketValue.version()).isEqualTo(version + 1);
        assertThat(ticketValue.outcome()).isEqualTo(FeedbackTicket.OUTCOME_REJECTED);
        assertThat(ticketValue.reply()).isEqualTo("重复提交，直接驳回");
        assertThat(audit.entries).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("FEEDBACK_CLOSE");
            assertThat(entry.beforeSummary()).isEqualTo(FeedbackTicket.OPEN);
            assertThat(entry.afterSummary()).isEqualTo(FeedbackTicket.CLOSED);
        });
    }

    @Test
    @DisplayName("V36 提交幂等：同键重放返回既有工单（insertIdempotent 的既有返回值），不新建第二条")
    void submitFeedbackReplaysExistingTicketOnSameIdempotencyKey() {
        FeedbackTicket existing = FeedbackTicket.open(ticketId, SCHOOL, admin.actorId(), "BUG", "第一次提交",
                null, T0);
        String scopedKey = admin.actorId() + ":feedback.submit:feedback-20260921-01";
        when(feedback.insertIdempotent(any(FeedbackTicket.class), any())).thenReturn(Optional.of(existing));

        FeedbackTicket replayed = service.submitFeedback(admin, "BUG", "第二次提交", scopedKey);

        assertThat(replayed.id()).as("同键重放必须返回首次那条，而不是新工单").isEqualTo(ticketId);
    }

    @Test
    @DisplayName("submitFeedback：工单归属与提交者都来自服务端上下文")
    void submitFeedbackScopesTicketToSignedTenantAndActor() {
        when(feedback.insertIdempotent(any(FeedbackTicket.class), any())).thenReturn(Optional.empty());

        FeedbackTicket submitted = service.submitFeedback(admin, "SUGGESTION", "希望增加夜间模式",
                admin.actorId() + ":feedback.submit:key-0002");

        assertThat(submitted.tenantId()).isEqualTo(SCHOOL);
        assertThat(submitted.accountId()).isEqualTo(admin.actorId());
        assertThat(submitted.kind()).isEqualTo("SUGGESTION");
        assertThat(submitted.state()).isEqualTo(FeedbackTicket.OPEN);
    }
}

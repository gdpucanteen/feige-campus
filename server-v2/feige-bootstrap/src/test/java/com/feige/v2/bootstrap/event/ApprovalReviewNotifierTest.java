package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.operation.ApprovalReminderPort.Reason;
import com.feige.v2.platform.operation.ApprovalRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 审批到达提醒的收件人与正文口径。
 *
 * <p>钉住五件容易被糊过去的事：
 * <ol>
 *   <li>收件人谓词必须与审批控制器的闸门<b>同一枚</b>（{@code canOperateMoney}）：催一个投不了票的
 *       版主来投票，比不催更糟；</li>
 *   <li>申请人与已投票的人都被排除（不得自审、不催刚投过票的人）；</li>
 *   <li>他校管理员与已撤销成员不进收件人（租户轴只认签名态那侧的事实）；</li>
 *   <li>提醒只落站内事实：{@code requestedChannels} 是空集，不申报一个本环境永远会 drop 的外部渠道；</li>
 *   <li>金额口径不臆造货币符号，非人民币不打 ¥；标题不超列宽。</li>
 * </ol>
 */
@DisplayName("审批复核提醒：收件人谓词、排除项与正文口径")
class ApprovalReviewNotifierTest {

    private static final long SCHOOL = 1001L;
    private static final Instant T0 = Instant.parse("2026-11-02T02:00:00Z");
    private static final PublicId REQUESTER = PublicId.random();
    private static final PublicId REVIEWER_A = PublicId.random();
    private static final PublicId TARGET = PublicId.random();

    private static TenantMembership member(PublicId accountId, long schoolId, ActorRole role,
                                           MembershipStatus status, boolean platformWide) {
        // 领域不变量：REVOKED 必须带撤销时间（TenantMembership 构造期就拦），夹具照它的形状造
        Instant revokedAt = status == MembershipStatus.REVOKED ? T0.plusSeconds(60) : null;
        return new TenantMembership(PublicId.random(), accountId, schoolId, role, status, 1L,
                platformWide, REQUESTER, T0, revokedAt, null, 1L);
    }

    private static ApprovalRequest pending(Long amountMinor, String currency, String reason) {
        return ApprovalRequest.request(PublicId.random(), SCHOOL, "FORCE_REFUND", "secondhand_order",
                TARGET, amountMinor, currency, reason, REQUESTER, ActorRole.SCHOOL_ADMIN.name(), T0);
    }

    private static NotificationApplicationService.NotificationCommand captureOne(
            NotificationApplicationService notifications) {
        ArgumentCaptor<NotificationApplicationService.NotificationCommand> captor =
                ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(notifications).notifyRecipient(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("提醒落在有资金操作资格的本校成员上：版主、他校财务、已撤销成员都不进收件人")
    void recipientsFollowTheSameRolePredicateAsTheApprovalGate() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        PublicId schoolAdmin = PublicId.random();
        PublicId financeOperator = PublicId.random();
        PublicId platformAdmin = PublicId.random();
        PublicId moderator = PublicId.random();
        PublicId revokedAdmin = PublicId.random();
        PublicId otherSchoolFinance = PublicId.random();
        when(memberships.listBySchool(SCHOOL, 50)).thenReturn(List.of(
                member(schoolAdmin, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false),
                member(financeOperator, SCHOOL, ActorRole.FINANCE_OPERATOR, MembershipStatus.ACTIVE, false),
                member(platformAdmin, 0L, ActorRole.PLATFORM_ADMIN, MembershipStatus.ACTIVE, true),
                member(moderator, SCHOOL, ActorRole.MODERATOR, MembershipStatus.ACTIVE, false),
                member(revokedAdmin, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.REVOKED, false),
                member(otherSchoolFinance, 2002L, ActorRole.FINANCE_OPERATOR, MembershipStatus.ACTIVE, false)));

        new ApprovalReviewNotifier(notifications, memberships)
                .notifyReviewers(pending(50_000L, "CNY", "买家投诉"), Reason.ARRIVAL, List.of());

        List<PublicId> notified = capturedRecipients(notifications);
        assertThat(notified).containsExactlyInAnyOrder(schoolAdmin, financeOperator, platformAdmin);
    }

    @Test
    @DisplayName("申请人与已投票的人都被排除：刚投完首票不该再被催一遍")
    void requesterAndPriorVotersAreExcluded() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        when(memberships.listBySchool(anyLong(), anyInt())).thenReturn(List.of(
                member(REQUESTER, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false),
                member(REVIEWER_A, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false),
                member(PublicId.random(), SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));

        ApprovalRequest dual = pending(150_000L, "CNY", "大额退款");
        ApprovalReviewNotifier notifier = new ApprovalReviewNotifier(notifications, memberships);
        notifier.notifyReviewers(dual, Reason.ARRIVAL, List.of());
        assertThat(capturedRecipients(notifications)).doesNotContain(REQUESTER).hasSize(2);

        // 首票之后：只剩还没表态的那两个人该被催
        PublicId reviewerC = PublicId.random();
        PublicId reviewerD = PublicId.random();
        ApprovalRequest afterFirstVote = dual.decide(ApprovalRequest.Decision.APPROVE, REVIEWER_A, T0);
        NotificationApplicationService round2 = mock(NotificationApplicationService.class);
        when(memberships.listBySchool(anyLong(), anyInt())).thenReturn(List.of(
                member(REQUESTER, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false),
                member(REVIEWER_A, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false),
                member(reviewerC, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false),
                member(reviewerD, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));
        new ApprovalReviewNotifier(round2, memberships)
                .notifyReviewers(afterFirstVote, Reason.SECOND_VOTE, List.of(REQUESTER, REVIEWER_A));
        assertThat(capturedRecipients(round2)).containsExactlyInAnyOrder(reviewerC, reviewerD);
    }

    @Test
    @DisplayName("命令形状：站内-only、kind 归 REMINDER、目标与幂等键指向审批单本身、route 不外露死链")
    void commandShapeIsInAppAndIdempotent() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        PublicId admin = PublicId.random();
        when(memberships.listBySchool(SCHOOL, 50)).thenReturn(List.of(
                member(admin, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));
        ApprovalRequest request = pending(100_000L, "CNY", "买家投诉商品破损");

        new ApprovalReviewNotifier(notifications, memberships)
                .notifyReviewers(request, Reason.ARRIVAL, List.of());

        NotificationApplicationService.NotificationCommand command = captureOne(notifications);
        assertThat(command.kind()).isEqualTo("REMINDER_APPROVAL");
        assertThat(command.action()).isEqualTo(ApprovalReviewNotifier.ACTION_ARRIVAL);
        assertThat(command.tenantId()).isEqualTo(SCHOOL);
        assertThat(command.recipientId()).isEqualTo(admin);
        assertThat(command.actorId()).isEqualTo(REQUESTER);
        assertThat(command.targetType()).isEqualTo("operation_approval");
        assertThat(command.targetId()).isEqualTo(request.id());
        // 站内-only：外部三渠道在本环境都是 fail-closed 拒绝桩，申报它们只会把降级噪音当成送达
        assertThat(command.requestedChannels()).isEmpty();
        // 审批中心在控制台，小程序没有对应页面 ⇒ route 留空，不写一条点不开的死链
        assertThat(command.route()).isNull();
        assertThat(command.sourceEventId()).isEqualTo("approval-review:" + request.id().value() + ":ARRIVAL");
        assertThat(command.title()).hasSizeLessThanOrEqualTo(120);
    }

    @Test
    @DisplayName("两种触发原因用不同 action ⇒ 同一收件人的\"到达\"与\"缺一票\"各留一条、互不覆盖")
    void reasonsDoNotCollideInDedupeKey() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        when(memberships.listBySchool(anyLong(), anyInt())).thenReturn(List.of(
                member(PublicId.random(), SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));
        ApprovalRequest request = pending(150_000L, "CNY", "大额退款");
        ApprovalReviewNotifier notifier = new ApprovalReviewNotifier(notifications, memberships);

        notifier.notifyReviewers(request, Reason.ARRIVAL, List.of());
        notifier.notifyReviewers(request.decide(ApprovalRequest.Decision.APPROVE, REVIEWER_A, T0),
                Reason.SECOND_VOTE, List.of(REVIEWER_A));

        ArgumentCaptor<NotificationApplicationService.NotificationCommand> captor =
                ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(notifications, times(2)).notifyRecipient(captor.capture());
        List<String> actions = captor.getAllValues().stream()
                .map(NotificationApplicationService.NotificationCommand::action).toList();
        assertThat(actions).containsExactly(ApprovalReviewNotifier.ACTION_ARRIVAL,
                ApprovalReviewNotifier.ACTION_SECOND_VOTE);
    }

    @Test
    @DisplayName("金额与币种如实入正文：人民币打 ¥，其它币种不打符号，未附金额不猜")
    void amountTextNeverInventsACurrencySymbol() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        when(memberships.listBySchool(anyLong(), anyInt())).thenReturn(List.of(
                member(PublicId.random(), SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));

        new ApprovalReviewNotifier(notifications, memberships)
                .notifyReviewers(pending(100_000L, "CNY", "退款 ¥ 口径"), Reason.ARRIVAL, List.of());
        assertThat(captureOne(notifications).body()).contains("¥1000").doesNotContain("100000 最小");

        NotificationApplicationService other = mock(NotificationApplicationService.class);
        when(memberships.listBySchool(anyLong(), anyInt())).thenReturn(List.of(
                member(PublicId.random(), SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));
        new ApprovalReviewNotifier(other, memberships)
                .notifyReviewers(pending(100_000L, "USD", "非人民币"), Reason.ARRIVAL, List.of());
        ArgumentCaptor<NotificationApplicationService.NotificationCommand> captor =
                ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(other).notifyRecipient(captor.capture());
        assertThat(captor.getValue().body()).doesNotContain("¥").contains("100000 USD");

        NotificationApplicationService none = mock(NotificationApplicationService.class);
        when(memberships.listBySchool(anyLong(), anyInt())).thenReturn(List.of(
                member(PublicId.random(), SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));
        new ApprovalReviewNotifier(none, memberships)
                .notifyReviewers(pending(null, null, "强制取消订单"), Reason.ARRIVAL, List.of());
        verify(none).notifyRecipient(org.mockito.ArgumentMatchers.argThat(
                command -> command.body().contains("未附金额") && !command.body().contains("¥")));
    }

    @Test
    @DisplayName("没有可提醒的人时一发都不发（也不谎称已提醒）；超大租户按 50 人截断")
    void emptyRecipientsSendNothingAndFanoutIsCapped() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        when(memberships.listBySchool(anyLong(), anyInt())).thenReturn(List.of(
                member(REQUESTER, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));
        new ApprovalReviewNotifier(notifications, memberships)
                .notifyReviewers(pending(50_000L, "CNY", "全校只剩申请人自己"), Reason.ARRIVAL, List.of());
        verify(notifications, never()).notifyRecipient(org.mockito.ArgumentMatchers.any());

        List<TenantMembership> many = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            many.add(member(PublicId.random(), SCHOOL, ActorRole.FINANCE_OPERATOR,
                    MembershipStatus.ACTIVE, false));
        }
        NotificationApplicationService capped = mock(NotificationApplicationService.class);
        when(memberships.listBySchool(SCHOOL, 50)).thenReturn(many);
        new ApprovalReviewNotifier(capped, memberships)
                .notifyReviewers(pending(50_000L, "CNY", "超大租户"), Reason.ARRIVAL, List.of());
        verify(capped, times(50)).notifyRecipient(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("逐收件人隔离：一个人写不进去不静默后面几个人（扇出不因单点失败中断）")
    void oneFailingRecipientDoesNotSilenceTheRest() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        PublicId third = PublicId.random();
        when(memberships.listBySchool(anyLong(), anyInt())).thenReturn(List.of(
                member(first, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false),
                member(second, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false),
                member(third, SCHOOL, ActorRole.SCHOOL_ADMIN, MembershipStatus.ACTIVE, false)));
        // 第二个人那发失败（真库里对应"这一行写不进去"），另外两个仍必须被尝试
        when(notifications.notifyRecipient(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    NotificationApplicationService.NotificationCommand command = invocation.getArgument(0);
                    if (command.recipientId().equals(second)) {
                        throw new IllegalStateException("这一行写不进去");
                    }
                    return null;
                });

        new ApprovalReviewNotifier(notifications, memberships)
                .notifyReviewers(pending(50_000L, "CNY", "小额一票"), Reason.ARRIVAL, List.of());

        assertThat(capturedRecipients(notifications)).containsExactly(first, second, third);
    }

    private static List<PublicId> capturedRecipients(NotificationApplicationService notifications) {
        ArgumentCaptor<NotificationApplicationService.NotificationCommand> captor =
                ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(notifications, org.mockito.Mockito.atLeastOnce()).notifyRecipient(captor.capture());
        return captor.getAllValues().stream()
                .map(NotificationApplicationService.NotificationCommand::recipientId).toList();
    }
}

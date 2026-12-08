package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ActionDecision;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.access.SchoolActionDenied;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.domain.DirectMessage;
import com.feige.v2.social.domain.DirectMessageStatus;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.ConversationRepository;
import com.feige.v2.social.port.DirectMessageRepository;
import com.feige.v2.social.port.DomainEventPublisher;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.SocialActorQueryPort;

/**
 * DM 按 ID 直读路径的<b>租户闸</b>（fullaudit-20261006 D-FA-020）：
 * {@code thread / unreadCount / markRead / markMessageRead / revoke} 此前只校验参与者，
 * 不校验会话租户——切校后的合法双校学生持新校令牌仍可读旧校会话（并撤回/置读），
 * 违反"所有租户敏感读写由可信身份上下文提供 scope"的铁律。
 * 参与者校验兜底了跨用户越权，但跨<b>租户</b>的本人历史会话必须以 403 TENANT_MISMATCH 封死。
 */
class DirectMessageApplicationServiceTenantGateTest {

    private static final Instant CREATED_AT = Instant.parse("2026-10-01T08:00:00Z");

    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final DirectMessageRepository messages = mock(DirectMessageRepository.class);
    private final UnitOfWork unitOfWork = mock(UnitOfWork.class);
    private final TimeProvider time = mock(TimeProvider.class);

    private DirectMessageApplicationService service;

    private PublicId conversationId;
    private PublicId messageId;
    private PublicId actorId;
    private DirectMessage message;

    @BeforeEach
    void wire() {
        service = new DirectMessageApplicationService(conversations, messages,
                mock(ContentAccessQueryPort.class), mock(ContentSummaryQueryPort.class),
                mock(RealtimeDeliveryPort.class), mock(SocialActorQueryPort.class),
                mock(NotificationApplicationService.class), mock(DomainEventPublisher.class),
                () -> new SocialOperationSettings(20, 10, 5, Duration.ofMinutes(2), Duration.ofDays(90), 50, 20),
                time, mock(ProfilePrivacyApplicationService.class), mock(UserBlockApplicationService.class),
                mock(UserRestrictApplicationService.class),
                mock(com.feige.v2.social.port.FollowRepository.class),
                mock(com.feige.v2.social.port.ConversationParticipantPrefRepository.class), unitOfWork);
        when(unitOfWork.inTransaction(any())).thenAnswer(invocation ->
                invocation.getArgument(0, java.util.function.Supplier.class).get());

        long oldSchoolTenant = 71L;
        conversationId = PublicId.random();
        messageId = PublicId.random();
        actorId = PublicId.random();
        PublicId peerId = PublicId.random();
        Conversation conversation = Conversation.open(conversationId, oldSchoolTenant, actorId, peerId, CREATED_AT);
        message = DirectMessage.send(messageId, conversationId, actorId, peerId,
                oldSchoolTenant, null, "hello", "tenant-gate-" + PublicId.random().value(), CREATED_AT);

        when(conversations.findById(conversationId)).thenReturn(Optional.of(conversation));
        when(messages.findById(messageId)).thenReturn(Optional.of(message));
        when(messages.pageOf(conversationId, null, null, 20)).thenReturn(new CursorPage<>(List.of(), null, false));
        when(messages.markConversationRead(any(), any(), any())).thenReturn(1);
        when(messages.unreadCount(any(), any(), any())).thenReturn(3L);
        when(time.now()).thenReturn(CREATED_AT);
    }

    /** 切校后的合法学生：账号还在这条旧会话里（参与者校验通过），但令牌租户已是新校。 */
    private SocialCommandContext ctxSwitchedToNewSchool() {
        return new SocialCommandContext(ActiveTenant.of(999L, actorId), VerificationStatus.VERIFIED,
                999L, IdempotencyKey.of("tenant-gate-key-0001"), 1L, "trace-tenant-gate");
    }

    private SocialCommandContext ctxSameTenant() {
        return new SocialCommandContext(ActiveTenant.of(71L, actorId), VerificationStatus.VERIFIED,
                71L, IdempotencyKey.of("tenant-gate-key-0002"), 1L, "trace-tenant-gate");
    }

    @Test
    @DisplayName("thread：切校令牌读旧校会话 → 403 TENANT_MISMATCH，不能凭参与者身份读旧校消息流")
    void threadRejectsCrossTenantConversation() {
        SocialCommandContext ctx = ctxSwitchedToNewSchool();

        assertThatThrownBy(() -> service.thread(ctx, conversationId, null, 20))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("与当前租户");
    }

    @Test
    @DisplayName("unreadCount：同上封死未读数出口")
    void unreadCountRejectsCrossTenantConversation() {
        assertThatThrownBy(() -> service.unreadCount(ctxSwitchedToNewSchool(), conversationId))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("与当前租户");
    }

    @Test
    @DisplayName("markRead：会话级置读同样过闸")
    void markReadRejectsCrossTenantConversation() {
        assertThatThrownBy(() -> service.markRead(ctxSwitchedToNewSchool(), conversationId))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("与当前租户");
    }

    @Test
    @DisplayName("markMessageRead：按消息 ID 进来的路径在会话上过闸")
    void markMessageReadRejectsCrossTenantConversation() {
        assertThatThrownBy(() -> service.markMessageRead(ctxSwitchedToNewSchool(), messageId))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("与当前租户");
    }

    @Test
    @DisplayName("revoke：撤回写路径同样过闸")
    void revokeRejectsCrossTenantConversation() {
        assertThatThrownBy(() -> service.revoke(ctxSwitchedToNewSchool(), messageId))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("与当前租户");
    }

    @Test
    @DisplayName("本校参与者不受影响：闸门只拦跨租户，不误伤正常读取")
    void sameTenantParticipantStillReads() {
        assertThat(service.unreadCount(ctxSameTenant(), conversationId)).isEqualTo(3L);
        assertThat(service.thread(ctxSameTenant(), conversationId, null, 20).items()).isEmpty();
    }

    @Test
    @DisplayName("举报具体私信先校验举报人仍可读该会话历史")
    void reportableMessageRequiresCurrentHistoryPermission() {
        var incoming = DirectMessage.send(messageId, conversationId, message.recipientId(), actorId,
                71L, null, "incoming", "incoming-reportable", CREATED_AT);
        when(messages.findById(messageId)).thenReturn(Optional.of(incoming));
        ActionDecisionPort decisions = mock(ActionDecisionPort.class);
        service.setActionDecisions(decisions);

        service.requireReportableMessage(ctxSameTenant().tenant(), messageId);

        verify(decisions).require(eq(ActiveTenant.of(71L, actorId)), eq(conversationId),
                eq(incoming.senderId()), eq(BusinessAction.DM_HISTORY_READ));
    }

    @Test
    @DisplayName("商品咨询举报在商品历史权限拒绝时失败")
    void reportableListingMessageHonoursListingHistoryPermission() {
        PublicId listingId = PublicId.random();
        Conversation listingConversation = Conversation.open(conversationId, 71L,
                message.recipientId(), actorId, CREATED_AT, false, listingId);
        var incoming = DirectMessage.send(messageId, conversationId, message.recipientId(), actorId,
                71L, null, "incoming", "incoming-listing-reportable", CREATED_AT);
        when(conversations.findById(conversationId)).thenReturn(Optional.of(listingConversation));
        when(messages.findById(messageId)).thenReturn(Optional.of(incoming));
        ActionDecision denied = new ActionDecision(BusinessAction.SECONDHAND_DM_HISTORY.name(),
                ActionDecision.Outcome.DENIED, BusinessAction.Baseline.ELIGIBLE, 2L);
        ActionDecisionPort decisions = mock(ActionDecisionPort.class);
        doThrow(new SchoolActionDenied(denied, VerificationStatus.VERIFIED,
                SchoolActionDenied.Recovery.SCHOOL_HELP)).when(decisions).require(eq(ActiveTenant.of(71L, actorId)),
                eq(conversationId), eq(incoming.senderId()), eq(BusinessAction.SECONDHAND_DM_HISTORY));
        service.setActionDecisions(decisions);

        assertThatThrownBy(() -> service.requireReportableMessage(ctxSameTenant().tenant(), messageId))
                .isInstanceOf(SchoolActionDenied.class);
    }

    @Test
    @DisplayName("自发消息、撤回消息与已销毁消息不能作为举报目标")
    void reportableMessageRejectsOutgoingRevokedAndDestroyedMessages() {
        var outgoing = DirectMessage.send(messageId, conversationId, actorId, message.recipientId(),
                71L, null, "outgoing", "outgoing-report-target", CREATED_AT);
        var revoked = DirectMessage.send(messageId, conversationId, message.recipientId(), actorId,
                71L, null, "revoked", "revoked-report-target", CREATED_AT);
        revoked.revoke(message.recipientId(), CREATED_AT, Duration.ofHours(1));
        var destroyed = DirectMessage.restore(messageId, conversationId, message.recipientId(), actorId,
                71L, null, null, null, "destroyed", DirectMessageStatus.SENT,
                "destroyed-report-target", CREATED_AT,
                null, null, null, 1L, true);
        when(messages.findById(messageId)).thenReturn(Optional.of(outgoing), Optional.of(revoked),
                Optional.of(destroyed));
        ActionDecisionPort decisions = mock(ActionDecisionPort.class);
        service.setActionDecisions(decisions);

        for (DirectMessage candidate : List.of(outgoing, revoked, destroyed)) {
            assertThatThrownBy(() -> service.requireReportableMessage(ctxSameTenant().tenant(), messageId))
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND);
        }
        org.mockito.Mockito.verifyNoInteractions(decisions);
    }

    @Test
    @DisplayName("跨校或非会话成员不能用举报接口探测消息是否存在")
    void reportableMessageConcealsCrossTenantAndNonParticipantTargets() {
        assertThatThrownBy(() -> service.requireReportableMessage(ctxSwitchedToNewSchool().tenant(), messageId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND);
        assertThatThrownBy(() -> service.requireReportableMessage(
                ActiveTenant.of(71L, PublicId.random()), messageId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("正文搜索在解密后的会话候选上做子串匹配并保持当前会话权限")
    void searchMatchesDecryptedConversationCandidates() {
        when(messages.searchCandidatesInConversation(conversationId, null, 100))
                .thenReturn(new CursorPage<>(List.of(message), null, false));

        var result = service.searchThread(ctxSameTenant(), conversationId, "ELL", null, 20);

        assertThat(result.items()).extracting(DirectMessageApplicationService.MessageView::messageId)
                .containsExactly(messageId);
        verify(messages).searchCandidatesInConversation(conversationId, null, 100);
    }

    @Test
    @DisplayName("达到结果上限时游标停在最后一个命中，下一页不会跳过同批剩余消息")
    void searchLimitReturnsContinuationCursorWithoutSkippingCandidates() {
        DirectMessage older = DirectMessage.send(PublicId.random(), conversationId, actorId,
                message.recipientId(), 71L, null, "unrelated", "search-older", CREATED_AT.minusSeconds(1));
        when(messages.searchCandidatesInConversation(conversationId, null, 100))
                .thenReturn(new CursorPage<>(List.of(message, older), older.id().value(), true));

        var result = service.searchThread(ctxSameTenant(), conversationId, "hello", null, 1);

        assertThat(result.items()).hasSize(1);
        assertThat(result.nextCursor()).isEqualTo(messageId.value());
        assertThat(result.hasMore()).isTrue();
    }

    @Test
    @DisplayName("搜索扫描预算耗尽且本页无命中时仍返回扫描游标，不伪报全历史无结果")
    void searchBudgetReturnsContinuationWhenNoMatchFoundYet() {
        List<DirectMessage> candidates = java.util.stream.IntStream.range(0, 100)
                .mapToObj(index -> DirectMessage.send(PublicId.random(), conversationId, actorId,
                        message.recipientId(), 71L, null, "unrelated body", "budget-" + index, CREATED_AT))
                .toList();
        when(messages.searchCandidatesInConversation(eq(conversationId), any(), eq(100)))
                .thenReturn(new CursorPage<>(candidates, "cursor-1", true),
                        new CursorPage<>(candidates, "cursor-2", true),
                        new CursorPage<>(candidates, "cursor-3", true),
                        new CursorPage<>(candidates, "cursor-4", true),
                        new CursorPage<>(candidates, "cursor-5", true));

        var result = service.searchThread(ctxSameTenant(), conversationId, "not-present", null, 20);

        assertThat(result.items()).isEmpty();
        assertThat(result.nextCursor()).isEqualTo(candidates.getLast().id().value());
        assertThat(result.hasMore()).isTrue();
        verify(messages, org.mockito.Mockito.times(5))
                .searchCandidatesInConversation(eq(conversationId), any(), eq(100));
    }

    @Test
    @DisplayName("扫描期间旧历史被销毁时保留已找到的命中并结束分页")
    void searchKeepsMatchesWhenNextCandidatePageDisappears() {
        when(messages.searchCandidatesInConversation(eq(conversationId), any(), eq(100)))
                .thenReturn(new CursorPage<>(List.of(message), messageId.value(), true),
                        CursorPage.empty());

        var result = service.searchThread(ctxSameTenant(), conversationId, "hello", null, 20);

        assertThat(result.items()).extracting(DirectMessageApplicationService.MessageView::messageId)
                .containsExactly(messageId);
        assertThat(result.hasMore()).isFalse();
        assertThat(result.nextCursor()).isNull();
    }

    @Test
    @DisplayName("sendIn：切校令牌拿旧校 conversationId 发送 → 403 TENANT_MISMATCH，且不产生消息")
    void sendInRejectsCrossTenantConversation() {
        // 旧行为（SEC-P1-3）：sendIn 只校验参与者，随后 send() 按 ctx.tenantId 重新 open，
        // 请求的 conversationId 与实际落点脱耦；现在写入前必须过与 markRead/revoke 同级的租户闸。
        assertThatThrownBy(() -> service.sendIn(ctxSwitchedToNewSchool(), conversationId,
                "cross-tenant-hi", null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("与当前租户");

        // 拒绝发生在任何消息写入之前：不产生消息、也不触发会话重建/写入。
        verify(messages, never()).insertIfNew(any());
        verify(conversations, never()).insert(any());
    }
}

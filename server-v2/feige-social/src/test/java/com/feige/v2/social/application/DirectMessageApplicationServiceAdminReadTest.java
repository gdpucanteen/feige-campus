package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.ConversationRepository;
import com.feige.v2.social.port.DirectMessageRepository;
import com.feige.v2.social.port.DomainEventPublisher;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.SocialActorQueryPort;

/**
 * 管理端按订单商品及参与对查会话，同时钉住租户与商品口径：
 * 管理端调用方没有 {@code SocialCommandContext}，租户只能从 {@code ActiveTenant} 带入，
 * 本方法必须把它原样传给 {@code findBetween} 的租户谓词，并携带订单商品 ID。
 * 查无回空 Optional：缺失不是错误，交付层据此回空 {@code messages} 而非 404。
 */
class DirectMessageApplicationServiceAdminReadTest {

    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final com.feige.v2.social.port.ConversationListingLinkPort listingLinks =
            mock(com.feige.v2.social.port.ConversationListingLinkPort.class);

    private DirectMessageApplicationService service;

    @BeforeEach
    void wire() {
        service = new DirectMessageApplicationService(conversations, mock(DirectMessageRepository.class),
                mock(ContentAccessQueryPort.class), mock(ContentSummaryQueryPort.class),
                mock(RealtimeDeliveryPort.class), mock(SocialActorQueryPort.class),
                mock(NotificationApplicationService.class), mock(DomainEventPublisher.class),
                () -> new SocialOperationSettings(20, 10, 5, Duration.ofMinutes(2), Duration.ofDays(90), 50, 20),
                mock(TimeProvider.class), mock(ProfilePrivacyApplicationService.class),
                mock(UserBlockApplicationService.class), mock(UserRestrictApplicationService.class),
                mock(com.feige.v2.social.port.FollowRepository.class),
                mock(com.feige.v2.social.port.ConversationParticipantPrefRepository.class), mock(UnitOfWork.class));
        service.setListingLinks(listingLinks);
    }

    @Test
    @DisplayName("findBetweenForAdmin：租户取调用方传入的可信租户，查得即回会话")
    void delegatesWithTrustedTenant() {
        long tenantId = 101L;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listing = PublicId.random();
        PublicId conversationId = PublicId.random();
        when(conversations.findBetween(buyer, seller, tenantId, listing))
                .thenReturn(Optional.of(Conversation.open(conversationId, tenantId, buyer, seller, NOW,
                        false, listing)));

        Optional<Conversation> found = service.findBetweenForAdmin(tenantId, buyer, seller, listing);

        assertThat(found).isPresent();
        assertThat(found.orElseThrow().id()).isEqualTo(conversationId);
        verify(conversations).findBetween(buyer, seller, tenantId, listing);
    }

    @Test
    @DisplayName("findBetweenForAdmin：双方从未开过会话回空 Optional，不抛 404")
    void missingConversationIsEmptyOptional() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listing = PublicId.random();
        when(conversations.findBetween(buyer, seller, 202L, listing)).thenReturn(Optional.empty());

        assertThat(service.findBetweenForAdmin(202L, buyer, seller, listing)).isEmpty();
    }

    @Test
    @DisplayName("订单取证只沿持久订单关联查找会话，不按参与者/商品猜测")
    void resolvesConversationOnlyFromPersistedOrderAssociation() {
        long tenantId = 203L;
        PublicId orderId = PublicId.random();
        PublicId conversationId = PublicId.random();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listing = PublicId.random();
        when(listingLinks.conversationIdForOrder(tenantId, orderId)).thenReturn(Optional.of(conversationId));
        when(conversations.findById(conversationId)).thenReturn(Optional.of(
                Conversation.open(conversationId, tenantId, buyer, seller, NOW, false, listing)));

        assertThat(service.findForOrderAdmin(tenantId, orderId)).get()
                .extracting(Conversation::id).isEqualTo(conversationId);
        verify(listingLinks).conversationIdForOrder(tenantId, orderId);
        verify(conversations).findById(conversationId);
    }

    @Test
    @DisplayName("订单无持久会话关联时不回退查找旧混合会话")
    void missingOrderAssociationDoesNotGuessConversation() {
        long tenantId = 204L;
        PublicId orderId = PublicId.random();
        when(listingLinks.conversationIdForOrder(tenantId, orderId)).thenReturn(Optional.empty());

        assertThat(service.findForOrderAdmin(tenantId, orderId)).isEmpty();
        verify(listingLinks).conversationIdForOrder(tenantId, orderId);
        verifyNoInteractions(conversations);
    }
}

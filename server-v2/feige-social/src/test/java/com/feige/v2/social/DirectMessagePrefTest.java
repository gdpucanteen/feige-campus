package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.access.ActionDecision;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.DirectMessageApplicationService.DmConversationView;
import com.feige.v2.social.application.DirectMessageApplicationService.ReadStateView;
import com.feige.v2.social.domain.ConversationListScope;

/**
 * V125 会话置顶 / 免打扰 / 已读回执详情的领域行为验收。
 *
 * <p>只覆盖三档新语义：
 * <ol>
 *   <li>pin/unpin 按参与者维度写偏好，列表视图带 pinned 标记；</li>
 *   <li>mute/unmute 按参与者维度写偏好，免打扰会话新消息不进未读总览红点；</li>
 *   <li>readState 聚合"我发的消息对方读了多少、读到哪条了"。</li>
 * </ol>
 * 既有 IM 行为（消息收发/红点/会话列表）由既有 145 个测试守住，这里不重复。
 */
class DirectMessagePrefTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = BusinessAction.class, names = {
            "DM_REQUEST_RECEIVE", "DM_REQUEST_ACCEPT", "DM_MESSAGE_SEND", "DM_MESSAGE_REPLY",
            "DM_MESSAGE_RECEIVE", "DM_MESSAGE_FORWARD", "DM_HISTORY_READ", "DM_HISTORY_SEARCH",
            "SECONDHAND_DM_OPEN", "SECONDHAND_DM_RECEIVE", "SECONDHAND_DM_SEND", "SECONDHAND_DM_HISTORY"})
    void configuredChatPolicyUsesActualConversationAndParticipant(BusinessAction restricted) {
        var world = worldWithPair();
        var sender = world.sender("send-policy-key");
        var receiver = world.receiver("read-policy-key");
        var listingId = PublicId.random();
        boolean listing = restricted.key.startsWith("secondhand.");
        if (listing) {
            var links = new java.util.HashMap<PublicId, PublicId>();
            world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
                public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
                public boolean bind(long school, PublicId conversation, PublicId id) {
                    return links.put(conversation, id) == null;
                }
                public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> ids) {
                    return java.util.Map.copyOf(links);
                }
            });
        }
        boolean opens = restricted == BusinessAction.DM_REQUEST_RECEIVE || restricted == BusinessAction.SECONDHAND_DM_OPEN;
        var listingConversation = listing && !opens
                ? world.messageService.openListingView(sender, receiver.actorId(), listingId) : null;
        com.feige.v2.social.application.DirectMessageApplicationService.SendReceipt seed = opens ? null : listing
                ? new com.feige.v2.social.application.DirectMessageApplicationService.SendReceipt(
                        world.messageService.sendIn(world.sender("seed-message"),
                                listingConversation.conversationId(), "seed", null).message().messageId(),
                        listingConversation.conversationId(), null, false)
                : world.messageService.send(world.sender("seed-message"), receiver.actorId(), "seed", null);
        int count = world.messages.size();
        boolean onReceiver = switch (restricted) {
            case DM_REQUEST_RECEIVE, DM_REQUEST_ACCEPT, DM_MESSAGE_RECEIVE, DM_HISTORY_READ, DM_HISTORY_SEARCH,
                    SECONDHAND_DM_RECEIVE, SECONDHAND_DM_HISTORY -> true;
            default -> false;
        };
        world.messageService.setActionDecisions(request -> {
            boolean deny = request.action() == restricted && restricted.wiring == BusinessAction.Wiring.CONFIGURABLE;
            if (deny) {
                assertThat(request.actor().actorId()).isEqualTo(onReceiver ? receiver.actorId() : sender.actorId());
                assertThat(request.actor().tenantId()).isEqualTo(sender.tenantId());
            }
            return new ActionDecision(request.action().key, deny ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE,
                    request.action().verified, 7);
        });
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> {
            switch (restricted) {
                case SECONDHAND_DM_OPEN -> world.messageService.openListingView(sender, receiver.actorId(), listingId);
                case DM_REQUEST_RECEIVE -> world.messageService.open(sender, receiver.actorId());
                case DM_REQUEST_ACCEPT -> world.messageService.acceptRequest(receiver, seed.conversationId());
                case DM_MESSAGE_REPLY -> world.messageService.send(sender, receiver.actorId(), "reply", null, seed.messageId());
                case DM_MESSAGE_FORWARD -> world.messageService.forward(sender, seed.messageId(), java.util.List.of(seed.conversationId()));
                case DM_HISTORY_READ, SECONDHAND_DM_HISTORY -> world.messageService.thread(receiver, seed.conversationId(), null, 20);
                case DM_HISTORY_SEARCH -> world.messageService.searchThread(receiver, seed.conversationId(), "seed", null, 20);
                case SECONDHAND_DM_SEND, SECONDHAND_DM_RECEIVE -> world.messageService.sendIn(
                        sender, listingConversation.conversationId(), "message", null);
                default -> world.messageService.send(sender, receiver.actorId(), "message", null);
            }
        }).isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class, failure -> {
            boolean hidesPeer = restricted == BusinessAction.DM_REQUEST_RECEIVE || restricted == BusinessAction.DM_MESSAGE_RECEIVE
                    || restricted == BusinessAction.SECONDHAND_DM_RECEIVE;
            assertThat(failure.errorCode()).isEqualTo(hidesPeer ? com.feige.v2.kernel.error.ErrorCode.CONTACT_UNAVAILABLE
                    : com.feige.v2.kernel.error.ErrorCode.SCHOOL_ACTION_DENIED);
        });
        assertThat(world.messages.size()).isEqualTo(count);
    }

    @Test
    void openingIsConfigurableForTheInitiatorAcrossExplicitOpenAndFirstSend() {
        var world = worldWithPair();
        var recipient = SocialFixtures.DM_RECEIVER;
        var sender = world.sender("open-policy");
        var action = com.feige.v2.contracts.access.BusinessAction.DM_OPEN;
        var denied = new java.util.concurrent.atomic.AtomicBoolean(true);
        world.messageService.setActionDecisions(request -> {
            boolean stop = request.action() == action && denied.get();
            if (stop) {
                assertThat(request.actor().actorId()).isEqualTo(sender.actorId());
                assertThat(action.wiring).isEqualTo(com.feige.v2.contracts.access.BusinessAction.Wiring.CONFIGURABLE);
            }
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    stop ? com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED
                            : com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                    request.action().verified, 1L);
        });
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.messageService.open(sender, recipient))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.messageService.send(
                        world.sender("first-under-restriction"), recipient, "first", null))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(world.messages.size()).isZero();
        denied.set(false);
        var opened = world.messageService.open(sender, recipient);
        denied.set(true);
        assertThat(world.messageService.send(world.sender("existing-conversation"), recipient, "existing", null)
                .conversationId()).isEqualTo(opened.id());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {20, 50})
    void inboxUsesConversationScopeWithoutLinkProjection(int count) {
        var world = worldWithPair();
        var ctx = world.sender("inbox-bindings");
        for (int i = 0; i < count; i++) {
            var id = PublicId.random();
            world.conversations.insert(com.feige.v2.social.domain.Conversation.open(
                    id, ctx.tenantId(), ctx.actorId(), PublicId.random(), java.time.Instant.EPOCH));
        }
        world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
            public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
            public boolean bind(long school, PublicId conversation, PublicId listing) { throw new AssertionError(); }
            public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> conversations) {
                throw new AssertionError("会话列表权限无需历史绑定投影");
            }
        });
        assertThat(world.messageService.conversationViews(ctx, ConversationListScope.INBOX, null, count, null).items())
                .hasSize(count);
    }

    @Test
    void existingRecipientCanStopNewMessagesWithoutDisclosingTheirSchoolStatus() {
        var world = worldWithPair();
        var recipient = SocialFixtures.DM_RECEIVER;
        var first = world.messageService.send(world.sender("initial-message"), recipient, "first", null);
        world.messageService.setActionDecisions(request -> {
            var denied = request.actor().actorId().equals(recipient)
                    && request.action() == com.feige.v2.contracts.access.BusinessAction.DM_MESSAGE_RECEIVE;
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    denied ? com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED
                            : com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                    request.action().verified, 7);
        });
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.messageService.send(
                        world.sender("new-message"), recipient, "next", null))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONTACT_UNAVAILABLE));
        assertThat(world.messages.size()).isEqualTo(1);
        assertThat(world.messageService.thread(world.receiver("read-history"), first.conversationId(), null, 20).items())
                .hasSize(1);
    }

    @Test
    void recipientCanRejectNewConsultationWhilePeerReadsExistingHistory() {
        var world = worldWithPair();
        var seller = world.sender("listing-history-seller");
        var buyer = world.receiver("listing-history-buyer");
        var links = new java.util.HashMap<PublicId, PublicId>();
        world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
            public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
            public boolean bind(long school, PublicId conversation, PublicId listing) {
                return links.put(conversation, listing) == null;
            }
            public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> ids) {
                return java.util.Map.copyOf(links);
            }
        });
        var conversation = world.messageService.openListingView(seller, buyer.actorId(), PublicId.random());
        world.messageService.sendIn(world.sender("listing-history-seed"), conversation.conversationId(), "已有咨询", null);
        world.messageService.setActionDecisions(request -> new ActionDecision(request.action().key,
                request.action() == BusinessAction.SECONDHAND_DM_RECEIVE
                        && request.actor().actorId().equals(buyer.actorId())
                        ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE,
                request.action().unverified, 9));

        assertThat(world.messageService.thread(seller, conversation.conversationId(), null, 20).items())
                .extracting(com.feige.v2.social.application.DirectMessageApplicationService.MessageView::body)
                .containsExactly("已有咨询");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.messageService.sendIn(
                        world.sender("listing-new-message"), conversation.conversationId(), "新的咨询", null))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        failure -> assertThat(failure.errorCode())
                                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONTACT_UNAVAILABLE));
        assertThat(world.messages.size()).isEqualTo(1);
    }

    private SocialFixtures.World worldWithPair() {
        SocialFixtures.World world = new SocialFixtures.World();
        PublicId receiver = SocialFixtures.DM_RECEIVER;
        world.actors.register(receiver, "收信人", SocialFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return world;
    }

    @Test
    void closedRecipientCannotBeBoundToListingEvenWhenAlreadyFollowingSender() {
        var world = worldWithPair();
        var sender = world.sender("listing-pair");
        var receiver = world.receiver("listing-recipient");
        world.follows.insertIfNew(com.feige.v2.social.domain.FollowFact.follow(PublicId.random(),
                receiver.actorId(), sender.actorId(), sender.tenantId(), world.time.now(), "test"));
        world.messageService.setListingLinks(org.mockito.Mockito.mock(com.feige.v2.social.port.ConversationListingLinkPort.class));
        world.messageService.setActionDecisions(request -> new ActionDecision(request.action().key,
                request.action() == BusinessAction.SECONDHAND_DM_RECEIVE && request.actor().actorId().equals(receiver.actorId())
                        ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE,
                request.action().unverified, 7));
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                world.messageService.openListingView(sender, receiver.actorId(), PublicId.random()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .satisfies(ex -> assertThat(((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                        .isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONTACT_UNAVAILABLE));
        assertThat(world.conversations.findBetween(sender.actorId(), receiver.actorId(), sender.tenantId())).isEmpty();
    }

    @Test
    void consultationAcceptReplyForwardAndSearchUseOnlyConsultationActions() {
        var world = worldWithPair();
        var sender = world.sender("listing-open");
        var recipient = world.receiver("listing-accept");
        var links = new java.util.HashMap<PublicId, PublicId>();
        world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
            public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
            public boolean bind(long school, PublicId conversation, PublicId listing) {
                return links.put(conversation, listing) == null;
            }
            public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> ids) {
                return java.util.Map.copyOf(links);
            }
        });
        world.messageService.setActionDecisions(request -> new ActionDecision(request.action().key,
                request.action().key.startsWith("dm.") ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE,
                request.action().verified, 3));
        var conversation = world.messageService.openListingView(sender, recipient.actorId(), PublicId.random());
        var first = world.messageService.sendIn(world.sender("listing-send"), conversation.conversationId(), "问价", null).message();
        world.messageService.acceptRequest(recipient, first.conversationId());
        world.messageService.sendIn(world.receiver("listing-reply"), conversation.conversationId(), "答复", null, first.messageId());
        world.messageService.forward(world.receiver("listing-fwd"), first.messageId(), java.util.List.of(first.conversationId()));
        assertThat(world.messageService.searchThread(recipient, first.conversationId(), "问价", null, 20).items()).isNotEmpty();
    }

    @Test
    void eachListingGetsItsOwnConversationAndForumChatStaysSeparate() {
        var world = worldWithPair();
        var seller = world.sender("listing-isolation-seller");
        var buyer = world.receiver("listing-isolation-buyer");
        var links = new java.util.HashMap<PublicId, PublicId>();
        world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
            public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
            public boolean bind(long school, PublicId conversation, PublicId listing) {
                links.put(conversation, listing);
                return true;
            }
            public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> ids) {
                return ids.stream().filter(links::containsKey)
                        .collect(java.util.stream.Collectors.toMap(id -> id, links::get));
            }
        });

        var first = world.messageService.openListingView(seller, buyer.actorId(), PublicId.random());
        var second = world.messageService.openListingView(seller, buyer.actorId(), PublicId.random());
        var forum = world.messageService.open(seller, buyer.actorId());

        assertThat(second.conversationId()).isNotEqualTo(first.conversationId());
        assertThat(forum.id()).isNotEqualTo(first.conversationId()).isNotEqualTo(second.conversationId());
        assertThat(links).hasSize(2).containsKeys(first.conversationId(), second.conversationId());
        world.messageService.sendIn(seller, first.conversationId(), "商品一", null);
        world.messageService.sendIn(world.sender("listing-two-send"), second.conversationId(), "商品二", null);
        world.messageService.send(world.sender("forum-send"), buyer.actorId(), "论坛", null);
        assertThat(world.messageService.thread(buyer, first.conversationId(), null, 20).items())
                .extracting(com.feige.v2.social.application.DirectMessageApplicationService.MessageView::body)
                .containsExactly("商品一");
        assertThat(world.messageService.thread(buyer, second.conversationId(), null, 20).items())
                .extracting(com.feige.v2.social.application.DirectMessageApplicationService.MessageView::body)
                .containsExactly("商品二");
        assertThat(world.messageService.thread(buyer, forum.id(), null, 20).items())
                .extracting(com.feige.v2.social.application.DirectMessageApplicationService.MessageView::body)
                .containsExactly("论坛");
    }

    @Test
    void listingScopePolicyDoesNotDependOnHistoricalLinkProjection() {
        var world = worldWithPair();
        var sender = world.sender("listing-scope-policy");
        var receiver = world.receiver("listing-scope-recipient");
        world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
            public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
            public boolean bind(long school, PublicId conversation, PublicId listing) { return true; }
            public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> ids) {
                return java.util.Map.of();
            }
        });
        var conversation = world.messageService.openListingView(sender, receiver.actorId(), PublicId.random());
        world.messageService.sendIn(world.sender("listing-scope-seed"), conversation.conversationId(), "既有咨询", null);
        assertThat(world.messageService.conversationViews(receiver, ConversationListScope.INBOX, null, 20, null)
                .items().getFirst().unreadCount()).isEqualTo(1);
        assertThat(world.messageService.detail(receiver, conversation.conversationId()).actions())
                .contains("readHistory");
        world.messageService.setActionDecisions(request -> new ActionDecision(request.action().key,
                request.action() == BusinessAction.SECONDHAND_DM_SEND
                        || request.action() == BusinessAction.SECONDHAND_DM_HISTORY
                        ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE,
                request.action().verified, 11));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.messageService.sendIn(
                        world.sender("listing-scope-message"), conversation.conversationId(), "咨询", null))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(world.messages.size()).isEqualTo(1);
        var view = world.messageService.conversationViews(receiver, ConversationListScope.INBOX, null, 20, null)
                .items().getFirst();
        assertThat(view.lastMessagePreview()).isNull();
        assertThat(view.unreadCount()).isZero();
        assertThat(view.historyRestriction()).isNotEmpty();
        assertThat(world.messageService.detail(receiver, conversation.conversationId()).actions())
                .doesNotContain("readHistory");
    }

    @Test
    void revokedListingHistoryCannotBeReadOrMarkedReadThroughCounters() {
        var world = worldWithPair();
        var sender = world.sender("listing-counter-sender");
        var receiver = world.receiver("listing-counter-receiver");
        world.messageService.setListingLinks(new com.feige.v2.social.port.ConversationListingLinkPort() {
            public boolean hasMultipleOrdersForConversation(long school, PublicId conversation) { return false; }
            public boolean bind(long school, PublicId conversation, PublicId listing) { return true; }
            public java.util.Map<PublicId, PublicId> listingIds(long school, java.util.List<PublicId> ids) {
                return java.util.Map.of();
            }
        });
        var conversation = world.messageService.openListingView(sender, receiver.actorId(), PublicId.random());
        var sent = world.messageService.sendIn(sender, conversation.conversationId(), "咨询", null);
        world.messageService.setActionDecisions(request -> new ActionDecision(request.action().key,
                request.action() == BusinessAction.SECONDHAND_DM_HISTORY
                        && request.actor().actorId().equals(receiver.actorId())
                        ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE,
                request.action().verified, 12));

        for (Runnable read : java.util.List.<Runnable>of(
                () -> world.messageService.unreadCount(receiver, conversation.conversationId()),
                () -> world.messageService.readState(receiver, conversation.conversationId()),
                () -> world.messageService.markRead(receiver, conversation.conversationId()),
                () -> world.messageService.markMessageRead(receiver, sent.message().messageId()))) {
            org.assertj.core.api.Assertions.assertThatThrownBy(read::run)
                    .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        }
        assertThat(world.messages.unreadCount(conversation.conversationId(), receiver.actorId(), null)).isEqualTo(1);
    }

    @Test
    void forumQuoteUsesTheCurrentReadersDetailRuleWithoutHidingTheChatText() {
        var world = worldWithPair();
        var post = PublicId.random();
        world.openContent(post, SocialFixtures.CONTENT_OWNER);
        world.contentSummaries.seed(post, "课程资料");
        var recipient = SocialFixtures.DM_RECEIVER;
        var sent = world.messageService.send(world.sender("quote-initial"), recipient, "参考资料", post);
        var denied = new java.util.concurrent.atomic.AtomicReference<PublicId>(recipient);
        world.messageService.setActionDecisions(request -> new ActionDecision(request.action().key,
                request.action() == BusinessAction.FORUM_DETAIL && request.actor().actorId().equals(denied.get())
                        ? ActionDecision.Outcome.DENIED : ActionDecision.Outcome.CONTINUE, request.action().verified, 2));
        var ctx = world.receiver("quote-read");
        var message = world.messageService.thread(ctx, sent.conversationId(), null, 20).items().getFirst();
        assertThat(message.body()).isEqualTo("参考资料");
        assertThat(message.quotedDenied()).isTrue();
        assertThat(message.quotedText()).isEqualTo(com.feige.v2.contracts.access.AccessDecision.MASKED_EXCERPT);
        assertThat(world.messageService.socketPayload(ctx, sent.messageId(), false)).doesNotContain("课程资料");
        var sender = world.sender("quote-denied");
        denied.set(sender.actorId());
        assertThat(world.messageService.thread(ctx, sent.conversationId(), null, 20).items().getFirst().quotedText())
                .isEqualTo("课程资料");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.messageService.send(sender, recipient, "参考资料", post))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(world.messages.size()).isOne();
    }

    @Test
    void historyRestrictionAlsoCoversPreviewSearchContextAndSocketBody() {
        var world = worldWithPair();
        var recipient = SocialFixtures.DM_RECEIVER;
        var sent = world.messageService.send(world.sender("history-initial"), recipient, "history body", null);
        world.messageService.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, request.action() == com.feige.v2.contracts.access.BusinessAction.DM_HISTORY_READ
                        ? com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED
                        : com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE, request.action().verified, 8));
        var ctx = world.receiver("history-read");
        var id = sent.conversationId();
        assertThat(world.messageService.detail(ctx, id).view().lastMessagePreview()).isNull();
        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable read : java.util.List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                () -> world.messageService.thread(ctx, id, null, 20),
                () -> world.messageService.searchThread(ctx, id, "body", null, 10),
                () -> world.messageService.context(ctx, id, sent.messageId(), 2, 2, null, null),
                () -> world.messageService.socketPayload(ctx, sent.messageId(), false))) {
            org.assertj.core.api.Assertions.assertThatThrownBy(read)
                    .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        }
    }

    @Test
    void pinAndUnpinArePerParticipant() {
        SocialFixtures.World world = worldWithPair();
        PublicId receiver = SocialFixtures.DM_RECEIVER;
        world.messageService.send(world.sender("v125-pin-send-001"), receiver, "hi", null);
        PublicId conversationId = world.conversations.firstConversationIdOf(SocialFixtures.DM_SENDER)
                .orElseThrow();

        DmConversationView pinned = world.messageService.pinConversation(world.sender("v125-pin-act-001"),
                conversationId);
        assertThat(pinned.pinned()).isTrue();

        DmConversationView receiverView = world.messageService.conversationViews(world.receiver("v125-pin-list-1"),
                ConversationListScope.INBOX, null, 20, null).items().get(0);
        assertThat(receiverView.pinned()).isFalse();

        DmConversationView unpinned = world.messageService.unpinConversation(world.sender("v125-pin-act-002"),
                conversationId);
        assertThat(unpinned.pinned()).isFalse();
    }

    @Test
    void muteKeepsConversationVisibleButDropsFromUnreadSummary() {
        SocialFixtures.World world = worldWithPair();
        PublicId receiver = SocialFixtures.DM_RECEIVER;
        world.messageService.send(world.sender("v125-mute-send-001"), receiver, "hi", null);
        PublicId conversationId = world.conversations.firstConversationIdOf(SocialFixtures.DM_SENDER)
                .orElseThrow();

        DmConversationView muted = world.messageService.muteConversation(world.receiver("v125-mute-act-001"),
                conversationId);
        assertThat(muted.muted()).isTrue();

        world.messageService.send(world.sender("v125-mute-send-002"), receiver, "second", null);
        // 两条消息接收方都没读（hi + second），会话行内未读仍是 2
        assertThat(world.messages.unreadCount(conversationId, receiver, null)).isEqualTo(2L);
        DmConversationView receiverView = world.messageService.conversationViews(world.receiver("v125-mute-list-1"),
                ConversationListScope.INBOX, null, 20, null).items().get(0);
        assertThat(receiverView.muted()).isTrue();
        // 免打扰会话不进未读总览红点
        assertThat(world.messageService.unreadSummary(world.receiver("v125-mute-sum-1")).totalUnread()).isZero();

        world.messageService.unmuteConversation(world.receiver("v125-mute-act-002"), conversationId);
        assertThat(world.messageService.unreadSummary(world.receiver("v125-mute-sum-2")).totalUnread())
                .isEqualTo(2L);
    }

    @Test
    void readStateAggregatesPeerReadOfMyMessages() {
        SocialFixtures.World world = worldWithPair();
        PublicId receiver = SocialFixtures.DM_RECEIVER;
        world.messageService.send(world.sender("v125-read-send-001"), receiver, "first", null);
        world.messageService.send(world.sender("v125-read-send-002"), receiver, "second", null);
        PublicId conversationId = world.conversations.firstConversationIdOf(SocialFixtures.DM_SENDER)
                .orElseThrow();

        ReadStateView before = world.messageService.readState(world.sender("v125-read-act-001"), conversationId);
        assertThat(before.readMessageCount()).isZero();
        assertThat(before.unreadByPeer()).isEqualTo(2L);
        assertThat(before.peerReadAt()).isNull();

        world.messageService.markRead(world.receiver("v125-read-act-002"), conversationId);

        ReadStateView after = world.messageService.readState(world.sender("v125-read-act-003"), conversationId);
        assertThat(after.readMessageCount()).isEqualTo(2L);
        assertThat(after.unreadByPeer()).isZero();
        assertThat(after.peerReadAt()).isNotNull();
    }
}

package com.feige.v2.web.rest.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.domain.ConversationListScope;
import com.feige.v2.social.application.DirectMessageApplicationService.DmConversationView;
import com.feige.v2.social.application.DirectMessageApplicationService.MessageView;
import com.feige.v2.social.application.DirectMessageApplicationService.ReadReceiptView;
import com.feige.v2.social.application.DirectMessageApplicationService.SentMessage;
import com.feige.v2.social.application.SocialCommandContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 私信托付面：每条路由 happy path + 未认证 401 + 一个错误/限额用例。
 *
 * <p>断言一律按<b>线上类型</b>写：标识符是 UUID 字符串（{@code V2ValueJsonModule}），租户类字段不存在，
 * 计数是 JSON number。契约的这几个对象都是 {@code additionalProperties: false}，所以缺席字段用
 * {@code doesNotExist()} 断言——多发一个键（尤其是收件人真实 ID）在这里就会被拦下。
 */
@DisplayName("私信用例的 REST 交付面")
class V2DirectMessageControllerTest {

    private static final String SEND_KEY = "dm-send-20260301-0001";

    private DirectMessageApplicationService messages;
    private com.feige.v2.commerce.application.SecondhandListingApplicationService secondhandListings;
    private com.feige.v2.social.port.ConversationListingLinkPort listingLinks;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        messages = mock(DirectMessageApplicationService.class);
        secondhandListings = mock(com.feige.v2.commerce.application.SecondhandListingApplicationService.class);
        listingLinks = mock(com.feige.v2.social.port.ConversationListingLinkPort.class);
        mvc = V2MessagingEndpointHarness.mvc(new V2DirectMessageController(messages, V2MessagingEndpointHarness.profiles(), secondhandListings, listingLinks));
    }

    private static DmConversationView conversation() {
        return new DmConversationView(V2MessagingEndpointHarness.CONVERSATION, V2MessagingEndpointHarness.PEER,
                "同学-0198ab12", "在吗？", V2MessagingEndpointHarness.T1, 3L, true, false, false, false,
                V2MessagingEndpointHarness.T0, null);
    }

    private static MessageView message(String body, boolean revoked, boolean card) {
        return new MessageView(V2MessagingEndpointHarness.MESSAGE, V2MessagingEndpointHarness.CONVERSATION,
                V2MessagingEndpointHarness.PEER, V2MessagingEndpointHarness.STUDENT, body, revoked,
                V2MessagingEndpointHarness.T1, revoked ? V2MessagingEndpointHarness.T1 : null,
                card ? V2MessagingEndpointHarness.CONTENT : null, card ? "讲得不错" : null, false);
    }

    // ------------------------------------------------------------------ 会话列表

    @Test
    @DisplayName("GET /dm/conversations：游标分页 + 契约字段；limit 原样下传（上限由私信域 clamp）")
    void listsConversations() throws Exception {
        when(messages.conversationViews(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(conversation()), "next-1", true));

        mvc.perform(get("/api/v2/dm/conversations").header("Authorization", "Bearer student-token")
                        .param("cursor", "first-1").param("limit", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2MessagingEndpointHarness.CONVERSATION.value()))
                .andExpect(jsonPath("$.items[0].peerUserId").value(V2MessagingEndpointHarness.PEER.value()))
                .andExpect(jsonPath("$.items[0].peerHandle").value("同学-0198ab12"))
                .andExpect(jsonPath("$.items[0].lastMessageAt").value(V2MessagingEndpointHarness.ISO_T1))
                .andExpect(jsonPath("$.items[0].unreadCount").value(3))
                .andExpect(jsonPath("$.items[0].createdAt").value(V2MessagingEndpointHarness.ISO_T0))
                .andExpect(jsonPath("$.nextCursor").value("next-1"))
                .andExpect(jsonPath("$.hasMore").value(true));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(messages).conversationViews(ctx.capture(), eq(ConversationListScope.INBOX), eq("first-1"), limit.capture(), eq(null));
        assertThat(limit.getValue()).isEqualTo(500);
        assertThat(ctx.getValue().tenantId()).isEqualTo(V2MessagingEndpointHarness.TENANT);
        assertThat(ctx.getValue().actorId()).isEqualTo(V2MessagingEndpointHarness.STUDENT);
        // 契约未为 GET 声明 Idempotency-Key，交付面现造一个只用于满足上下文结构的键
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
        assertThat(ctx.getValue().viewerAccess().policyVersion()).isEqualTo(3L);
    }

    @Test
    @DisplayName("GET /dm/unread-summary：跨会话未读总览（R-3，tabBar 红点事实源）；契约闭包字段")
    void rendersUnreadSummary() throws Exception {
        when(messages.unreadSummary(any()))
                .thenReturn(new DirectMessageApplicationService.UnreadSummaryView(7L, 2L, 3L));

        mvc.perform(get("/api/v2/dm/unread-summary").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUnread").value(7))
                .andExpect(jsonPath("$.pendingRequests").value(2));

        verify(messages).unreadSummary(any());
    }

    @Test
    @DisplayName("GET /dm/conversations：预览/拉黑/请求态取真实值；列表未携带 listingId 时该键缺席")
    void rendersFieldsTheDomainHolds() throws Exception {
        when(messages.conversationViews(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(conversation()), null, false));

        mvc.perform(get("/api/v2/dm/conversations").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].lastMessagePreview").value("在吗？"))
                .andExpect(jsonPath("$.items[0].blocked").value(true))
                .andExpect(jsonPath("$.items[0].pendingRequest").value(false))
                .andExpect(jsonPath("$.items[0].listingId").doesNotExist())
                .andExpect(jsonPath("$.items[0].tenantId").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    @DisplayName("旧共用会话有历史商品链接时只标记旧上下文，不伪装成当前商品会话")
    void marksLegacySharedConversationWithoutReturningCurrentListing() throws Exception {
        PublicId historicalListing = PublicId.random();
        when(messages.conversationViews(any(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(conversation()), null, false));
        when(listingLinks.listingIdsForConversations(V2MessagingEndpointHarness.TENANT,
                List.of(V2MessagingEndpointHarness.CONVERSATION)))
                .thenReturn(Map.of(V2MessagingEndpointHarness.CONVERSATION, List.of(historicalListing)));

        mvc.perform(get("/api/v2/dm/conversations").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].listingId").doesNotExist())
                .andExpect(jsonPath("$.items[0].legacyMixedContext").value(true));
    }

    @Test
    @DisplayName("GET /dm/conversations/{id}：旧混合会话详情标记历史上下文且不返回历史商品 ID")
    void marksLegacySharedConversationDetailWithoutReturningHistoricalListing() throws Exception {
        PublicId historicalListing = PublicId.random();
        when(messages.detail(any(), eq(V2MessagingEndpointHarness.CONVERSATION)))
                .thenReturn(new DirectMessageApplicationService.ConversationDetail(
                        conversation(), "NONE", null, List.of("block", "restrict"), false, false));
        when(listingLinks.listingIds(V2MessagingEndpointHarness.TENANT,
                List.of(V2MessagingEndpointHarness.CONVERSATION))).thenReturn(Map.of());
        when(listingLinks.listingIdsForConversations(V2MessagingEndpointHarness.TENANT,
                List.of(V2MessagingEndpointHarness.CONVERSATION)))
                .thenReturn(Map.of(V2MessagingEndpointHarness.CONVERSATION, List.of(historicalListing)));

        mvc.perform(get("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2MessagingEndpointHarness.CONVERSATION.value()))
                .andExpect(jsonPath("$.listingId").doesNotExist())
                .andExpect(jsonPath("$.legacyMixedContext").value(true));
    }

    @Test
    @DisplayName("POST /dm/conversations：201 + 会话视图，幂等键取请求头")
    void opensConversation() throws Exception {
        when(messages.openView(any(), eq(V2MessagingEndpointHarness.PEER))).thenReturn(conversation());

        mvc.perform(post("/api/v2/dm/conversations").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"peerUserId\":\"" + V2MessagingEndpointHarness.PEER.value()
                                + "\",\"source\":\"PROFILE\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(V2MessagingEndpointHarness.CONVERSATION.value()))
                .andExpect(jsonPath("$.peerUserId").value(V2MessagingEndpointHarness.PEER.value()));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(messages).openView(ctx.capture(), eq(V2MessagingEndpointHarness.PEER));
        assertThat(ctx.getValue().idempotencyKey().value()).isEqualTo(SEND_KEY);
    }

    @Test
    @DisplayName("POST /dm/conversations 缺 Idempotency-Key → 400：契约声明该头必填")
    void openConversationRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/dm/conversations").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"peerUserId\":\"" + V2MessagingEndpointHarness.PEER.value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(messages);
    }

    @Test
    @DisplayName("订单联系入口缺商品范围时拒绝开普通论坛会话")
    void orderSourceWithoutListingCannotOpenForumConversation() throws Exception {
        mvc.perform(post("/api/v2/dm/conversations").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"peerUserId\":\"" + V2MessagingEndpointHarness.PEER.value()
                                + "\",\"source\":\"ORDER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(messages);
    }

    @Test
    @DisplayName("商品咨询入口缺商品范围时拒绝开普通论坛会话")
    void listingSourceWithoutListingCannotOpenForumConversation() throws Exception {
        mvc.perform(post("/api/v2/dm/conversations").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"peerUserId\":\"" + V2MessagingEndpointHarness.PEER.value()
                                + "\",\"source\":\"LISTING\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(messages);
    }

    @Test
    @DisplayName("订单联系入口带商品范围时按商品准入并开启商品会话")
    void orderSourceWithListingOpensProductConversation() throws Exception {
        PublicId listingId = PublicId.random();
        when(messages.openListingView(any(), eq(V2MessagingEndpointHarness.PEER), eq(listingId)))
                .thenReturn(conversation());

        mvc.perform(post("/api/v2/dm/conversations").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"peerUserId\":\"" + V2MessagingEndpointHarness.PEER.value()
                                + "\",\"source\":\"ORDER\",\"listingId\":\"" + listingId.value() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.listingId").value(listingId.value()));
        verify(secondhandListings).requireConversationParty(any(), eq(listingId), eq(V2MessagingEndpointHarness.PEER));
        verify(messages).openListingView(any(), eq(V2MessagingEndpointHarness.PEER), eq(listingId));
    }

    // ------------------------------------------------------------------ 消息

    @Test
    @DisplayName("GET /dm/conversations/{id}/messages：kind 由领域事实反推，收件人真实 ID 不出现在线上")
    void listsThread() throws Exception {
        when(messages.thread(any(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(message("周三图书馆见", false, false)), null, false));

        mvc.perform(get("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                        + "/messages").header("Authorization", "Bearer student-token").param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2MessagingEndpointHarness.MESSAGE.value()))
                .andExpect(jsonPath("$.items[0].conversationId")
                        .value(V2MessagingEndpointHarness.CONVERSATION.value()))
                .andExpect(jsonPath("$.items[0].kind").value("TEXT"))
                .andExpect(jsonPath("$.items[0].body").value("周三图书馆见"))
                .andExpect(jsonPath("$.items[0].senderUserId").value(V2MessagingEndpointHarness.PEER.value()))
                .andExpect(jsonPath("$.items[0].recalled").value(false))
                .andExpect(jsonPath("$.items[0].sentAt").value(V2MessagingEndpointHarness.ISO_T1))
                .andExpect(jsonPath("$.items[0].recipientId").doesNotExist())
                .andExpect(jsonPath("$.items[0].readAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].clientMessageId").doesNotExist());
    }

    @Test
    @DisplayName("GET /dm/conversations/{id}/messages：路径 ID 非 UUIDv7 → 404（该路由未声明 400）")
    void malformedConversationIdIsNotFound() throws Exception {
        mvc.perform(get("/api/v2/dm/conversations/not-a-uuid/messages")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        verifyNoInteractions(messages);
    }

    @Test
    @DisplayName("POST /dm/conversations/{id}/messages：201 + 卡片消息按 CARD 出线上，quotedContentId 下传")
    void sendsCardMessage() throws Exception {
        when(messages.sendIn(any(), any(), any(), any(), any(), any()))
                .thenReturn(new SentMessage(V2MessagingEndpointHarness.CONVERSATION, message("看这条", false, true),
                        false));

        mvc.perform(post("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                        + "/messages").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"clientMessageId\":\"" + V2MessagingEndpointHarness.MESSAGE.value()
                                + "\",\"kind\":\"CARD\",\"body\":\"看这条\",\"cardType\":\"CONTENT\",\"cardId\":\""
                                + V2MessagingEndpointHarness.CONTENT.value() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("CARD"))
                .andExpect(jsonPath("$.id").value(V2MessagingEndpointHarness.MESSAGE.value()));

        verify(messages).sendIn(any(), eq(V2MessagingEndpointHarness.CONVERSATION), eq("看这条"),
                eq(V2MessagingEndpointHarness.CONTENT), eq(null), eq(null));
    }

    @Test
    @DisplayName("POST 私信消息带订单范围时透传订单 ID 作为消息归属事实")
    void sendsMessageWithOrderScope() throws Exception {
        PublicId orderId = PublicId.random();
        when(messages.sendIn(any(), any(), any(), any(), any(), any()))
                .thenReturn(new SentMessage(V2MessagingEndpointHarness.CONVERSATION,
                        message("这笔订单在哪里交接？", false, false), false));

        mvc.perform(post("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                        + "/messages").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"clientMessageId\":\"" + V2MessagingEndpointHarness.MESSAGE.value()
                                + "\",\"kind\":\"TEXT\",\"body\":\"这笔订单在哪里交接？\",\"orderId\":\""
                                + orderId.value() + "\"}"))
                .andExpect(status().isCreated());
        verify(messages).sendIn(any(), eq(V2MessagingEndpointHarness.CONVERSATION),
                eq("这笔订单在哪里交接？"), eq(null), eq(null), eq(orderId));
    }

    @Test
    @DisplayName("POST /dm/conversations/{id}/messages：replyToMessageId 下传，响应回链")
    void sendsQuoteReply() throws Exception {
        PublicId replyTo = PublicId.random();
        com.feige.v2.social.application.DirectMessageApplicationService.MessageView view =
                new com.feige.v2.social.application.DirectMessageApplicationService.MessageView(
                        V2MessagingEndpointHarness.MESSAGE, V2MessagingEndpointHarness.CONVERSATION,
                        V2MessagingEndpointHarness.PEER, V2MessagingEndpointHarness.STUDENT, "回复你", false,
                        V2MessagingEndpointHarness.T1, null, null, null, false, null, "READ", null, replyTo);
        when(messages.sendIn(any(), any(), any(), any(), any(), any()))
                .thenReturn(new SentMessage(V2MessagingEndpointHarness.CONVERSATION, view, false));

        mvc.perform(post("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                        + "/messages").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"clientMessageId\":\"" + V2MessagingEndpointHarness.MESSAGE.value()
                                + "\",\"kind\":\"TEXT\",\"body\":\"回复你\",\"replyToMessageId\":\""
                                + replyTo.value() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.replyToMessageId").value(replyTo.value()));

        verify(messages).sendIn(any(), eq(V2MessagingEndpointHarness.CONVERSATION), eq("回复你"), eq(null),
                eq(replyTo), eq(null));
    }

    @Test
    @DisplayName("historical secondhand conversation remains writable after listing is unavailable")
    void sendsInHistoricalSecondhandConversationAfterListingIsUnavailable() throws Exception {
        PublicId listingId = PublicId.random();
        when(listingLinks.listingIdsForConversations(V2MessagingEndpointHarness.TENANT, List.of(V2MessagingEndpointHarness.CONVERSATION)))
                .thenReturn(Map.of(V2MessagingEndpointHarness.CONVERSATION, List.of(listingId)));
        when(messages.peerIdForConversation(any(), eq(V2MessagingEndpointHarness.CONVERSATION)))
                .thenReturn(V2MessagingEndpointHarness.PEER);
        when(secondhandListings.detail(any(), eq(listingId)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("listing unavailable"));
        when(messages.sendIn(any(), eq(V2MessagingEndpointHarness.CONVERSATION), eq("still available"), eq(null),
                eq(null), eq(null))).thenReturn(new SentMessage(V2MessagingEndpointHarness.CONVERSATION,
                        message("still available", false, false), false));

        mvc.perform(post("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                        + "/messages").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"clientMessageId\":\"" + V2MessagingEndpointHarness.MESSAGE.value()
                                + "\",\"kind\":\"TEXT\",\"body\":\"still available\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.body").value("still available"));

        verify(messages).sendIn(any(), eq(V2MessagingEndpointHarness.CONVERSATION), eq("still available"), eq(null),
                eq(null), eq(null));
    }

    @Test
    @DisplayName("POST /dm/conversations/{id}/messages：IMAGE/AUDIO 无媒体列可落 → 503，不假装收下")
    void refusesMediaMessagesWithoutCapability() throws Exception {
        mvc.perform(post("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                        + "/messages").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"clientMessageId\":\"" + V2MessagingEndpointHarness.MESSAGE.value()
                                + "\",\"kind\":\"IMAGE\",\"body\":\"[图片]\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(messages);
    }

    @Test
    @DisplayName("POST /dm/conversations/{id}/messages：请求体多带字段 → 400（fail-on-unknown-properties）")
    void rejectsUnknownRequestProperty() throws Exception {
        mvc.perform(post("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                        + "/messages").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"clientMessageId\":\"" + V2MessagingEndpointHarness.MESSAGE.value()
                                + "\",\"kind\":\"TEXT\",\"body\":\"hi\",\"recipientId\":\""
                                + V2MessagingEndpointHarness.PEER.value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(messages);
    }

    @Test
    @DisplayName("POST /dm/conversations/{id}/messages：域内参与者判定抛 403，交付面原样透出")
    void surfacesDomainDenial() throws Exception {
        when(messages.sendIn(any(), any(), any(), any(), any(), any()))
                .thenThrow(ErrorCode.ACCESS_DENIED.of("不是该会话参与者"));

        mvc.perform(post("/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                        + "/messages").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", SEND_KEY).contentType("application/json")
                        .content("{\"clientMessageId\":\"" + V2MessagingEndpointHarness.MESSAGE.value()
                                + "\",\"kind\":\"TEXT\",\"body\":\"hi\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    // ------------------------------------------------------------------ 撤回 / 已读

    @Test
    @DisplayName("POST /dm/messages/{id}/recall：200 + 撤回后的占位正文（正文事实仍由域内保留）")
    void recallsMessage() throws Exception {
        when(messages.revokeView(any(), eq(V2MessagingEndpointHarness.MESSAGE)))
                .thenReturn(message("[消息已撤回]", true, false));

        mvc.perform(post("/api/v2/dm/messages/" + V2MessagingEndpointHarness.MESSAGE.value() + "/recall")
                        .header("Authorization", "Bearer student-token").header("Idempotency-Key", SEND_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2MessagingEndpointHarness.MESSAGE.value()))
                .andExpect(jsonPath("$.recalled").value(true))
                .andExpect(jsonPath("$.body").value("[消息已撤回]"))
                .andExpect(jsonPath("$.kind").value("TEXT"));
    }

    @Test
    @DisplayName("POST /dm/messages/{id}/recall：超过 2 分钟窗口时透出领域错误，交付面不预先判时间")
    void surfacesRecallWindowError() throws Exception {
        when(messages.revokeView(any(), any())).thenThrow(ErrorCode.VALIDATION_FAILED.of("已超过可撤回时间窗口"));

        mvc.perform(post("/api/v2/dm/messages/" + V2MessagingEndpointHarness.MESSAGE.value() + "/recall")
                        .header("Authorization", "Bearer student-token").header("Idempotency-Key", SEND_KEY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("已超过可撤回时间窗口"));
    }

    @Test
    @DisplayName("PUT /dm/messages/{id}/read：200 + DmReadReceipt 四字段")
    void marksMessageRead() throws Exception {
        when(messages.markMessageRead(any(), eq(V2MessagingEndpointHarness.MESSAGE)))
                .thenReturn(new ReadReceiptView(V2MessagingEndpointHarness.MESSAGE,
                        V2MessagingEndpointHarness.CONVERSATION, V2MessagingEndpointHarness.T1, 0L));

        mvc.perform(put("/api/v2/dm/messages/" + V2MessagingEndpointHarness.MESSAGE.value() + "/read")
                        .header("Authorization", "Bearer student-token").header("Idempotency-Key", SEND_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value(V2MessagingEndpointHarness.MESSAGE.value()))
                .andExpect(jsonPath("$.conversationId").value(V2MessagingEndpointHarness.CONVERSATION.value()))
                .andExpect(jsonPath("$.readAt").value(V2MessagingEndpointHarness.ISO_T1))
                .andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    @DisplayName("PUT /dm/messages/{id}/read 缺 Idempotency-Key → 400")
    void markReadRequiresIdempotencyKey() throws Exception {
        mvc.perform(put("/api/v2/dm/messages/" + V2MessagingEndpointHarness.MESSAGE.value() + "/read")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(messages);
    }

    // ------------------------------------------------------------------ 认证

    @Test
    @DisplayName("六条路由全部要求登录：无令牌 401 TENANT_CONTEXT_MISSING，不触达私信域")
    void allRoutesRequireAuthentication() throws Exception {
        String conversationPath = "/api/v2/dm/conversations/" + V2MessagingEndpointHarness.CONVERSATION.value()
                + "/messages";
        String recallPath = "/api/v2/dm/messages/" + V2MessagingEndpointHarness.MESSAGE.value() + "/recall";
        String readPath = "/api/v2/dm/messages/" + V2MessagingEndpointHarness.MESSAGE.value() + "/read";

        mvc.perform(get("/api/v2/dm/conversations")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(post("/api/v2/dm/conversations").contentType("application/json")
                        .content("{\"peerUserId\":\"" + V2MessagingEndpointHarness.PEER.value() + "\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(conversationPath)).andExpect(status().isUnauthorized());
        mvc.perform(post(conversationPath).contentType("application/json")
                        .content("{\"clientMessageId\":\"" + V2MessagingEndpointHarness.MESSAGE.value()
                                + "\",\"kind\":\"TEXT\",\"body\":\"hi\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(recallPath)).andExpect(status().isUnauthorized());
        mvc.perform(put(readPath)).andExpect(status().isUnauthorized());
        verifyNoInteractions(messages);
    }

    @Test
    @DisplayName("已撤销令牌 401：坏令牌即使打在公开路径上也不降级为匿名")
    void revokedTokenIsRejected() throws Exception {
        mvc.perform(get("/api/v2/dm/conversations").header("Authorization", "Bearer stale-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED"));
        verifyNoInteractions(messages);
    }
}

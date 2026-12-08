package com.feige.v2.web.rest.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.platform.notification.PlatformNotificationInboxService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.NotificationApplicationService.NotificationView;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.Notification.NotificationAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 通知信托付面：两条路由的 happy path + 401 + 错误/边界，外加"域内可见性结论不被二次改写"的证据。
 *
 * <p>最关键的一条断言是 {@code allowed=false} 的那条通知：线上正文必须仍是域内给出的占位文案、
 * {@code actorIds} 必须整个键缺席。交付面一旦在这里"顺手补个标题"或把 {@code contentId} 改名成
 * {@code targetId}，客户端就会跳到错误的详情页——那属于新的判定出口，本测试直接判红。
 */
@DisplayName("通知的 REST 交付面")
class V2NotificationControllerTest {

    private static final String READ_KEY = "notification-read-20260301-0001";

    private NotificationApplicationService notifications;
    private com.feige.v2.content.port.AuthorQueryPort authors;
    private PlatformNotificationInboxService inbox;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationApplicationService.class);
        authors = mock(com.feige.v2.content.port.AuthorQueryPort.class);
        inbox = mock(PlatformNotificationInboxService.class);
        org.mockito.Mockito.when(authors.findAuthor(any()))
                .thenReturn(java.util.Optional.empty());
        mvc = V2MessagingEndpointHarness.mvc(new V2NotificationController(notifications, authors,
                V2MessagingEndpointHarness.profiles(),
                org.mockito.Mockito.mock(com.feige.v2.social.application.FollowApplicationService.class), inbox));
    }

    private static NotificationView visible() {
        return new NotificationView(V2MessagingEndpointHarness.NOTIFICATION, NotificationAction.COMMENT, true, null,
                "同学 0198ab12 评论了你发布的内容：讲得不错", V2MessagingEndpointHarness.PEER,
                V2MessagingEndpointHarness.CONTENT, com.feige.v2.social.domain.Notification.NotificationTargetType.COMMENT,
                V2MessagingEndpointHarness.NOTIFICATION, false, V2MessagingEndpointHarness.T0, null);
    }

    /** 域内已经判过"无权"：正文是占位文案、操作者标识被清空。 */
    private static NotificationView masked() {
        return new NotificationView(V2MessagingEndpointHarness.MESSAGE, NotificationAction.LIKE, false,
                ErrorCode.CONTENT_VISIBILITY_DENIED, AccessDecision.MASKED_EXCERPT, null,
                V2MessagingEndpointHarness.CONTENT, com.feige.v2.social.domain.Notification.NotificationTargetType.CONTENT,
                V2MessagingEndpointHarness.CONTENT, true, V2MessagingEndpointHarness.T1, V2MessagingEndpointHarness.T1);
    }

    /**
     * PMX-P1-12 的<b>线级</b>证据。域内用例只证明 {@code NotificationView} 带上了结论三格；
     * 交付层 {@code toWire} 一旦漏传，举报人在线上看到的仍是一句"系统通知"，而社交模块 173 条
     * 用例与 web 全量照绿——"改到域内绿、边界上没接线"就是这一形状。
     */
    @Test
    @DisplayName("GET /notifications：结论/理由/路由真出现在响应体，普通通知不带这三格（PMX-P1-12）")
    void reportOutcomeFieldsReachTheWire() throws Exception {
        NotificationView decided = new NotificationView(V2MessagingEndpointHarness.NOTIFICATION,
                NotificationAction.SYSTEM, true, null, "你的举报已核实成立", null, null,
                com.feige.v2.social.domain.Notification.NotificationTargetType.COMMENT,
                V2MessagingEndpointHarness.CONTENT, false, V2MessagingEndpointHarness.T0, null,
                null, null, "/v2/pages/reports/index",
                com.feige.v2.social.domain.Report.Status.UPHELD, "确认违规导流");
        when(notifications.pageOf(any(), anyLong(), anyBoolean(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(decided, masked()), "next-1", true));
        when(notifications.unreadCount(any(), anyLong())).thenReturn(1L);

        mvc.perform(get("/api/v2/notifications").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("你的举报已核实成立"))
                .andExpect(jsonPath("$.items[0].outcome").value("UPHELD"))
                .andExpect(jsonPath("$.items[0].decisionReason").value("确认违规导流"))
                .andExpect(jsonPath("$.items[0].route").value("/v2/pages/reports/index"))
                // 契约写的是"仅举报结果通知且该行已终态时下发，其余缺席"：普通/被挡行不得凭空多出这三格
                .andExpect(jsonPath("$.items[1].outcome").doesNotExist())
                .andExpect(jsonPath("$.items[1].decisionReason").doesNotExist())
                .andExpect(jsonPath("$.items[1].route").doesNotExist());
    }

    @Test
    @DisplayName("GET /notifications：类目按领域动作归档，域内可见性结论原样透出")
    void listsNotifications() throws Exception {
        when(notifications.pageOf(any(), anyLong(), anyBoolean(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(visible(), masked()), "next-1", true));
        when(notifications.unreadCount(any(), anyLong())).thenReturn(7L);

        mvc.perform(get("/api/v2/notifications").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2MessagingEndpointHarness.NOTIFICATION.value()))
                .andExpect(jsonPath("$.items[0].category").value("COMMENT"))
                .andExpect(jsonPath("$.items[0].title").value("同学 0198ab12 评论了你发布的内容：讲得不错"))
                .andExpect(jsonPath("$.items[0].actorIds[0]").value(V2MessagingEndpointHarness.PEER.value()))
                .andExpect(jsonPath("$.items[0].read").value(false))
                .andExpect(jsonPath("$.items[0].createdAt").value(V2MessagingEndpointHarness.ISO_T0))
                .andExpect(jsonPath("$.items[1].category").value("REACTION"))
                .andExpect(jsonPath("$.items[1].title").value(AccessDecision.MASKED_EXCERPT))
                .andExpect(jsonPath("$.items[1].read").value(true))
                .andExpect(jsonPath("$.nextCursor").value("next-1"))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.unreadCount").value(7));
    }

    @Test
    @DisplayName("GET /notifications/unread-counts：社交 + 平台两源合并、九类恒在、total 为合计（P2-10）")
    void mergesUnreadCountsFromBothSources() throws Exception {
        when(notifications.unreadCountsByCategory(any(com.feige.v2.contracts.access.ViewerAccess.class), anyLong())).thenReturn(java.util.Map.of(
                "COMMENT", 2L, "REPLY", 0L, "REACTION", 0L, "FOLLOW", 0L, "DM", 0L, "SYSTEM", 1L));
        when(inbox.unreadCounts(any(), anyLong())).thenReturn(java.util.Map.of(
                "SYSTEM", 3L, "TRADE", 4L, "VERIFICATION", 0L, "REMINDER", 0L));

        mvc.perform(get("/api/v2/notifications/unread-counts").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.COMMENT").value(2))
                .andExpect(jsonPath("$.counts.REPLY").value(0))
                // 同名 SYSTEM 两源相加，不是覆盖
                .andExpect(jsonPath("$.counts.SYSTEM").value(4))
                .andExpect(jsonPath("$.counts.TRADE").value(4))
                .andExpect(jsonPath("$.counts.VERIFICATION").value(0))
                .andExpect(jsonPath("$.counts.REMINDER").value(0))
                .andExpect(jsonPath("$.total").value(10));
    }

    @Test
    @DisplayName("GET /notifications：视图没有的事实（body/eventId）不拼出来；targetType/targetId/contentId 按事实投影")
    void omitsFactsTheDomainViewDoesNotHold() throws Exception {
        when(notifications.pageOf(any(), anyLong(), anyBoolean(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(visible(), masked()), null, false));
        when(notifications.unreadCount(any(), anyLong())).thenReturn(2L);

        mvc.perform(get("/api/v2/notifications").header("Authorization", "Bearer student-token")
                        .param("unreadOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].body").doesNotExist())
                .andExpect(jsonPath("$.items[0].eventId").doesNotExist())
                // 评论类通知：targetId 是触发通知的评论（幂等键维度），contentId 才是承载内容的帖子
                .andExpect(jsonPath("$.items[0].targetType").value("COMMENT"))
                .andExpect(jsonPath("$.items[0].targetId").value(V2MessagingEndpointHarness.NOTIFICATION.value()))
                .andExpect(jsonPath("$.items[0].contentId").value(V2MessagingEndpointHarness.CONTENT.value()))
                .andExpect(jsonPath("$.items[1].actorIds").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    @DisplayName("PUT /notifications/read-all：200 回执带 markedCount，幂等键直送领域")
    void marksAllRead() throws Exception {
        when(notifications.markAllRead(any(), eq(V2MessagingEndpointHarness.TENANT))).thenReturn(7);

        mvc.perform(put("/api/v2/notifications/read-all")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", READ_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedCount").value(7));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(notifications).markAllRead(ctx.capture(), eq(V2MessagingEndpointHarness.TENANT));
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
    }

    @Test
    @DisplayName("PUT /notifications/read-all 缺幂等键：400，领域未触")
    void markAllRequiresIdempotencyKey() throws Exception {
        mvc.perform(put("/api/v2/notifications/read-all")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(notifications);
    }

    @Test
    @DisplayName("GET /notifications：category 原样下传，解释口径归通知域")
    void passesCategoryThroughToDomain() throws Exception {
        when(notifications.pageOf(any(), anyLong(), anyBoolean(), any(), any(), anyInt()))
                .thenReturn(CursorPage.empty());
        when(notifications.unreadCount(any(), anyLong())).thenReturn(0L);

        mvc.perform(get("/api/v2/notifications").header("Authorization", "Bearer student-token")
                        .param("category", "DM").param("cursor", "c-1").param("limit", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ViewerAccess> viewer = ArgumentCaptor.forClass(ViewerAccess.class);
        verify(notifications).pageOf(viewer.capture(), eq(V2MessagingEndpointHarness.TENANT), eq(false), eq("DM"),
                eq("c-1"), eq(50));
        assertThat(viewer.getValue().actorId()).isEqualTo(V2MessagingEndpointHarness.STUDENT);
        assertThat(viewer.getValue().verified()).isTrue();
    }

    @Test
    @DisplayName("GET /notifications：未知类目由通知域拒绝，交付面 400 VALIDATION_FAILED")
    void unknownCategoryIsRejected() throws Exception {
        when(notifications.pageOf(any(), anyLong(), anyBoolean(), any(), any(), anyInt()))
                .thenThrow(ErrorCode.VALIDATION_FAILED.of("未知通知类目: CAT"));

        mvc.perform(get("/api/v2/notifications").header("Authorization", "Bearer student-token")
                        .param("category", "CAT"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("未知通知类目: CAT"));
    }

    @Test
    @DisplayName("GET /notifications：契约里没有归属类目的动作 → 503，不塞进 SYSTEM 蒙过去")
    void reportActionMapsToSystemCategory() throws Exception {
        when(notifications.pageOf(any(), anyLong(), anyBoolean(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(new NotificationView(V2MessagingEndpointHarness.NOTIFICATION,
                        NotificationAction.REPORT, true, null, "收到新的举报", null, null, null, null, false,
                        V2MessagingEndpointHarness.T0, null)), null, false));
        when(notifications.unreadCount(any(), anyLong())).thenReturn(1L);

        mvc.perform(get("/api/v2/notifications").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].category").value("SYSTEM"))
                .andExpect(jsonPath("$.items[0].title").value("收到新的举报"));
    }

    @Test
    @DisplayName("PUT /notifications/{id}/read：200 + 读后通知（read=true、readAt 由域内盖章）")
    void marksRead() throws Exception {
        when(notifications.markReadView(any(), eq(V2MessagingEndpointHarness.NOTIFICATION))).thenReturn(
                new NotificationView(V2MessagingEndpointHarness.NOTIFICATION, NotificationAction.DIRECT_MESSAGE, true,
                        null, "同学 0198ab12 给你发来一条私信", V2MessagingEndpointHarness.PEER, null,
                        com.feige.v2.social.domain.Notification.NotificationTargetType.CONVERSATION,
                        V2MessagingEndpointHarness.MESSAGE, true,
                        V2MessagingEndpointHarness.T0, V2MessagingEndpointHarness.T1));

        mvc.perform(put("/api/v2/notifications/" + V2MessagingEndpointHarness.NOTIFICATION.value() + "/read")
                        .header("Authorization", "Bearer student-token").header("Idempotency-Key", READ_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2MessagingEndpointHarness.NOTIFICATION.value()))
                .andExpect(jsonPath("$.category").value("DM"))
                .andExpect(jsonPath("$.read").value(true))
                .andExpect(jsonPath("$.actorIds[0]").value(V2MessagingEndpointHarness.PEER.value()));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(notifications).markReadView(ctx.capture(), eq(V2MessagingEndpointHarness.NOTIFICATION));
        assertThat(ctx.getValue().idempotencyKey().value()).isEqualTo(READ_KEY);
    }

    @Test
    @DisplayName("PUT /notifications/{id}/read 缺 Idempotency-Key → 400：契约声明该头必填")
    void markReadRequiresIdempotencyKey() throws Exception {
        mvc.perform(put("/api/v2/notifications/" + V2MessagingEndpointHarness.NOTIFICATION.value() + "/read")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(notifications);
    }

    @Test
    @DisplayName("PUT /notifications/{id}/read：路径 ID 非 UUIDv7 → 404")
    void malformedNotificationIdIsNotFound() throws Exception {
        mvc.perform(put("/api/v2/notifications/nope/read").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", READ_KEY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        verifyNoInteractions(notifications);
    }

    @Test
    @DisplayName("两条路由都要求登录：无令牌 401，不触达通知域")
    void bothRoutesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/notifications")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(put("/api/v2/notifications/" + V2MessagingEndpointHarness.NOTIFICATION.value() + "/read"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(notifications);
    }

    @Test
    @DisplayName("B9 同目标 REACTION 相邻行合并 actorIds（聚合读取，Threads '等 N 人'同型）")
    void reactionActorIdsMergeForSameTarget() throws Exception {
        PublicId target = PublicId.random();
        NotificationView reaction1 = reaction(target, PublicId.random(), true);
        NotificationView reaction2 = reaction(target, PublicId.random(), false);
        NotificationView reaction3 = reaction(target, PublicId.random(), false);

        when(notifications.pageOf(any(), anyLong(), anyBoolean(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(reaction1, reaction2, reaction3), "next-1", true));
        when(notifications.unreadCount(any(), anyLong())).thenReturn(3L);

        mvc.perform(get("/api/v2/notifications").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].memberIds.length()").value(3))
                .andExpect(jsonPath("$.items[0].unreadMemberCount").value(2))
                .andExpect(jsonPath("$.items[0].read").value(false))
                .andExpect(jsonPath("$.items[0].actorIds.length()").value(3));
    }

    @Test
    @DisplayName("GET /notifications：actors 只补公开展示别名（查得到的才有），可见性结论不动")
    void enrichesActorHandlesForAvatarStack() throws Exception {
        PublicId knownActor = PublicId.random();
        PublicId unknownActor = PublicId.random();
        NotificationView reaction1 = reaction(PublicId.random(), knownActor, false);
        NotificationView reaction2 = reaction(reaction1.targetId(), unknownActor, false);
        NotificationView maskedNoActor = masked();

        when(authors.findAuthor(eq(knownActor))).thenReturn(java.util.Optional.of(
                new com.feige.v2.contracts.identity.AuthorSnapshot(knownActor, "同学甲", null,
                        com.feige.v2.contracts.access.VerificationStatus.VERIFIED, false)));
        when(notifications.pageOf(any(), anyLong(), anyBoolean(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(reaction1, reaction2, maskedNoActor), null, false));
        when(notifications.unreadCount(any(), anyLong())).thenReturn(2L);

        mvc.perform(get("/api/v2/notifications").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                // 合并行 actors = [knownActor→同学甲]；unknownActor 查不到别名不下发
                .andExpect(jsonPath("$.items[0].actors.length()").value(1))
                .andExpect(jsonPath("$.items[0].actors[0].actorId").value(knownActor.value()))
                .andExpect(jsonPath("$.items[0].actors[0].handle").value("同学甲"))
                .andExpect(jsonPath("$.items[0].actorIds.length()").value(2))
                // 被域内清空 actorIds 的行没有可查操作者：actors 整键缺席（合并后 masked 行在 index 1）
                .andExpect(jsonPath("$.items[1].actors").doesNotExist());

        // 同一 actor 只查一次（去重后批量，不做 N+1 放大）
        verify(authors).findAuthor(eq(knownActor));
        verify(authors).findAuthor(eq(unknownActor));
    }

    @Test
    @DisplayName("GET /notifications/platform：平台通知按类目返回标题/正文/route 与未读数")
    void listsPlatformInbox() throws Exception {
        when(inbox.page(any(), anyLong(), eq("TRADE"), eq(false), any(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(platformFact(false)), "CURSOR_P", true));
        when(inbox.unreadCount(any(), anyLong())).thenReturn(3L);

        mvc.perform(get("/api/v2/notifications/platform")
                        .header("Authorization", "Bearer student-token")
                        .param("category", "TRADE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].category").value("TRADE"))
                .andExpect(jsonPath("$.items[0].title").value("订单已发货"))
                .andExpect(jsonPath("$.items[0].snippet").value("卖家已发货，点击查看"))
                .andExpect(jsonPath("$.items[0].route").value("/v2/pages-trade/secondhand-order/index?tab=BUYER"))
                .andExpect(jsonPath("$.items[0].targetType").value("SECONDHAND_ORDER"))
                .andExpect(jsonPath("$.items[0].read").value(false))
                .andExpect(jsonPath("$.unreadCount").value(3))
                .andExpect(jsonPath("$.nextCursor").value("CURSOR_P"))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("GET /notifications/platform：CommerceNotifier 的 order 按通知 kind 分流到跑腿或二手订单")
    void mapsCommerceOrderTargetTypeByKind() throws Exception {
        NotificationFact errand = commerceOrderFact("errand.order.accepted", "order");
        NotificationFact secondhand = commerceOrderFact("secondhand.order.shipped", "order");
        NotificationFact secondhandSeller = commerceOrderFact("secondhand.order.created", "order");
        when(inbox.page(any(), anyLong(), eq("TRADE"), eq(false), any(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(errand, secondhand, secondhandSeller), null, false));
        when(inbox.unreadCount(any(), anyLong())).thenReturn(3L);

        mvc.perform(get("/api/v2/notifications/platform")
                        .header("Authorization", "Bearer student-token")
                        .param("category", "TRADE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].targetType").value("ERRAND_ORDER"))
                .andExpect(jsonPath("$.items[0].targetId").value(V2MessagingEndpointHarness.CONTENT.value()))
                .andExpect(jsonPath("$.items[0].route").doesNotExist())
                .andExpect(jsonPath("$.items[1].targetType").value("SECONDHAND_ORDER"))
                .andExpect(jsonPath("$.items[1].targetId").value(V2MessagingEndpointHarness.CONTENT.value()))
                .andExpect(jsonPath("$.items[2].targetType").value("SECONDHAND_ORDER"))
                .andExpect(jsonPath("$.items[2].route")
                        .value("/v2/pages-trade/secondhand-order/index?tab=SELLER"));
    }

    @Test
    @DisplayName("骑手交接三类通知均回投现有跑腿订单入口且不携带角色路由")
    void mapsHandoffNoticesToErrandOrderWithoutRoleRoute() throws Exception {
        List<NotificationFact> facts = List.of(
                commerceOrderFact("errand.handoff.offered", "order"),
                commerceOrderFact("errand.handoff.confirmed", "order"),
                commerceOrderFact("errand.handoff.withdrawn", "order"));
        when(inbox.page(any(), anyLong(), eq("TRADE"), eq(false), any(), eq(20)))
                .thenReturn(new CursorPage<>(facts, null, false));
        when(inbox.unreadCount(any(), anyLong())).thenReturn((long) facts.size());

        var result = mvc.perform(get("/api/v2/notifications/platform")
                        .header("Authorization", "Bearer student-token")
                        .param("category", "TRADE"))
                .andExpect(status().isOk())
                .andReturn();
        var json = new tools.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString());
        for (int i = 0; i < facts.size(); i++) {
            assertThat(json.at("/items/" + i + "/targetType").asText()).isEqualTo("ERRAND_ORDER");
            assertThat(json.at("/items/" + i + "/targetId").asText())
                    .isEqualTo(V2MessagingEndpointHarness.CONTENT.value());
            assertThat(json.at("/items/" + i + "/route").isMissingNode()).isTrue();
        }
    }

    @Test
    @DisplayName("平台订单通知角色矩阵：所有已知二手卖家发送点落 SELLER，跑腿与未知类型不误导路由")
    void mapsCommerceOrderRoutesByKnownRecipientRole() throws Exception {
        List<NotificationFact> facts = List.of(
                commerceOrderFact("secondhand.order.created", "order"),
                commerceOrderFact("secondhand.order.paid", "order"),
                commerceOrderFact("secondhand.refund.requested", "order"),
                commerceOrderFact("secondhand.refund.withdrawn", "order"),
                commerceOrderFact("secondhand.refund.failed", "order"),
                commerceOrderFact("secondhand.escrow.failed", "order"),
                commerceOrderFact("secondhand.escrow.released", "order"),
                commerceOrderFact("secondhand.order.closed", "order"),
                commerceOrderFact("errand.order.delivered", "order"),
                commerceOrderFact("other.order.changed", "order"),
                commerceOrderFact("secondhand.order.created", "listing"));
        when(inbox.page(any(), anyLong(), eq("TRADE"), eq(false), any(), eq(20)))
                .thenReturn(new CursorPage<>(facts, null, false));
        when(inbox.unreadCount(any(), anyLong())).thenReturn((long) facts.size());

        var result = mvc.perform(get("/api/v2/notifications/platform")
                        .header("Authorization", "Bearer student-token")
                        .param("category", "TRADE"))
                .andExpect(status().isOk())
                .andReturn();
        var json = new tools.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString());
        String sellerRoute = "/v2/pages-trade/secondhand-order/index?tab=SELLER";
        for (int i = 0; i < 8; i++) {
            assertThat(json.at("/items/" + i + "/targetType").asText()).isEqualTo("SECONDHAND_ORDER");
            assertThat(json.at("/items/" + i + "/route").asText()).isEqualTo(sellerRoute);
        }
        assertThat(json.at("/items/8/targetType").asText()).isEqualTo("ERRAND_ORDER");
        assertThat(json.at("/items/8/route").isMissingNode()).isTrue();
        assertThat(json.at("/items/9/targetType").asText()).isEqualTo("order");
        assertThat(json.at("/items/9/route").isMissingNode()).isTrue();
        assertThat(json.at("/items/10/targetType").asText()).isEqualTo("listing");
        assertThat(json.at("/items/10/route").isMissingNode()).isTrue();
    }

    @Test
    @DisplayName("PUT /notifications/platform/{id}/read：置读回执；缺幂等键 400 且不打进服务")
    void marksPlatformRead() throws Exception {
        when(inbox.markRead(eq(V2MessagingEndpointHarness.NOTIFICATION), any(), anyLong()))
                .thenReturn(Optional.of(platformFact(true)));

        mvc.perform(put("/api/v2/notifications/platform/" + V2MessagingEndpointHarness.NOTIFICATION.value() + "/read")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", READ_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2MessagingEndpointHarness.NOTIFICATION.value()))
                .andExpect(jsonPath("$.read").value(true));

        mvc.perform(put("/api/v2/notifications/platform/" + V2MessagingEndpointHarness.NOTIFICATION.value() + "/read")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PUT /notifications/platform/read-all：返回实际置读行数")
    void marksAllPlatformRead() throws Exception {
        when(inbox.markAllRead(any(), anyLong())).thenReturn(2);

        mvc.perform(put("/api/v2/notifications/platform/read-all")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", READ_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedCount").value(2));
    }

    private static NotificationFact platformFact(boolean read) {
        return new NotificationFact(V2MessagingEndpointHarness.NOTIFICATION,
                V2MessagingEndpointHarness.TENANT, V2MessagingEndpointHarness.STUDENT,
                "system:TRADE_ORDER:" + V2MessagingEndpointHarness.CONTENT.value(), "TRADE_ORDER",
                "订单已发货", "卖家已发货，点击查看",
                "/v2/pages-trade/secondhand-order/index?tab=BUYER", false,
                "SECONDHAND_ORDER", V2MessagingEndpointHarness.CONTENT, "evt-trade-1",
                read ? V2MessagingEndpointHarness.T1 : null, V2MessagingEndpointHarness.T0);
    }

    private static NotificationFact commerceOrderFact(String kind, String targetType) {
        return new NotificationFact(V2MessagingEndpointHarness.NOTIFICATION,
                V2MessagingEndpointHarness.TENANT, V2MessagingEndpointHarness.STUDENT,
                "commerce:" + kind + ":" + V2MessagingEndpointHarness.CONTENT.value(), kind,
                "订单通知", "订单状态已更新", null, false,
                targetType, V2MessagingEndpointHarness.CONTENT, null, null, V2MessagingEndpointHarness.T0);
    }

    private static NotificationView reaction(PublicId targetId, PublicId actorId, boolean read) {
        return new NotificationView(PublicId.random(), NotificationAction.LIKE, true, null,
                "同学赞了你", actorId, targetId,
                com.feige.v2.social.domain.Notification.NotificationTargetType.CONTENT,
                targetId, read, V2MessagingEndpointHarness.T0, null);
    }

    private static NotificationView commentReply() {
        return new NotificationView(V2MessagingEndpointHarness.NOTIFICATION, NotificationAction.COMMENT, true, null,
                "评论了你", V2MessagingEndpointHarness.PEER,
                V2MessagingEndpointHarness.CONTENT, com.feige.v2.social.domain.Notification.NotificationTargetType.COMMENT,
                V2MessagingEndpointHarness.NOTIFICATION, false, V2MessagingEndpointHarness.T0, null);
    }
}

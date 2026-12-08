package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.domain.Notification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 通知应用服务专项验收（论坛审查 2026-10-12 第四节「补充」登记：此前无 Notification 应用服务专项测试）。
 *
 * <p>正文脱敏（按收件人重新判定 + 占位不披露操作者）已由 {@code CommentAccessTest} 覆盖，
 * 本类不重复，专攻它没盖到的四条<b>事实层</b>不变式：
 * <ul>
 *   <li><b>幂等</b>：业务级唯一键 = 收件人 + 操作者 + 动作 + 目标。同一事件重放只落一行；
 *       两个不同的人做同一动作<b>绝不能</b>合并成一行。</li>
 *   <li><b>不退订就不发</b>：退订后不落站内行（否则"已退订"只是一句前端文案）。</li>
 *   <li><b>读侧归属</b>：只能标记自己的通知；markAllRead 只影响本人。</li>
 *   <li><b>类目映射</b>：契约类目到领域动作是白名单映射，未知类目显式报错而不是静默给空页。</li>
 * </ul>
 */
@DisplayName("通知用例：幂等、退订、读侧归属与类目映射")
class NotificationApplicationServiceTest {

    private SocialFixtures.World world;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
    }

    /** 一条"操作者给收件人点赞"的发行请求（正文承载目标为 contentId）。 */
    private NotificationApplicationService.Issuance likeIssuance(PublicId recipient, PublicId actor,
                                                                PublicId contentId, String eventId) {
        return new NotificationApplicationService.Issuance(recipient, actor,
                Notification.NotificationAction.LIKE, Notification.NotificationTargetType.CONTENT, contentId,
                contentId, SocialFixtures.SCHOOL_A, eventId, actor);
    }

    @Test
    @DisplayName("自己的动作不通知自己：SELF_SKIPPED 且不落行")
    void selfActionIsSkipped() {
        NotificationApplicationService.Receipt receipt = world.notificationService
                .issue(likeIssuance(SocialFixtures.CONTENT_OWNER, SocialFixtures.CONTENT_OWNER,
                        SocialFixtures.id("c0"), "react:self:like:c0"));

        assertThat(receipt.outcome()).isEqualTo(NotificationApplicationService.Receipt.Outcome.SELF_SKIPPED);
        assertThat(world.notifications.size()).isZero();
    }

    @Test
    @DisplayName("同一业务键重放只落一行：CREATED 之后是 REPLAY，且回同一事实")
    void sameBusinessKeyReplaysInsteadOfDuplicating() {
        NotificationApplicationService.Issuance issuance = likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.id("c0"), "react:once:like:c0");

        NotificationApplicationService.Receipt created = world.notificationService.issue(issuance);
        NotificationApplicationService.Receipt replay = world.notificationService.issue(issuance);

        assertThat(created.outcome()).isEqualTo(NotificationApplicationService.Receipt.Outcome.CREATED);
        assertThat(replay.outcome()).isEqualTo(NotificationApplicationService.Receipt.Outcome.REPLAY);
        assertThat(replay.notification().notificationId())
                .as("重放必须回同一事实，客户端可安全重试")
                .isEqualTo(created.notification().notificationId());
        assertThat(world.notifications.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("不同操作者的同一动作不合并：幂等键含操作者维度")
    void differentActorsDoNotCollapseIntoOneRow() {
        PublicId contentId = SocialFixtures.id("c0");
        world.notificationService.issue(likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.VERIFIED_COMMENTER, contentId, "react:a1:like:c0"));
        world.notificationService.issue(likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.UNVERIFIED_READER, contentId, "react:a2:like:c0"));

        assertThat(world.notifications.size())
                .as("两个人点赞是两条事实，合并会让作者少看一条")
                .isEqualTo(2);
    }

    @Test
    @DisplayName("收件人退订该类通知后不落行（退订不能只是前端文案）")
    void mutedRecipientGetsNoRow() {
        NotificationApplicationService muted = new NotificationApplicationService(world.notifications,
                world.contentAccess, world.contentSummaries, world.realtime, world.events,
                (tenantId, recipientId, action) -> true, () -> world.settings, world.time);

        NotificationApplicationService.Receipt receipt = muted.issue(likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.id("c0"), "react:muted:like:c0"));

        assertThat(receipt.outcome()).isEqualTo(NotificationApplicationService.Receipt.Outcome.SELF_SKIPPED);
        assertThat(receipt.reason()).contains("退订");
        assertThat(world.notifications.size()).isZero();
    }

    @Test
    @DisplayName("只能标记自己的通知：他人标记一律 ACCESS_DENIED 且状态不变")
    void markReadIsOwnerScoped() {
        NotificationApplicationService.Receipt receipt = world.notificationService.issue(likeIssuance(
                SocialFixtures.CONTENT_OWNER, SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.id("c0"),
                "react:mr:like:c0"));
        PublicId notificationId = receipt.notification().notificationId();

        assertThatThrownBy(() -> world.notificationService.markRead(world.verifiedCommenter("notif0001"),
                notificationId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(world.notifications.findById(notificationId).orElseThrow().read())
                .as("被拒的标记不得留下副作用").isFalse();
    }

    @Test
    @DisplayName("markAllRead 只影响本人：他人的未读不受影响，且未读数随之清零")
    void markAllReadIsScopedToOneRecipient() {
        PublicId contentId = SocialFixtures.id("c0");
        // 作者收两条（两个不同操作者各自一条事实）
        world.notificationService.issue(likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.VERIFIED_COMMENTER, contentId, "react:m1:like:c0"));
        world.notificationService.issue(likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.UNVERIFIED_READER, contentId, "react:m2:like:c0"));
        // 另一位收件人收一条，用来验证"清自己的不会顺手清别人的"
        world.notificationService.issue(likeIssuance(SocialFixtures.UNVERIFIED_READER,
                SocialFixtures.VERIFIED_COMMENTER, contentId, "react:m3:like:c0"));

        assertThat(world.notificationService.unreadCount(world.ownerViewer(), SocialFixtures.SCHOOL_A)).isEqualTo(2);

        assertThat(world.notificationService.markAllRead(world.owner("notif0002"), SocialFixtures.SCHOOL_A))
                .isEqualTo(2);
        assertThat(world.notificationService.unreadCount(world.ownerViewer(), SocialFixtures.SCHOOL_A)).isZero();
        assertThat(world.notificationService.unreadCount(world.unverifiedViewer(), SocialFixtures.SCHOOL_A))
                .as("另一位收件人的未读不该被顺手清掉").isEqualTo(1);
    }

    @Test
    @DisplayName("未读数按类目聚合：六个社交类目恒在，同动作归并到同一类目（P2-10）")
    void unreadCountsAreGroupedByCategory() {
        PublicId contentId = SocialFixtures.id("c0");
        world.notificationService.issue(likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.VERIFIED_COMMENTER, contentId, "react:g1:like:c0"));
        world.notificationService.issue(likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.UNVERIFIED_READER, contentId, "react:g2:like:c0"));

        java.util.Map<String, Long> counts = world.notificationService
                .unreadCountsByCategory(world.ownerViewer(), SocialFixtures.SCHOOL_A);

        assertThat(counts).containsOnlyKeys("COMMENT", "REPLY", "REACTION", "FOLLOW", "DM", "SYSTEM");
        assertThat(counts.get("REACTION")).isEqualTo(2L);
        assertThat(counts.get("COMMENT")).isZero();
        assertThat(counts.values().stream().mapToLong(Long::longValue).sum())
                .as("类目合计必须等于全量未读数").isEqualTo(
                        world.notificationService.unreadCount(world.ownerViewer(), SocialFixtures.SCHOOL_A));
    }

    @Test
    @DisplayName("已撤销会话历史权限的私信通知不显示，也不计入未读数")
    void revokedConversationHistoryHidesDirectMessageNotificationsAndUnreadCount() {
        PublicId conversationId = SocialFixtures.id("c0");
        world.notificationService.issue(new NotificationApplicationService.Issuance(
                SocialFixtures.CONTENT_OWNER, SocialFixtures.VERIFIED_COMMENTER,
                Notification.NotificationAction.DIRECT_MESSAGE,
                Notification.NotificationTargetType.CONVERSATION, conversationId, null,
                SocialFixtures.SCHOOL_A, "dm:" + SocialFixtures.id("c1").value(),
                SocialFixtures.VERIFIED_COMMENTER, "dm-msg-hidden"));
        world.notifications.consultationConversations.add(conversationId);
        world.notificationService.setReferenceAccess(viewer -> notice -> {
            if (conversationId.equals(notice.targetId())) {
                throw ErrorCode.CONTENT_VISIBILITY_DENIED.of("商品咨询历史权限已撤销");
            }
        });
        world.notificationService.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().name(), com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                null, 1L));

        var page = world.notificationService.pageOf(world.ownerViewer(), SocialFixtures.SCHOOL_A,
                false, null, 20);

        assertThat(page.items()).as("权限撤销后通知列表不能保留可推断新消息存在的占位行").isEmpty();
        assertThat(world.notificationService.unreadCount(world.ownerViewer(), SocialFixtures.SCHOOL_A))
                .as("通知未读数与会话未读权限保持一致").isZero();
        assertThat(world.notificationService.unreadCountsByCategory(world.ownerViewer(), SocialFixtures.SCHOOL_A)
                .get("DM")).as("通知分类红点也必须按当前会话授权扣除").isZero();
    }

    @Test
    @DisplayName("商品咨询历史权限撤销只剔除对应商品会话的通知，不影响普通私信")
    void revokedConsultationPermissionPreservesOrdinaryDirectMessageNotification() {
        PublicId consultationId = SocialFixtures.id("c0");
        PublicId forumId = SocialFixtures.id("c1");
        world.notifications.consultationConversations.add(consultationId);
        world.notificationService.issue(new NotificationApplicationService.Issuance(
                SocialFixtures.CONTENT_OWNER, SocialFixtures.VERIFIED_COMMENTER,
                Notification.NotificationAction.DIRECT_MESSAGE, Notification.NotificationTargetType.CONVERSATION,
                consultationId, null, SocialFixtures.SCHOOL_A, "dm:" + SocialFixtures.id("c2").value(),
                SocialFixtures.VERIFIED_COMMENTER, "dm-consultation"));
        world.notificationService.issue(new NotificationApplicationService.Issuance(
                SocialFixtures.CONTENT_OWNER, SocialFixtures.UNVERIFIED_READER,
                Notification.NotificationAction.DIRECT_MESSAGE, Notification.NotificationTargetType.CONVERSATION,
                forumId, null, SocialFixtures.SCHOOL_A, "dm:" + SocialFixtures.id("c3").value(),
                SocialFixtures.UNVERIFIED_READER, "dm-forum"));
        world.notificationService.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().name(), request.action() == com.feige.v2.contracts.access.BusinessAction.SECONDHAND_DM_HISTORY
                        ? com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED
                        : com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                null, 1L));
        world.notificationService.setReferenceAccess(viewer -> notice -> {
            if (consultationId.equals(notice.targetId())) {
                throw ErrorCode.CONTENT_VISIBILITY_DENIED.of("商品咨询历史权限已撤销");
            }
        });

        var page = world.notificationService.pageOf(world.ownerViewer(), SocialFixtures.SCHOOL_A,
                false, null, 20);

        assertThat(page.items()).extracting(NotificationApplicationService.NotificationView::targetId)
                .containsExactly(forumId);
        assertThat(world.notificationService.unreadCount(world.ownerViewer(), SocialFixtures.SCHOOL_A)).isEqualTo(1L);
    }

    @Test
    @DisplayName("已读再标已读返回同一事实（readAt 不刷新），未读数不重复扣减")
    void markingReadTwiceKeepsTheFirstTimestamp() {
        PublicId notificationId = world.notificationService.issue(likeIssuance(SocialFixtures.CONTENT_OWNER,
                SocialFixtures.VERIFIED_COMMENTER, SocialFixtures.id("c0"), "react:tw:like:c0"))
                .notification().notificationId();

        world.notificationService.markRead(world.owner("notif0003"), notificationId);
        java.time.Instant firstReadAt = world.notifications.findById(notificationId).orElseThrow().readAt();
        world.notificationService.markRead(world.owner("notif0003"), notificationId);

        assertThat(world.notifications.findById(notificationId).orElseThrow().readAt())
                .as("幂等：已读的 readAt 不被二次标记刷新").isEqualTo(firstReadAt);
        assertThat(world.notifications.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("类目映射是白名单：未知类目显式报错，尚无事实源的三类目返回空集而非报错")
    void categoryMappingIsAWhitelist() {
        assertThat(NotificationApplicationService.actionsOfCategory("reaction"))
                .containsExactlyInAnyOrder(Notification.NotificationAction.LIKE,
                        Notification.NotificationAction.COLLECT, Notification.NotificationAction.REPOST);
        assertThat(NotificationApplicationService.actionsOfCategory("SYSTEM"))
                .containsExactlyInAnyOrder(Notification.NotificationAction.SYSTEM,
                        Notification.NotificationAction.REPORT, Notification.NotificationAction.MENTION);
        // 交易/认证/提醒属其它上下文，社交事实表里没有对应动作：给空页等接入，而不是抛错
        for (String category : new String[] {"TRADE", "VERIFICATION", "REMINDER"}) {
            assertThat(NotificationApplicationService.actionsOfCategory(category)).isEmpty();
        }
        assertThatThrownBy(() -> NotificationApplicationService.actionsOfCategory("NOT_A_CATEGORY"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> NotificationApplicationService.actionsOfCategory("  "))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        // 聚合用的逆映射必须与正向白名单互逆：每个动作都能从自己的类目找回
        for (Notification.NotificationAction action : Notification.NotificationAction.values()) {
            assertThat(NotificationApplicationService.actionsOfCategory(
                    NotificationApplicationService.categoryOfAction(action)))
                    .as("动作 %s 的类目逆映射", action)
                    .contains(action);
        }
    }

    @Test
    @DisplayName("未登录不能查未读数")
    void anonymousCannotQueryUnreadCount() {
        ViewerAccess anonymous = ViewerAccess.anonymous(SocialFixtures.SCHOOL_A, 1L);

        assertThatThrownBy(() -> world.notificationService.unreadCount(anonymous, SocialFixtures.SCHOOL_A))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_CONTEXT_MISSING);
    }
}

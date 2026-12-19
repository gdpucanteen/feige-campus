package com.feige.v2.bootstrap.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.feige.v2.bootstrap.event.SearchIndexMirrorHandler;
import com.feige.v2.bootstrap.event.SocialNotificationEventHandler;
import com.feige.v2.bootstrap.event.StatsCounterEventHandler;
import com.feige.v2.bootstrap.event.TradeOrderNotificationHandler;
import com.feige.v2.bootstrap.event.TradePaymentEventHandler;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.port.StatsCounterGateway;
import com.feige.v2.platform.search.SearchApplicationService;
import com.feige.v2.platform.search.SearchPort;

/**
 * 事件消费侧业务处理器登记（HANDOFF §17.3 第一批 + §24 W5 第二批）。
 *
 * <p>登记<b>负载事实足以支撑消费</b>的 (队列, 事件类型) 组合：
 * 资金 2 个（{@code payment.succeeded} → 交易域支付消费；{@code refund.succeeded} → 退款联动权益回收，
 * 台账 AC-08）、通知类 5 个
 * （{@code notification.issued}、二手/跑腿订单状态 4 个）、搜索镜像 4 个
 * （index upsert/delete + content.published/stateChanged 的生命周期收敛）、统计 1 个。
 * 登记表的唯一事实源是 {@link EventKind}（队列名由 Category 推导），不手写队列字符串。
 *
 * <p><b>本文件是登记表的唯一来源</b>：{@code V2EventConsumerConfiguration} 里那份"空登记表"
 * Bean 已删除——它与本文件并存时，照着那边的注释往空表里加的一行会被静默吞掉。
 * 容器装配链不变：dispatcher 由本登记表 {@code build(template)}，容器只订阅 {@code handledQueues()}。
 *
 * <p><b>仍不注册的（WARN 继续点名，解锁条件写明防误登记）</b>：
 * <ul>
 *   <li>{@code chat.messageRouted}：<b>刻意不消费，不是缺口</b>。社交 send 在同一事务里已
 *       同步完成 RealtimeDeliveryPort 投递（DirectMessageApplicationService#sendInTx：先投递、
 *       后签发本事件，outcome 随负载记录投递结论），离线半区由 undelivered 位点 + 上线补发兜底；
 *       再注册消费者等于建第二条投递路径（重复推送，且负载没有收件人与已过判定的正文，
 *       重建正文还得复刻一遍访问判定）。WS 会话注册半区由 WsChatSessionBridge 桥接到
 *       RealtimeDeliveryPort（审计 A-3 已收口），实时闭环不依赖本事件；</li>
 *   <li>{@code reminder.due}：仓内无生产者；</li>
 *   <li>{@code announcement.published}：租户级扇出，需要"枚举租户成员"的端口与扇出语义
 *       （逐成员落通知事实）的产品决策；</li>
 *   <li>{@code errand.delivered}/{@code errand.settlementDue}：负载无发布人 / 归资金 worker；</li>
 *   <li>cache/ai/job 三队列：各自 Task（W3/W4）的领域。</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class V2EventBusinessHandlerConfiguration {

    @Bean
    public SocialNotificationEventHandler socialNotificationEventHandler(NotificationApplicationService notifications) {
        return new SocialNotificationEventHandler(notifications);
    }

    @Bean
    public TradeOrderNotificationHandler tradeOrderNotificationHandler(
            NotificationApplicationService notifications,
            com.feige.v2.commerce.port.SecondhandNotificationTemplatePort templateOverrides) {
        return new TradeOrderNotificationHandler(notifications, templateOverrides);
    }

    /**
     * 支付成功 → 交易域消费（feige.v2.money.queue 的 payment.succeeded）。
     * 在此注册之前该事件只有生产者没有消费者——渠道扣款成功后订单永远停在待支付。
     * V41 起第三消费面：{@code bizType=VIP} 的回执激活二手会员权益。
     * V132 起第四消费面：{@code bizType=ACTIVITY} 的回执确认活动锁座；锁座已失效时同事务登记原路退款。
     * AC-08 起退款联动消费面：{@code refund.succeeded}（同队列）的回执作废会员权益。
     */
    @Bean
    public TradePaymentEventHandler tradePaymentEventHandler(PaymentQueryPort payments,
                                                             TradeApplicationService trades,
                                                             ErrandApplicationService errands,
                                                             com.feige.v2.commerce.application.SecondhandMembershipApplicationService membership,
                                                             com.feige.v2.platform.operation.ActivitySignupApplicationService activities,
                                                             com.feige.v2.money.application.RefundApplicationService refunds,
                                                             com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        return new TradePaymentEventHandler(payments, trades::consumePaymentSucceededInTx,
                errands::consumePaymentSucceeded, membership::consumePaymentSucceeded,
                membership::consumeRefundSucceeded, activities::consumePaymentSucceeded, refunds, unitOfWork);
    }

    @Bean
    public SearchIndexMirrorHandler searchIndexMirrorHandler(SearchMirrorStore mirror, SearchPort port,
                                                      SearchApplicationService search) {
        // 读别名以 SearchApplicationService 的配置为唯一口径（index-prefix 双方一致）
        return new SearchIndexMirrorHandler(mirror, port, search.readAlias());
    }

    @Bean
    public StatsCounterEventHandler statsCounterEventHandler(StatsCounterGateway counters) {
        return new StatsCounterEventHandler(counters);
    }

    /** accessPolicy.changed → 内容侧缓存失效/镜像重算/分享作废（策略变更后搜索不清空的唯一保障）。 */
    @Bean
    public com.feige.v2.bootstrap.event.AccessPolicyChangeHandler accessPolicyChangeHandler(
            com.feige.v2.content.application.ContentApplicationService contents) {
        return new com.feige.v2.bootstrap.event.AccessPolicyChangeHandler(contents);
    }

    /** studentVerification.changed → 仅清理变更账户对应的旧认证类别内容缓存。 */
    @Bean
    public com.feige.v2.bootstrap.event.StudentVerificationChangeHandler studentVerificationChangeHandler(
            com.feige.v2.content.application.ContentApplicationService contents) {
        return new com.feige.v2.bootstrap.event.StudentVerificationChangeHandler(contents);
    }

    /**
     * announcement.published → 本校租户级站内通知扇出（2026-12-19 产品确认选项 A）。
     * 有效账号口径、audience=VERIFIED_ONLY 过滤、退订/免打扰/幂等均由处理器与通知服务分工承担。
     */
    @Bean
    public com.feige.v2.bootstrap.event.AnnouncementPublishedNotificationHandler announcementPublishedNotificationHandler(
            com.feige.v2.platform.port.AnnouncementRepository announcements,
            com.feige.v2.platform.port.AdminPushTargetGateway targets,
            com.feige.v2.identity.application.StudentVerificationApplicationService verifications,
            NotificationApplicationService notifications,
            com.feige.v2.kernel.time.TimeProvider time) {
        return new com.feige.v2.bootstrap.event.AnnouncementPublishedNotificationHandler(
                announcements, targets, verifications, notifications, time);
    }

    /** content.reviewed → 审核结论通知作者本人（事件不带作者 ID，按 contentId 回查）。 */
    @Bean
    public com.feige.v2.bootstrap.event.ContentReviewNotificationHandler contentReviewNotificationHandler(
            com.feige.v2.content.port.ContentRepository contents,
            NotificationApplicationService notifications) {
        return new com.feige.v2.bootstrap.event.ContentReviewNotificationHandler(contents, notifications);
    }

    /**
     * content.moderated → 管理动作通知作者本人（2026-11-01 PM 审查补链）：
     * 置顶/加精/折叠/隐藏/恢复此前只有审计行，作者无任何主动触达。
     */
    @Bean
    public com.feige.v2.bootstrap.event.ContentModerationNotificationHandler contentModerationNotificationHandler(
            com.feige.v2.content.port.ContentRepository contents,
            NotificationApplicationService notifications) {
        return new com.feige.v2.bootstrap.event.ContentModerationNotificationHandler(contents, notifications);
    }

    /** 业务处理器登记表（全仓唯一一份）：队列 × 事件类型 → 处理器，一行一条，没有的不登记。 */
    @Bean
    public InboxEventDispatcher.Registry businessEventConsumerRegistry(SocialNotificationEventHandler social,
                                                                TradeOrderNotificationHandler trade,
                                                                TradePaymentEventHandler payment,
                                                                SearchIndexMirrorHandler searchIndex,
                                                                StatsCounterEventHandler stats,
                                                                com.feige.v2.bootstrap.event.AccessPolicyChangeHandler accessPolicy,
                                                                com.feige.v2.bootstrap.event.ContentReviewNotificationHandler contentReview,
                                                                com.feige.v2.bootstrap.event.ContentModerationNotificationHandler contentModeration,
                                                                com.feige.v2.bootstrap.event.StudentVerificationChangeHandler studentVerification,
                                                                com.feige.v2.bootstrap.event.AnnouncementPublishedNotificationHandler announcementPublished) {
        InboxEventDispatcher.Registry registry = new InboxEventDispatcher.Registry();
        // ---- feige.v2.notify.queue：社交动作 → 站内通知 ----
        registry.register(EventKind.NOTIFICATION_ISSUED.queueName(), EventKind.NOTIFICATION_ISSUED.eventType(),
                social::handleNotificationIssued);
        // ---- feige.v2.notify.queue：内容审核结论 → 作者本人（此前只有作者中心状态，没有触达）
        registry.register(EventKind.CONTENT_REVIEWED.queueName(), EventKind.CONTENT_REVIEWED.eventType(),
                contentReview::onContentReviewed);
        // ---- feige.v2.notify.queue：管理动作（置顶/加精/折叠/隐藏/恢复）→ 作者本人
        registry.register(EventKind.CONTENT_MODERATED.queueName(), EventKind.CONTENT_MODERATED.eventType(),
                contentModeration::onContentModerated);
        // ---- feige.v2.notify.queue：公告发布 → 本校有效账号（按 audience）→ 站内通知（系统公告）----
        registry.register(EventKind.ANNOUNCEMENT_PUBLISHED.queueName(), EventKind.ANNOUNCEMENT_PUBLISHED.eventType(),
                announcementPublished::onAnnouncementPublished);
        // ---- feige.v2.money.queue：渠道扣款成功 → 交易域推进到已付款 ----
        registry.register(EventKind.PAYMENT_SUCCEEDED.queueName(), EventKind.PAYMENT_SUCCEEDED.eventType(),
                payment::onPaymentSucceeded);
        // ---- feige.v2.money.queue：退款成功 → 退款联动权益回收（VIP 会员费退款作废权益，AC-08）----
        registry.register(EventKind.REFUND_SUCCEEDED.queueName(), EventKind.REFUND_SUCCEEDED.eventType(),
                payment::onRefundSucceeded);
        // ---- feige.v2.trade.queue：订单状态 → 相关方通知 ----
        registry.register(EventKind.SECONDHAND_SHIPPED.queueName(), EventKind.SECONDHAND_SHIPPED.eventType(),
                trade::onSecondhandShipped);
        registry.register(EventKind.SECONDHAND_COMPLETED.queueName(), EventKind.SECONDHAND_COMPLETED.eventType(),
                trade::onSecondhandCompleted);
        registry.register(EventKind.SECONDHAND_REFUND_FINAL.queueName(), EventKind.SECONDHAND_REFUND_FINAL.eventType(),
                trade::onSecondhandRefundFinal);
        registry.register(EventKind.ERRAND_ACCEPTED.queueName(), EventKind.ERRAND_ACCEPTED.eventType(),
                trade::onErrandAccepted);
        // ---- feige.v2.trade.queue：骑手审批结果 → 通知骑手本人（S3）----
        registry.register(EventKind.ERRAND_RIDER_APPROVED.queueName(), EventKind.ERRAND_RIDER_APPROVED.eventType(),
                trade::onRiderApproved);
        registry.register(EventKind.ERRAND_RIDER_DENIED.queueName(), EventKind.ERRAND_RIDER_DENIED.eventType(),
                trade::onRiderDenied);
        // ---- feige.v2.trade.queue：定向邀约 → 通知被邀骑手（V175；邀约不改订单状态）----
        registry.register(EventKind.ERRAND_RIDER_INVITED.queueName(), EventKind.ERRAND_RIDER_INVITED.eventType(),
                trade::onErrandRiderInvited);
        // ---- feige.v2.search.queue：索引镜像收敛（含内容生命周期事件）----
        registry.register(EventKind.SEARCH_INDEX_UPSERT.queueName(), EventKind.SEARCH_INDEX_UPSERT.eventType(),
                searchIndex::onIndexUpsert);
        registry.register(EventKind.SEARCH_INDEX_DELETE.queueName(), EventKind.SEARCH_INDEX_DELETE.eventType(),
                searchIndex::onIndexDelete);
        registry.register(EventKind.CONTENT_PUBLISHED.queueName(), EventKind.CONTENT_PUBLISHED.eventType(),
                searchIndex::onContentPublished);
        registry.register(EventKind.CONTENT_STATE_CHANGED.queueName(), EventKind.CONTENT_STATE_CHANGED.eventType(),
                searchIndex::onContentStateChanged);
        // ---- feige.v2.stats.queue：计数读模型增量投影 ----
        registry.register(EventKind.STATS_COUNTER_INCREMENTED.queueName(), EventKind.STATS_COUNTER_INCREMENTED.eventType(),
                stats::onCounterIncremented);
        // ---- feige.v2.search.queue：学校策略版本变更 → 内容侧失效与重索引 ----
        registry.register(EventKind.ACCESS_POLICY_CHANGED.queueName(), EventKind.ACCESS_POLICY_CHANGED.eventType(),
                accessPolicy::onAccessPolicyChanged);
        registry.register(EventKind.STUDENT_VERIFICATION_CHANGED.queueName(),
                EventKind.STUDENT_VERIFICATION_CHANGED.eventType(), studentVerification::onStudentVerificationChanged);
        return registry;
    }
}

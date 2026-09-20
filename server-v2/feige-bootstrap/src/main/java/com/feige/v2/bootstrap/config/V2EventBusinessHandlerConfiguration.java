package com.feige.v2.bootstrap.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import com.feige.v2.bootstrap.event.SearchIndexMirrorHandler;
import com.feige.v2.bootstrap.event.SocialNotificationEventHandler;
import com.feige.v2.bootstrap.event.StatsCounterEventHandler;
import com.feige.v2.bootstrap.event.TradeOrderNotificationHandler;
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
 * <p>登记<b>负载事实足以支撑消费</b>的 10 个 (队列, 事件类型) 组合：
 * 通知类 5 个（{@code notification.issued}、二手/跑腿订单状态 4 个）、搜索镜像 4 个
 * （index upsert/delete + content.published/stateChanged 的生命周期收敛）、统计 1 个。
 * 登记表的唯一事实源是 {@link EventKind}（队列名由 Category 推导），不手写队列字符串。
 *
 * <p><b>为什么用 {@code @Primary} 覆盖而非直接改 {@code V2EventConsumerConfiguration}</b>：
 * 该文件的登记表 Bean 与监听容器装配同文件，登记动作必须在
 * {@code registry.build(template)} 之前发生——一个独立的 {@code @Primary} 登记表 Bean
 * 让既有装配链（dispatcher → 容器只订阅 {@code handledQueues()}）原样吸收本登记。
 *
 * <p><b>仍不注册的（WARN 继续点名，解锁条件写明防误登记）</b>：
 * <ul>
 *   <li>{@code chat.messageRouted}：负载只有 (conversationId, messageId, outcome, textOnly)，
 *       没有收件人；且社交 send 已同步签发 DIRECT_MESSAGE 通知（notification.issued 已覆盖
 *       站内信半区），本事件的剩余价值是<b>实时 WS 投递</b>——解锁需 RealtimeDeliveryPort
 *       的 WS 适配器 + 按会话查收件人的社交侧事实端口，二者都不是事件处理器的活；</li>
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
    public TradeOrderNotificationHandler tradeOrderNotificationHandler(NotificationApplicationService notifications) {
        return new TradeOrderNotificationHandler(notifications);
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

    /** 业务处理器登记表：队列 × 事件类型 → 处理器，一行一条，没有的不登记。 */
    @Bean
    @Primary
    public InboxEventDispatcher.Registry businessEventConsumerRegistry(SocialNotificationEventHandler social,
                                                                TradeOrderNotificationHandler trade,
                                                                SearchIndexMirrorHandler searchIndex,
                                                                StatsCounterEventHandler stats) {
        InboxEventDispatcher.Registry registry = new InboxEventDispatcher.Registry();
        // ---- feige.v2.notify.queue：社交动作 → 站内通知 ----
        registry.register(EventKind.NOTIFICATION_ISSUED.queueName(), EventKind.NOTIFICATION_ISSUED.eventType(),
                social::handleNotificationIssued);
        // ---- feige.v2.trade.queue：订单状态 → 相关方通知 ----
        registry.register(EventKind.SECONDHAND_SHIPPED.queueName(), EventKind.SECONDHAND_SHIPPED.eventType(),
                trade::onSecondhandShipped);
        registry.register(EventKind.SECONDHAND_COMPLETED.queueName(), EventKind.SECONDHAND_COMPLETED.eventType(),
                trade::onSecondhandCompleted);
        registry.register(EventKind.SECONDHAND_REFUND_FINAL.queueName(), EventKind.SECONDHAND_REFUND_FINAL.eventType(),
                trade::onSecondhandRefundFinal);
        registry.register(EventKind.ERRAND_ACCEPTED.queueName(), EventKind.ERRAND_ACCEPTED.eventType(),
                trade::onErrandAccepted);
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
        return registry;
    }
}

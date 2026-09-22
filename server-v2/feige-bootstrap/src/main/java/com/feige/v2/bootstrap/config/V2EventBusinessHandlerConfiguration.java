package com.feige.v2.bootstrap.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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

    /** 业务处理器登记表（全仓唯一一份）：队列 × 事件类型 → 处理器，一行一条，没有的不登记。 */
    @Bean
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

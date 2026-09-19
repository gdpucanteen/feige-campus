package com.feige.v2.bootstrap.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import com.feige.v2.bootstrap.event.SearchIndexMirrorHandler;
import com.feige.v2.bootstrap.event.SocialNotificationEventHandler;
import com.feige.v2.bootstrap.event.TradeOrderNotificationHandler;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.search.SearchApplicationService;
import com.feige.v2.platform.search.SearchPort;

/**
 * 事件消费侧业务处理器登记（HANDOFF §17.3"有拓扑无处理器"缺口的第一批收口）。
 *
 * <p>只登记<b>负载事实足以支撑收件人/文档解析</b>的 7 个 (队列, 事件类型) 组合：
 * 通知类 5 个（{@code notification.issued}、二手/跑腿订单状态 4 个）与搜索镜像 2 个。
 * 登记表的唯一事实源是 {@link EventKind}（队列名由 Category 推导），不手写队列字符串。
 *
 * <p><b>为什么用 {@code @Primary} 覆盖而非直接改 {@code V2EventConsumerConfiguration}</b>：
 * 该文件的登记表 Bean 与监听容器装配同文件，登记动作必须在
 * {@code registry.build(template)} 之前发生——一个独立的 {@code @Primary} 登记表 Bean
 * 让既有装配链（dispatcher → 容器只订阅 {@code handledQueues()}）原样吸收本登记，
 * 不触碰在飞文件；未实现的队列（chat.messageRouted 等）保持不注册，
 * WARN 继续点名，这是"没有出口不领取"的诚实纪律。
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

    /** 业务处理器登记表：队列 × 事件类型 → 处理器，一行一条，没有的不登记。 */
    @Bean
    @Primary
    public InboxEventDispatcher.Registry businessEventConsumerRegistry(SocialNotificationEventHandler social,
                                                                TradeOrderNotificationHandler trade,
                                                                SearchIndexMirrorHandler searchIndex) {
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
        // ---- feige.v2.search.queue：索引镜像收敛 ----
        registry.register(EventKind.SEARCH_INDEX_UPSERT.queueName(), EventKind.SEARCH_INDEX_UPSERT.eventType(),
                searchIndex::onIndexUpsert);
        registry.register(EventKind.SEARCH_INDEX_DELETE.queueName(), EventKind.SEARCH_INDEX_DELETE.eventType(),
                searchIndex::onIndexDelete);
        return registry;
    }
}

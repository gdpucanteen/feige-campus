package com.feige.v2.bootstrap.config;

import java.time.Duration;

import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.social.JooqCommentRepository;
import com.feige.v2.infrastructure.db.social.JooqContentSummaryQuery;
import com.feige.v2.infrastructure.db.social.JooqConversationParticipantPrefRepository;
import com.feige.v2.infrastructure.db.social.JooqConversationRepository;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageRepository;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageAdminReadPort;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageFeedbackEvidenceRepository;
import com.feige.v2.infrastructure.db.social.JooqFavoriteFolderRepository;
import com.feige.v2.infrastructure.db.social.JooqFollowRepository;
import com.feige.v2.infrastructure.db.social.JooqNotificationRepository;
import com.feige.v2.infrastructure.db.social.JooqProfilePrivacySettingsAdapter;
import com.feige.v2.infrastructure.db.social.JooqReactionRepository;
import com.feige.v2.infrastructure.db.social.JooqReportRepository;
import com.feige.v2.infrastructure.db.social.JooqSocialActorQuery;
import com.feige.v2.infrastructure.db.social.JooqSocialContentAccessQuery;
import com.feige.v2.infrastructure.db.social.JooqSocialIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.social.JooqUserProfilePrivacyAdapter;
import com.feige.v2.bootstrap.realtime.WsChatSessionBridge;
import com.feige.v2.infrastructure.realtime.InMemoryRealtimeDelivery;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.CommentPinApplicationService;
import com.feige.v2.social.application.ReactionDisplayAdjustmentApplicationService;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.FavoriteApplicationService;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.ProfilePrivacyApplicationService;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.application.UserRestrictApplicationService;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.config.SocialConfiguration;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.CommentPinRepository;
import com.feige.v2.social.port.CommentReactionStatsQueryPort;
import com.feige.v2.social.port.ReactionDisplayAdjustmentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentModerationPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.ConversationRepository;
import com.feige.v2.social.port.DirectMessageRepository;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.social.port.FavoriteRepository;
import com.feige.v2.social.port.FollowRepository;
import com.feige.v2.social.port.IdempotentCommandRepository;
import com.feige.v2.social.port.IdempotentNotificationRepository;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import com.feige.v2.social.port.ReactionRepository;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.ReportRepository;
import com.feige.v2.social.port.SocialActorQueryPort;
import com.feige.v2.social.port.UserProfilePrivacyPort;
import com.feige.v2.web.ws.ChatSessionGateway;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 社交竖切片的装配：十五个端口适配器 + {@link SocialConfiguration#compose} 得到八个应用服务。
 *
 * <p>与 {@link V2IdentityConfiguration} 同一口径：本文件是"端口→适配器"的唯一映射处，
 * 任何 if/else、任何查询条件、任何权限判断出现在这里，都说明业务规则漏到了装配层。
 * 事件出口（{@code social.port.DomainEventPublisher}）不在此处——由
 * {@link V2InfrastructureConfiguration} 的 {@code socialEvents} 统一接 Outbox。
 */
@Configuration(proxyBeanMethods = false)
public class V2SocialConfiguration {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(V2SocialConfiguration.class);

    // ---------------------------------------------------------------- 八个事实仓储

    @Bean
    CommentRepository socialCommentRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqCommentRepository(dsl, cipher);
    }

    @Bean
    CommentPinRepository socialCommentPinRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqCommentPinRepository(dsl);
    }

    @Bean
    ReactionDisplayAdjustmentRepository socialReactionDisplayAdjustmentRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqReactionDisplayAdjustmentRepository(dsl);
    }

    @Bean
    CommentReactionStatsQueryPort socialCommentReactionStatsQuery(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqCommentReactionStatsQuery(dsl);
    }

    @Bean
    CommentPinApplicationService socialCommentPinApplicationService(CommentPinRepository pins,
            CommentRepository comments, ContentAccessQueryPort contents,
            IdempotentCommandRepository idempotency, UnitOfWork unitOfWork, TimeProvider time,
            org.springframework.beans.factory.ObjectProvider<V2Metrics> metrics) {
        CommentPinApplicationService service = new CommentPinApplicationService(
                pins, comments, contents, idempotency, unitOfWork, time);
        service.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return service;
    }

    @Bean
    ReactionDisplayAdjustmentApplicationService socialReactionDisplayAdjustmentApplicationService(
            ReactionDisplayAdjustmentRepository adjustments, ReactionRepository reactions,
            CommentRepository comments, ContentAccessQueryPort contents, UnitOfWork unitOfWork, TimeProvider time,
            org.springframework.beans.factory.ObjectProvider<V2Metrics> metrics) {
        ReactionDisplayAdjustmentApplicationService service = new ReactionDisplayAdjustmentApplicationService(
                adjustments, reactions, comments, contents, unitOfWork, time);
        service.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return service;
    }

    /**
     * 反应仓储以具体类型声明，使端口注入（{@code ReactionRepository}）与具体注入
     * （{@code JooqReactionRepository}）命中的都是这一个实例，不存在第二真源。
     *
     * <p>〔2026-10-13 订正〕本注释原写「收藏夹仓储的构造需要<b>具体</b>反应仓储——条目在收藏夹间
     * 搬移直接操作 reaction 行」，该前提已被删除：{@code FavoriteRepository.moveToFolder} 端口 +
     * jOOQ 实现 + 测试齐备但<b>生产零调用者</b>，且 P2-4 落地<strong>移动语义</strong>后「跨夹移动」
     * 本身不成立——同一内容换夹走的是 {@code favoriteItemInTx} → {@code insertIfNew}（登记新夹时清掉
     * 本人在其它夹里的同目标条目），全程不经过收藏夹仓储。故该能力连同 {@code MOVE_SCAN_LIMIT}
     * 有界扫描、以及只服务于它的 {@code JooqReactionRepository#favoritesInFolder} 一并删除，
     * 本 Bean 不再为它保留具体类型的理由（保留具体类型本身无害：端口注入仍命中同一实例）。
     */
    @Bean
    JooqReactionRepository socialReactionRepository(DSLContext dsl) {
        return new JooqReactionRepository(dsl);
    }

    @Bean
    FavoriteRepository socialFavoriteFolderRepository(DSLContext dsl, TimeProvider time) {
        return new JooqFavoriteFolderRepository(dsl, time);
    }

    @Bean
    FollowRepository socialFollowRepository(DSLContext dsl) {
        return new JooqFollowRepository(dsl);
    }

    @Bean
    ReportRepository socialReportRepository(DSLContext dsl) {
        return new JooqReportRepository(dsl);
    }

    @Bean
    IdempotentNotificationRepository socialNotificationRepository(DSLContext dsl) {
        return new JooqNotificationRepository(dsl);
    }

    @Bean
    ConversationRepository socialConversationRepository(DSLContext dsl) {
        return new JooqConversationRepository(dsl);
    }

    @Bean
    com.feige.v2.social.port.ConversationParticipantPrefRepository socialConversationParticipantPrefRepository(
            DSLContext dsl) {
        return new JooqConversationParticipantPrefRepository(dsl);
    }

    @Bean
    DirectMessageAdminReadPort socialDirectMessageAdminRead(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqDirectMessageAdminReadPort(dsl, cipher);
    }

    @Bean
    com.feige.v2.social.port.DirectMessageFeedbackEvidencePort socialDirectMessageFeedbackEvidencePort(DSLContext dsl) {
        return new JooqDirectMessageFeedbackEvidenceRepository(dsl);
    }

    @Bean
    com.feige.v2.social.application.DirectMessageFeedbackEvidenceService directMessageFeedbackEvidenceService(
            ReportRepository reports, DirectMessageAdminReadPort messages,
            com.feige.v2.social.port.DirectMessageFeedbackEvidencePort links) {
        return new com.feige.v2.social.application.DirectMessageFeedbackEvidenceService(reports, messages, links);
    }

    @Bean
    com.feige.v2.social.application.DirectMessageReportEvidenceService directMessageReportEvidenceService(
            ReportRepository reports, DirectMessageAdminReadPort messages) {
        return new com.feige.v2.social.application.DirectMessageReportEvidenceService(reports, messages);
    }

    @Bean
    com.feige.v2.social.port.DirectMessageReportAccessPort socialDirectMessageReportAccess(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqDirectMessageReportAccess(dsl);
    }

    @Bean
    DirectMessageRepository socialDirectMessageRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqDirectMessageRepository(dsl, cipher);
    }

    /**
     * 社交命令幂等：复用 GLOBAL 表 {@code idempotency_record}（键加 {@code social-cmd:} 前缀隔离），
     * 保留期与 {@link V2InfrastructureConfiguration} 的 identity 幂等日志共用同一配置项——同一张表
     * 的清理口径只允许有一个。
     */
    @Bean
    IdempotentCommandRepository socialIdempotentCommandRepository(DSLContext dsl, AesGcmCipher cipher,
                                                                  TimeProvider time,
                                                                  @Value("${feige.v2.idempotency.retention:7d}")
                                                                  Duration retention,
                                                                  org.springframework.beans.factory.ObjectProvider<V2Metrics> metrics) {
        JooqSocialIdempotentCommandRepository repository =
                new JooqSocialIdempotentCommandRepository(dsl, cipher, time, retention);
        repository.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return repository;
    }

    // ---------------------------------------------------------------- 查询与治理端口

    @Bean
    SocialActorQueryPort socialActorQuery(DSLContext dsl, TimeProvider time) {
        return new JooqSocialActorQuery(dsl, time);
    }

    @Bean
    UserProfilePrivacyPort socialUserProfilePrivacy(DSLContext dsl) {
        return new JooqUserProfilePrivacyAdapter(dsl);
    }

    /**
     * 本人隐私设置（V19 {@code profile_privacy_setting}）：与上面的主页隐私判定端口分列——
     * 一个是"别人对我"的合成结论、一个是"我对外"的设置事实。它同时是私信准入的执行点
     * （{@code DirectMessageApplicationService#open} 必经），因此不是只服务于设置页的旁路存储。
     */
    @Bean
    ProfilePrivacySettingsPort socialProfilePrivacySettings(DSLContext dsl, TimeProvider time) {
        return new JooqProfilePrivacySettingsAdapter(dsl, time);
    }

    /**
     * 举报→内容治理的聚合链桥（A7b，2026-11-15）：治理请求委托 {@code ContentApplicationService.moderate}
     * ——走聚合状态机（CAS + 版本）与完整写侧同步链（缓存失效/搜索镜像/状态事件/作者通知），
     * 替换此前 SQL 直改 {@code content.state} 的 JooqContentModerationAdapter（F10c 旁路缺口）。
     * "同一举报链路"校验保留在桥内；安全事件审计码与旧适配器同一字符串（对账口径不变）。
     * 这里内联构造 {@code JooqAuditTrail}：{@link V2InfrastructureConfiguration} 的 {@code auditTrail}
     * Bean 以 {@code AuditTrailPort} 接口类型声明，按具体类注入命中不了它；而再注册一个
     * {@code JooqAuditTrail} 类型的 Bean 会让 identity 侧按 {@code AuditTrailPort} 注入出现两个候选
     * （NoUniqueBeanDefinitionException）。JooqAuditTrail 无状态（仅 dsl+cipher），两个实例只是
     * 两份相同的指针，不构成第二事实源。
     */
    @Bean
    ContentModerationPort socialContentModeration(
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.content.application.ContentApplicationService> contents,
            ReportRepository reports, DSLContext dsl, AesGcmCipher cipher,
            TimeProvider time) {
        // ObjectProvider 存句柄、调用期解析：构造期注入会与 content 装配的 social 通知依赖
        // （getIfAvailable）构成循环引用（E2E IT 实测），延迟解析即断环。
        return new ReportModerationBridge(contents, reports, new JooqAuditTrail(dsl, cipher), time);
    }

    /**
     * "谁能读这段字节"的唯一真源是 feige-content 的 {@link ContentAccessPolicy}——按类型注入，
     * 等 content 上下文的装配注册该 Bean；在它落地之前本配置 fail-closed（上下文起不来），
     * 绝不在社交侧本地复写策略矩阵。本 Bean 对 {@code content} 表只读。
     */
    @Bean
    ContentAccessQueryPort socialContentAccessQuery(DSLContext dsl, ContentAccessPolicy contentAccessPolicy) {
        return new JooqSocialContentAccessQuery(dsl, contentAccessPolicy);
    }

    /** 通知/私信的摘要出口：脱敏口径复用上面的访问判定，不另起一套。 */
    @Bean
    ContentSummaryQueryPort socialContentSummaryQuery(DSLContext dsl, ContentAccessQueryPort access,
                                                      AesGcmCipher cipher) {
        return new JooqContentSummaryQuery(dsl, access, cipher);
    }

    // ---------------------------------------------------------------- 实时投递

    /**
     * 单实例部署的实时投递（有界队列 + 每会话专用守护线程；慢消费者塞满队列后退离线路径，
     * 不拖住调用方线程）。实例标识每次启动随机生成——令牌属于其它实例时退回
     * {@code OFFLINE_QUEUED}，由上线补发兜底。实现 {@code AutoCloseable}，Spring 停机时自动收尾排空线程。
     *
     * <p>以具体类型声明：WS 会话桥（下行 Bean）要拿它的 {@code instanceId()} 签发路由令牌
     * （JooqReactionRepository 同款口径——端口注入与具体注入命中同一实例）。
     */
    @Bean
    InMemoryRealtimeDelivery socialRealtimeDelivery(TimeProvider time, ObjectProvider<V2Metrics> metrics,
                                                    org.springframework.beans.factory.ObjectProvider<com.feige.v2.social.application.DirectMessageApplicationService> directMessages) {
        InMemoryRealtimeDelivery delivery = new InMemoryRealtimeDelivery(PublicId.random(), time,
                128, metrics.getIfAvailable(V2Metrics::noop));
        // 写失败补发登记（D-B26-004）：连接死亡时投递层回调此口，补记与离线同一条
        // recordUndelivered 补偿。经 ObjectProvider 延迟解析，规避与 DM 服务的环状构造依赖。
        delivery.onDelivered(receipt -> directMessages.ifAvailable(service -> service.markDeliveredFromFanout(receipt)));
        delivery.onUndelivered(receipt -> directMessages.ifAvailable(
                service -> service.recordUndeliveredFromDelivery(receipt)));
        return delivery;
    }

    /**
     * 跨副本聊天扇出（IM 打磨 2026-10-24 R-1）：{@code feige.v2.realtime.fanout=true} 时
     * 端口换装为 Redis pub/sub 装饰器——收件人挂在其它副本时广播 {@code feige.v2.ws.chat}，
     * 各副本订阅侧把落在自己连接表的收件人本地写（并补齐投递事实）；Redis 不可达时降级
     * 离线补发。单副本（默认关）端口直绑本地半区，行为与历史版本一致。
     * 通知扇出订阅器（V2PlatformConfiguration）注入的是具体类型——通知永远只做本地推送，
     * 不经本装饰器（否则通知负载会被当聊天帧二次广播）。
     */
    @Bean
    // 端口注入必须唯一：本地半区 Bean（InMemoryRealtimeDelivery）同样实现了该端口，两个候选并存时
    // 容器无法按类型裁决。扇出开关保证这两个端口 Bean 同时只有一个在场，@Primary 只消歧不改变选择。
    @org.springframework.context.annotation.Primary
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.realtime", name = "fanout", havingValue = "true")
    com.feige.v2.social.port.RealtimeDeliveryPort socialRealtimeDeliveryWithFanout(
            InMemoryRealtimeDelivery local,
            org.springframework.data.redis.core.StringRedisTemplate redis,
            org.springframework.beans.factory.ObjectProvider<V2Metrics> metrics) {
        var publisher = new com.feige.v2.infrastructure.realtime.RedisChatFanoutPublisher(local, redis);
        publisher.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return publisher;
    }

    /** 单副本（默认）：端口直绑本地半区。 */
    @Bean
    @org.springframework.context.annotation.Primary
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.realtime", name = "fanout", havingValue = "false", matchIfMissing = true)
    com.feige.v2.social.port.RealtimeDeliveryPort socialRealtimeDeliverySingleInstance(
            InMemoryRealtimeDelivery local) {
        return local;
    }

    /**
     * 聊天扇出订阅侧（R-1）：与发布侧同开关。每副本订阅 {@code feige.v2.ws.chat}，
     * 收件人落在自己连接表才本地写；本地成功后补记投递事实（delivered_at 真源在连接所在副本）。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.realtime", name = "fanout", havingValue = "true")
    org.springframework.data.redis.listener.RedisMessageListenerContainer redisChatFanoutListenerContainer(
            org.springframework.data.redis.connection.RedisConnectionFactory connectionFactory,
            InMemoryRealtimeDelivery local,
            org.springframework.beans.factory.ObjectProvider<V2Metrics> metrics) {
        org.springframework.data.redis.listener.RedisMessageListenerContainer container =
                new org.springframework.data.redis.listener.RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        var subscriber = new com.feige.v2.infrastructure.realtime.RedisChatFanoutSubscriber(local);
        subscriber.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        container.addMessageListener(subscriber,
                new org.springframework.data.redis.listener.ChannelTopic(
                        com.feige.v2.infrastructure.realtime.RedisChatFanoutPublisher.CHANNEL));
        return container;
    }

    /** 跨副本连接上限（R-1）：与扇出同开关；fail-open 实现，Redis 故障时只受实例级约束。 */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.realtime", name = "fanout", havingValue = "true")
    com.feige.v2.social.port.ChatConnectionLimiter socialChatConnectionLimiter(
            org.springframework.data.redis.core.StringRedisTemplate redis) {
        return new com.feige.v2.infrastructure.realtime.RedisChatConnectionLimiter(redis);
    }

    /**
     * WS 会话网关桥（审计遗留项 A-3 的收口）：把 {@code ChatWebSocketHandler} 依赖的
     * {@code ChatSessionGateway} 适配到投递适配器的 {@code registerSession/unregister}。
     * 未装配本桥时 WS 连接以 1013 拒绝（交付层 fail-closed）；装配后
     * {@code RealtimeDeliveryPort.deliver} 的本地半区才真正命中连接。
     * 令牌 TTL 只覆盖"连接还开着、令牌先过期"的漂移：过期退回离线补发，重连自愈。
     */
    @Bean
    ChatSessionGateway socialChatSessionGateway(InMemoryRealtimeDelivery delivery, TimeProvider time,
                                                @Value("${feige.v2.realtime.route-ttl:24h}") Duration routeTtl) {
        return new WsChatSessionBridge(delivery, time, routeTtl);
    }

    // ---------------------------------------------------------------- compose

    @Bean
    com.feige.v2.social.port.NotificationMuteQueryPort socialNotificationMuteQuery(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqNotificationMuteQueryAdapter(dsl);
    }

    /** 用户拉黑关系仓储（V55）：DM 双向静默守卫 + 拉黑/解除/清单用例的存储半区。 */
    @Bean
    com.feige.v2.social.port.UserBlockRepository socialUserBlockRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqUserBlockRepository(dsl);
    }

    /** 用户限制关系仓储（V68）：DM 收件方向静默过滤 + 限制/解除/清单用例的存储半区。 */
    @Bean
    com.feige.v2.social.port.UserRestrictRepository socialUserRestrictRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqUserRestrictRepository(dsl);
    }

    @Bean
    SocialConfiguration.PortBundle socialPorts(IdempotentNotificationRepository notifications,
                                                CommentRepository comments,
                                                ReactionRepository reactions,
                                                FavoriteRepository favorites,
                                                ReportRepository reports,
                                                FollowRepository follows,
                                                ConversationRepository conversations,
                                                com.feige.v2.social.port.ConversationParticipantPrefRepository prefs,
                                                DirectMessageRepository messages,
                                                ContentAccessQueryPort contentAccess,
                                                ContentSummaryQueryPort contentSummaries,
                                                ContentModerationPort moderation,
                                                SocialActorQueryPort actors,
                                                UserProfilePrivacyPort privacy,
                                                ProfilePrivacySettingsPort profilePrivacy,
                                                com.feige.v2.social.port.UserBlockRepository userBlocks,
                                                com.feige.v2.social.port.UserRestrictRepository userRestricts,
                                                IdempotentCommandRepository idempotency,
                                                RealtimeDeliveryPort realtime,
                                                com.feige.v2.social.port.DomainEventPublisher events,
                                                com.feige.v2.social.port.NotificationMuteQueryPort muteQuery,
                                                com.feige.v2.social.port.SecondhandListingVisibilityPort listingVisibility,
                                                com.feige.v2.social.port.DirectMessageReportAccessPort directMessageReportAccess,
                                                com.feige.v2.social.port.CommentMediaPort commentMedia,
                                                TimeProvider time) {
        return new SocialConfiguration.PortBundle(notifications, comments, reactions, favorites, reports, follows,
                conversations, prefs, messages, contentAccess, contentSummaries, moderation, actors, privacy,
                profilePrivacy, userBlocks, userRestricts, idempotency, realtime, events, muteQuery,
                listingVisibility, directMessageReportAccess, commentMedia, time);
    }

    /**
     * 二手商品可见性闸（V65）：收藏夹 LISTING 目标的读路径直读 secondhand_listing
     * （同租户 + ON_SALE + 未软删）。交易事实只读，写入方仍是交易域。
     */
    @Bean
    com.feige.v2.social.port.SecondhandListingVisibilityPort secondhandListingVisibility(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqSecondhandListingVisibility(dsl);
    }

    /**
     * 评论配图闸（V64）：委托内容上下文的 {@code MediaAccessPort}（同一媒体事实、同一判定）。
     * 存储未装配时注入的拒绝式实现会让"携带配图的评论"如实失败；无配图路径不触碰媒体能力。
     */
    @Bean
    com.feige.v2.social.port.CommentMediaPort commentMediaPort(MediaAccessPort mediaAccess) {
        return new com.feige.v2.infrastructure.db.social.JooqCommentMediaAdapter(mediaAccess);
    }

    /**
     * 论坛设置存储（V52 {@code forum_setting} 单行）：设置中心的持久化半区。
     */
    @Bean
    com.feige.v2.platform.operation.ForumSettingStore forumSettingStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqForumSettingRepository(dsl);
    }

    /**
     * 论坛设置解析服务（B5）：compose 时从注册表默认 + 单行覆盖解析出运行参数——
     * SocialConfiguration 是"只 compose 一次"的架构，设置在组装时读取；管理端保存后
     * 重启（或重新组装）生效，运行时热更留给服务层 Supplier 化的二期。
     */
    @Bean
    com.feige.v2.platform.operation.ForumSettingsService forumSettingsService(
            com.feige.v2.platform.operation.ForumSettingStore store, TimeProvider time) {
        return new com.feige.v2.platform.operation.ForumSettingsService(store, time);
    }

    /**
     * 社交运行参数从设置中心解析（B5）：折叠阈值/撤回窗口/分页大小等 6 键不再钉死在
     * productionDefaults。B5 二期起为供给器语义：每次取值都读 ForumSettingsService 的
     * 当前缓存（admin 保存即失效重读），设置变更<b>热生效</b>，不再需要重启。
     */
    @Bean
    SocialConfiguration socialConfiguration(
            com.feige.v2.platform.operation.ForumSettingsService forumSettings) {
        return new SocialConfiguration(() -> {
            var values = forumSettings.current().values();
            return new SocialOperationSettings(
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_COMMENT_PAGE_SIZE),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_REPLY_PAGE_SIZE),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_REPORT_FOLD_THRESHOLD),
                    com.feige.v2.platform.operation.ForumSettingRegistry.durationMinutes(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_REVOKE_WINDOW_MINUTES),
                    java.time.Duration.ofDays(90),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_UNDELIVERED_FLUSH_BATCH),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_MAX_FOLDERS_PER_USER),
                    // 防注水三键（2026-10-24）：冷却间隔 / 每日上限 / 评论机审开关——
                    // 与上面 6 键同源解析，设置中心保存即热生效。
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_COMMENT_INTERVAL_SECONDS),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_COMMENT_DAILY_LIMIT),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_COMMENT_MACHINE_REVIEW_ENABLED),
                    // 评论/私信总开关（2026-10-28 backlog）：0=关闭评论或私信，命令路径落库前如实拒绝。
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_COMMENTING_ENABLED),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.SOCIAL_DM_ENABLED));
        });
    }

    /** 只 compose 一次：八个服务互持（评论/反应/关注/私信借通知服务发通知，举报收口评论展示，私信按隐私设置判准入）。 */
    @Bean
    SocialConfiguration.SocialServices socialServices(SocialConfiguration configuration,
                                                       SocialConfiguration.PortBundle ports,
                                                       UnitOfWork unitOfWork) {
        return configuration.compose(ports, unitOfWork);
    }

    /**
     * 内容治理申诉用例（W2-I-P1-002 收口）：仓储 + 治理事实端口一次 compose。
     * 裁决后的内容反转编排走 Web 层（social 域不 import feige-content）。
     */
    @Bean
    com.feige.v2.social.application.AppealApplicationService appealApplicationService(
            com.feige.v2.social.port.AppealRepository appealRepository,
            com.feige.v2.social.port.CommentRepository comments,
            com.feige.v2.social.port.ContentAccessQueryPort contentAccess,
            com.feige.v2.social.application.NotificationApplicationService notifications,
            UnitOfWork unitOfWork, TimeProvider time) {
        return new com.feige.v2.social.application.AppealApplicationService(appealRepository, comments,
                contentAccess, notifications, time, unitOfWork);
    }

    @Bean
    com.feige.v2.social.port.AppealRepository appealRepository(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqAppealRepository(dsl);
    }

    @Bean
    NotificationApplicationService socialNotificationApplicationService(
            SocialConfiguration.SocialServices services, ObjectProvider<V2Metrics> metrics,
            com.feige.v2.contracts.access.ActionDecisionPort actions, SocialActorQueryPort actors) {
        NotificationApplicationService service = services.notifications();
        service.setActionDecisions(actions);
        service.setReferenceAccess(viewer -> {
            var reader = actions.forReadPage(viewer.actionActor());
            return notice -> {
                switch (notice.targetType()) {
                    case CONVERSATION -> services.messages().requireHistoryReference(viewer, notice.targetId(), reader);
                    case COMMENT -> {
                        var comment = services.comments().single(viewer, notice.targetId(), reader);
                        if (comment.denied() || !comment.status().visibleToReaders()) {
                            throw com.feige.v2.kernel.error.ErrorCode.CONTENT_VISIBILITY_DENIED.of("评论不可见");
                        }
                    }
                    case USER -> {
                        reader.require(notice.targetId(), null, com.feige.v2.contracts.access.BusinessAction.PROFILE_PUBLIC_READ);
                        if (services.userBlocks().blockedBetween(viewer.activeTenantId(), viewer.actorId(), notice.targetId())
                                || actors.findActor(notice.targetId()).filter(target ->
                                Long.valueOf(viewer.activeTenantId()).equals(target.homeSchoolId())).isEmpty()) {
                            throw com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在");
                        }
                    }
                    default -> {
                        var post = notice.contentId() != null ? notice.contentId()
                                : notice.targetType() == com.feige.v2.social.domain.Notification.NotificationTargetType.CONTENT
                                ? notice.targetId() : null;
                        if (post != null) reader.require(post, null, com.feige.v2.contracts.access.BusinessAction.FORUM_DETAIL);
                    }
                }
            };
        });
        service.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return service;
    }

    @Bean
    CommentApplicationService socialCommentApplicationService(SocialConfiguration.SocialServices services,
                                                              CommentPinApplicationService commentPins,
                                                              CommentReactionStatsQueryPort reactionStats,
                                                              com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
                                                              ObjectProvider<V2Metrics> metrics,
                                                              ObjectProvider<com.feige.v2.social.port.SensitiveWordScanPort> sensitiveWords,
                                                              com.feige.v2.kernel.growth.GrowthEventPort growthEventPort,
                                                              @Value("${feige.v2.security.anon.persona-secret:}")
                                                              String personaSecret) {
        CommentApplicationService service = services.comments();
        service.setCommentPinLifecycle(commentPins);
        service.setCommentReactionStatsQuery(reactionStats);
        service.setActionDecisions(actionDecisions);
        service.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        // 评论机审（2026-10-24 防注水）：与私信共用同一只 JooqSensitiveWordRepository Bean；
        // 未装配（词表能力缺失）时跳过扫描，与内容/私信链降级语义一致。
        service.setSensitiveWordScanPort(sensitiveWords.getIfAvailable());
        service.setGrowthEventPort(growthEventPort);
        // 评论匿名 persona（V138，D9）：与内容侧同一配置键同源，派生全走 kernel 静态口径。
        wireAnonymousPersonaSecret(service, personaSecret);
        return service;
    }

    /**
     * 评论匿名 persona 派生密钥装配（V138，fail-closed；与 {@code V2ContentConfiguration} 同口径）：
     * 未配置（空）→ 注入空字节供给器，匿名评论在写路径显式 {@code CAPABILITY_NOT_CONFIGURED} 拒绝，
     * 非匿名评论不受影响；已配置但弱于 32 字节 → 启动即失败。密钥只进内存供给器，不打日志。
     */
    private static void wireAnonymousPersonaSecret(CommentApplicationService service, String personaSecret) {
        if (personaSecret == null || personaSecret.isBlank()) {
            log.warn("feige.v2.security.anon.persona-secret 未配置：匿名评论将一律显式拒绝（fail-closed），"
                    + "非匿名评论与既有行为不受影响。启用匿名发帖/评论请注入 ANON_PERSONA_SECRET（≥32 字节）。");
            service.setAnonymousPersonaSecretSupplier(() -> new byte[0]);
            return;
        }
        byte[] key = personaSecret.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (key.length < 32) {
            throw new IllegalStateException("V2 启动配置不合规：feige.v2.security.anon.persona-secret "
                    + "至少 32 字节，实际 " + key.length);
        }
        service.setAnonymousPersonaSecretSupplier(() -> key);
    }

    @Bean
    ReactionApplicationService socialReactionApplicationService(SocialConfiguration.SocialServices services,
                                                                com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
                                                                ObjectProvider<V2Metrics> metrics,
                                                                com.feige.v2.kernel.growth.GrowthEventPort growthEventPort) {
        ReactionApplicationService service = services.reactions();
        service.setActionDecisions(actionDecisions);
        service.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        service.setGrowthEventPort(growthEventPort);
        return service;
    }

    @Bean
    FavoriteApplicationService socialFavoriteApplicationService(SocialConfiguration.SocialServices services) {
        return services.favorites();
    }

    @Bean
    ReportApplicationService socialReportApplicationService(SocialConfiguration.SocialServices services) {
        return services.reports();
    }

    @Bean
    FollowApplicationService socialFollowApplicationService(SocialConfiguration.SocialServices services,
                                                            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
                                                            ObjectProvider<V2Metrics> metrics) {
        FollowApplicationService service = services.follows();
        service.setActionDecisions(actionDecisions);
        service.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return service;
    }

    /**
     * 私信敏感词扫描（R-82）：可选接线——{@code JooqSensitiveWordRepository} 同时实现
     * content 与 social 两侧端口，按 social 端口类型注入命中同一个 Bean；未装配（词表能力缺失）
     * 时 {@code getIfAvailable()} 返回 null，发送链跳过扫描、不阻断（与内容链降级语义一致）。
     */
    @Bean
    DirectMessageApplicationService socialDirectMessageApplicationService(
            SocialConfiguration.SocialServices services,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
            ObjectProvider<com.feige.v2.social.port.SensitiveWordScanPort> sensitiveWords,
            com.feige.v2.social.port.ConversationListingLinkPort links,
            com.feige.v2.commerce.application.SecondhandSettingsApplicationService secondhandSettings,
            com.feige.v2.social.port.ConsultationFirstContactRepository firstContactUsage) {
        DirectMessageApplicationService service = services.messages();
        service.setActionDecisions(actionDecisions);
        service.setListingLinks(links);
        service.setSensitiveWordScanPort(sensitiveWords.getIfAvailable());
        var defaults = new DirectMessageApplicationService.ConsultationRatePolicy(0, 0);
        service.setConsultationRates(school -> secondhandSettings.find(school)
                .map(saved -> saved.settings().imRetention())
                .map(im -> new DirectMessageApplicationService.ConsultationRatePolicy(
                        im.consultationFollowUpCooldownSeconds(), im.consultationFirstContactDailyLimit()))
                .orElse(defaults), firstContactUsage);
        return service;
    }

    @Bean
    com.feige.v2.social.port.ConsultationFirstContactRepository consultationFirstContactUsage(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqConsultationFirstContactRepository(dsl);
    }

    @Bean
    ProfilePrivacyApplicationService socialProfilePrivacyApplicationService(
            SocialConfiguration.SocialServices services) {
        return services.profilePrivacy();
    }

    /**
     * 私信治理视角（2026-10-24）：管理员查看指定用户的会话列表与消息正文。读取面纯组合
     * （会话仓储 + 用户查询 + 管理端消息只读端口），理由必填与审计在交付层控制器强制。
     */
    @Bean
    com.feige.v2.social.application.DirectMessageGovernanceService socialDirectMessageGovernanceService(
            ConversationRepository conversations,
            SocialActorQueryPort actors,
            DirectMessageAdminReadPort messages) {
        return new com.feige.v2.social.application.DirectMessageGovernanceService(conversations, actors, messages);
    }

    @Bean
    UserBlockApplicationService socialUserBlockApplicationService(SocialConfiguration.SocialServices services) {
        return services.userBlocks();
    }

    @Bean
    UserRestrictApplicationService socialUserRestrictApplicationService(SocialConfiguration.SocialServices services) {
        return services.userRestricts();
    }
}

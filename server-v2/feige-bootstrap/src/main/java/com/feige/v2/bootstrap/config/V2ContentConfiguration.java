package com.feige.v2.bootstrap.config;

import java.time.Duration;

import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.config.ContentConfiguration;
import com.feige.v2.content.config.ContentPolicyConfiguration;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.content.port.CommentThreadQueryPort;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.content.port.ContentFactRepository;
import com.feige.v2.content.port.ContentRepository;
import com.feige.v2.content.port.DomainEventPublisher;
import com.feige.v2.content.port.IdempotentCommandRepository;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.content.port.NotificationMirrorPort;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.infrastructure.cache.UnconfiguredContentCacheAdapter;
import com.feige.v2.infrastructure.db.content.JooqAuthorQueryAdapter;
import com.feige.v2.infrastructure.db.content.JooqCommentThreadQueryAdapter;
import com.feige.v2.infrastructure.db.content.JooqContentAccessPolicyRepository;
import com.feige.v2.infrastructure.db.content.JooqContentFactRepository;
import com.feige.v2.infrastructure.db.content.JooqContentIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.content.JooqContentNotificationMirrorAdapter;
import com.feige.v2.infrastructure.db.content.JooqContentRepository;
import com.feige.v2.infrastructure.search.MySqlMirrorSearchIndexAdapter;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.infrastructure.storage.UnconfiguredMediaAccessAdapter;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.observability.V2Metrics;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 内容竖切片的装配：八个 jOOQ 适配器 + 三个 fail-closed 桩 +
 * {@link ContentConfiguration#compose} 得到应用服务。
 *
 * <p>本文件是"端口→适配器"的唯一映射处。任何 if/else、任何查询条件、任何可见性判断出现在这里，
 * 都说明业务规则漏到了装配层——装配层没有 ArchUnit 之外的护栏。
 *
 * <p>事件出口不在本文件：{@code contentEvents}（{@code OutboxAppenders.ForContent}）由
 * {@link V2InfrastructureConfiguration} 统一注册，六个上下文共用同一个 Outbox 追加器。
 */
@Configuration(proxyBeanMethods = false)
public class V2ContentConfiguration {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(V2ContentConfiguration.class);

    // ---------------------------------------------------------------- jOOQ 适配器

    /** 正文列是 AES-GCM 密文（匿名作者别名等敏感字段随行加密），仓储内完成加解密，不上溢到应用层。 */
    @Bean
    ContentRepository contentRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqContentRepository(dsl, cipher);
    }

    @Bean
    ContentFactRepository contentFactRepository(DSLContext dsl) {
        return new JooqContentFactRepository(dsl);
    }

    @Bean
    AccessPolicyRepository accessPolicyRepository(DSLContext dsl) {
        return new JooqContentAccessPolicyRepository(dsl);
    }

    /**
     * 匿名别名按 HMAC 精确查找。这里注入的是密码学原语
     * {@code infrastructure.security.HmacIndexer}（Bean {@code hmacIndexerPrimitive}）——
     * 它与身份端口的同名 Bean 不同型（{@code StudentIdentifierIndex} 实现的是 identity 端口），
     * 按类型解析不会歧义；仓储归一化规则（大小写/全角）留在基础设施层，不经过端口。
     */
    @Bean
    AuthorQueryPort authorQueryPort(DSLContext dsl, HmacIndexer pseudonymIndex) {
        return new JooqAuthorQueryAdapter(dsl, pseudonymIndex);
    }

    @Bean
    CommentThreadQueryPort commentThreadQueryPort(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqCommentThreadQueryAdapter(dsl, cipher);
    }

    /**
     * 匿名 persona 存取（V138）：content 行 anon_alias/anon_avatar_key 读写 + 存量行读侧按
     * pseudonymId 确定性派生兜底（D10）。kernel 生成器是纯静态函数（构造器私有、无状态），
     * 适配器不需要生成器实例，只依赖 jOOQ；派生密钥走 {@code contentApplicationService} 装配。
     */
    @Bean
    com.feige.v2.content.port.AnonymousPersonaPort anonymousPersonaPort(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.content.JooqAnonymousPersonaAdapter(dsl);
    }

    /** 写命令幂等事实（content_idempotent_command）：保留期与身份侧幂等日志共用同一配置键。 */
    @Bean
    IdempotentCommandRepository idempotentCommandRepository(DSLContext dsl, AesGcmCipher cipher,
                                                            TimeProvider time,
                                                            @Value("${feige.v2.idempotency.retention:7d}")
                                                            Duration retention,
                                                            ObjectProvider<V2Metrics> metrics) {
        JooqContentIdempotentCommandRepository repository =
                new JooqContentIdempotentCommandRepository(dsl, cipher, time, retention);
        repository.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return repository;
    }

    /** 幂等记录保留期回收调度（论坛 P1-14）：保留期只写不回收会让表无界增长。 */
    @Bean
    com.feige.v2.bootstrap.event.ContentIdempotencyPurgeWorker contentIdempotencyPurgeWorker(
            IdempotentCommandRepository idempotentCommandRepository) {
        return new com.feige.v2.bootstrap.event.ContentIdempotencyPurgeWorker(idempotentCommandRepository);
    }

    @Bean
    NotificationMirrorPort notificationMirrorPort(DSLContext dsl) {
        return new JooqContentNotificationMirrorAdapter(dsl);
    }

    // ---------------------------------------------------------------- fail-closed 桩（未配置 Redis / ES / OSS）
    /**
     * 接了 Redis 时的真缓存（{@code feige.v2.cache.enabled=true}）。
     * 值体是已脱敏投影 + policyVersion + 判定结果，TTL 由 {@code ContentPolicyConfiguration.cacheTtl} 给。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.cache", name = "enabled", havingValue = "true")
    ContentCachePort redisContentCachePort(
            org.springframework.data.redis.core.StringRedisTemplate redis,
            tools.jackson.databind.json.JsonMapper mapper) {
        return new com.feige.v2.infrastructure.cache.RedisContentCacheAdapter(redis, mapper.rebuild().build());
    }

    /**
     * 未开启缓存开关时的拒绝式实现：get/put 显式抛 {@code CAPABILITY_NOT_CONFIGURED}，
     * 与上面的真缓存按 {@code feige.v2.cache.enabled} 严格互补，任何环境恰好一个 Bean。
     *
     * <p>缺省走拒绝式是有意的："配了 Redis 却忘了开开关"会静默变成零缓存，
     * 热点学校的详情/列表全量穿透 MySQL，而监控只看得到"没有报错"。
     * 开关配错必须让请求显式失败。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.cache", name = "enabled", havingValue = "false", matchIfMissing = true)
    ContentCachePort contentCachePort() {
        log.warn("ContentCachePort 使用拒绝式实现：feige.v2.cache.enabled 未开启，"
                + "内容详情/投影读写一律 CAPABILITY_NOT_CONFIGURED(503)。接了 Redis 请打开该开关。");
        return new UnconfiguredContentCacheAdapter();
    }

    /**
     * 内容检索的召回端口：ES 未接入（{@code ES_ENABLED=false}，一等部署形态）时读侧显式降级到
     * MySQL 镜像（{@code search_document_content} 是事实源，写路径先镜像后索引事件），由
     * {@link MySqlMirrorSearchIndexAdapter} 复用平台侧带策略过滤的镜像 SQL 召回——绝不返回
     * 空列表把"没配置"伪装成"搜不到"。ES 接入后由 ES 侧 {@code SearchPort} 承担召回，
     * 镜像退为重建事实源（IndexBuildRun 全量重建）。热度分经 {@code ContentEngagementQuery}
     * 在 upsert 时点算（论坛审查 Phase 2：此前恒 0，分数排序名存实亡）。
     */
    @Bean
    SearchIndexPort searchIndexPort(SearchMirrorStore mirror, org.jooq.DSLContext dsl) {
        return new MySqlMirrorSearchIndexAdapter(mirror,
                new com.feige.v2.infrastructure.db.content.JooqContentEngagementQuery(dsl));
    }

    /**
     * 媒体访问的真实实现：{@code feige.v2.storage.enabled=true} 时生效。只读 {@code media_object}
     * 的持久化事实（归属/可用态/图片 MIME），不需要对象存储连通性——能用它的前提是媒体上传链路
     * 已通（同一开关），否则库里根本没有 APPROVED 行可挂载。
     *
     * <p>删帖级联的退休（{@code retireAfterContentDeletion}）转调媒体应用服务：保留期
     * （{@code retention_until = now + MediaPolicy.retentionPeriod()}）的真源在媒体侧，
     * {@code media_object} 上没有策略列，适配器自己算就是造第二个真源。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.storage", name = "enabled", havingValue = "true")
    MediaAccessPort jooqMediaAccessPort(DSLContext dsl,
                                        com.feige.v2.platform.media.MediaApplicationService media) {
        return new com.feige.v2.infrastructure.storage.JooqMediaAccessAdapter(dsl,
                media::retireAfterContentDeletion);
    }

    /**
     * 媒体上下文与对象存储都未接入时（{@code feige.v2.storage.enabled=false}，缺省）的拒绝式媒体访问：
     * requireAttachableImages/requireUsable/signFor 显式抛错，杜绝"携带从未验收过的媒体引用发布"。
     * 文字帖不受影响——内容侧对空媒体表不触碰该端口。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.storage", name = "enabled", havingValue = "false", matchIfMissing = true)
    MediaAccessPort mediaAccessPort() {
        log.warn("MediaAccessPort 使用拒绝式实现：feige.v2.storage.enabled 未开启，"
                + "内容携带媒体一律 CAPABILITY_NOT_CONFIGURED(503)。接了对象存储请打开该开关。");
        return new UnconfiguredMediaAccessAdapter();
    }

    // ---------------------------------------------------------------- 组装

    /**
     * 内容运行参数从设置中心解析（B5）：页大小/缓存 TTL/摘要长度/分享 TTL 等 7 键不再钉死
     * productionDefaults。B5 二期起为供给器语义：每次取值读 ForumSettingsService 当前缓存，
     * admin 保存即生效，不再需要重启（与 social 侧同语义）。
     */
    @Bean
    java.util.function.Supplier<com.feige.v2.content.config.ContentPolicyConfiguration> contentPolicyConfiguration(
            com.feige.v2.platform.operation.ForumSettingsService forumSettings) {
        return () -> {
            var values = forumSettings.current().values();
            return new com.feige.v2.content.config.ContentPolicyConfiguration(
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_DEFAULT_PAGE_SIZE),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_MAX_PAGE_SIZE),
                    com.feige.v2.platform.operation.ForumSettingRegistry.durationMinutes(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_CACHE_TTL_MINUTES),
                    com.feige.v2.platform.operation.ForumSettingRegistry.durationMinutes(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_LIST_CACHE_TTL_MINUTES),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_SEARCH_EXCERPT_CODE_POINTS),
                    com.feige.v2.platform.operation.ForumSettingRegistry.durationDays(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_DEFAULT_SHARE_TTL_DAYS),
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_COMMENT_PAGE_SIZE),
                    // 发帖机审开关（2026-10-24）：0=跳过微信 msg_sec_check（本地敏感词仍生效、命中照转人工）。
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_MACHINE_REVIEW_ENABLED),
                    // Feed 推荐模式（2026-10-28）：int 档位（0=OFF/1=ON/2=COLD_START）映射为枚举字符串，
                    // 经设置中心热生效。
                    feedRecommendModeName(com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.FEED_RECOMMEND_MODE)),
                    // 发帖总开关（2026-10-28 backlog）：0=关闭发帖，publish/repost 在落库前如实拒绝。
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_POSTING_ENABLED),
                    // 匿名发布开关（V138）：0=拒绝匿名发帖/匿名评论，写路径落库前如实拒绝；默认 1 行为不变。
                    com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_ANONYMOUS_POSTING_ENABLED),
                    // 发帖人工审核 SLA（2026-11-08）：送审时固化 review_due_at，调键只影响之后送审。
                    java.time.Duration.ofHours(com.feige.v2.platform.operation.ForumSettingRegistry.intValue(values,
                            com.feige.v2.platform.operation.ForumSettingRegistry.CONTENT_REVIEW_SLA_HOURS)));
        };
    }

    @Bean
    ContentConfiguration.PortBundle contentPorts(ContentRepository contents,
                                                 ContentFactRepository facts,
                                                 AccessPolicyRepository policies,
                                                 AuthorQueryPort authors,
                                                 CommentThreadQueryPort commentThreads,
                                                 IdempotentCommandRepository idempotency,
                                                 NotificationMirrorPort notifications,
                                                 ContentCachePort cache,
                                                 SearchIndexPort searchIndex,
                                                 MediaAccessPort media,
                                                 DomainEventPublisher events,
                                                 TimeProvider time) {
        return new ContentConfiguration.PortBundle(contents, facts, policies, authors, commentThreads,
                idempotency, notifications, cache, searchIndex, media, events, time);
    }

    /**
     * 只 compose 一次：ContentApplicationService 与 ContentOutletService 必须共享同一份
     * ContentAccessPolicy / ContentCacheKeyFactory，分开各 compose 会造出两把闸门，
     * "写完自己回读"就绕过了写侧的失效逻辑。
     */
    @Bean
    ContentConfiguration.ContentServices contentServices(java.util.function.Supplier<com.feige.v2.content.config.ContentPolicyConfiguration> settings,
                                                         ContentConfiguration.PortBundle ports,
                                                         UnitOfWork unitOfWork,
                                                         ObjectProvider<V2Metrics> metrics) {
        return ContentConfiguration.compose(settings, ports, unitOfWork,
                metrics.getIfAvailable(V2Metrics::noop));
    }

    @Bean
    ContentApplicationService contentApplicationService(ContentConfiguration.ContentServices services,
            com.feige.v2.identity.application.StudentVerificationApplicationService verification,
            com.feige.v2.identity.application.TenantApplicationService tenants,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
            DSLContext dsl,
            com.feige.v2.content.port.TopicQueryPort topicQueryPort,
            com.feige.v2.content.port.PollVoteRepository pollVoteRepository,
            com.feige.v2.content.port.PartyRepository partyRepository,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.content.port.ContentSecurityScanPort> securityScan,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.content.port.SensitiveWordPort> sensitiveWords,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.content.port.ReviewQueueAlertPort> reviewAlerts,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.social.application.NotificationApplicationService> socialNotificationsProvider,
            com.feige.v2.kernel.growth.GrowthEventPort growthEventPort,
            com.feige.v2.content.port.AnonymousPersonaPort anonymousPersonaPort,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.security.anon.persona-secret:}") String personaSecret) {
        ContentApplicationService contents = services.contents();
        contents.setActionDecisions(actionDecisions);
        contents.setScheduledAuthor((actor, school) -> {
            var member = tenants.currentMemberForWrite(actor, school);
            var snapshot = verification.snapshotFor(actor, school);
            return new ContentApplicationService.ScheduledAuthor(member, snapshot.status(), snapshot.verificationSchoolId());
        });
        contents.setTopicQueryPort(topicQueryPort);
        // P2-12 板块可达性端口：发布/转发侧 boardId 存在性+租户+active 校验（幽灵板块收口）。
        // 直接 new 而非 Optional Bean——board 表适配器零外部依赖，装配缺席反而是回归信号。
        contents.setBoardAccessPort(new com.feige.v2.infrastructure.db.platform.JooqBoardAccessAdapter(dsl));
        contents.setPollVoteRepository(pollVoteRepository);
        contents.setPartyRepository(partyRepository);
        // P0-8（2026-11-06）：组局报名通知桥到社交通知域；通知服务缺席（切片装配）= 不打扰。
        com.feige.v2.social.application.NotificationApplicationService socialNotifications =
                socialNotificationsProvider.getIfAvailable();
        if (socialNotifications != null) {
            contents.setPartyNotificationPort(
                    new JooqPartyNotificationBridge(socialNotifications));
        }
        contents.setGrowthEventPort(growthEventPort);
        contents.setAnonymousPersonaPort(anonymousPersonaPort);
        wireAnonymousPersonaSecret(contents, personaSecret);
        // 机审端口缺席（切片装配/显式排除）= 未接入，按"未配置"降级，不阻断上下文启动。
        com.feige.v2.content.port.ContentSecurityScanPort scan = securityScan.getIfAvailable();
        if (scan != null) {
            contents.setSecurityScanPort(scan);
        }
        // 本地敏感词库（V82）：缺席 = 发布链路只走微信机审（纯内容单测切片零感知）。
        com.feige.v2.content.port.SensitiveWordPort words = sensitiveWords.getIfAvailable();
        if (words != null) {
            contents.setSensitiveWordPort(words);
        }
        // 人工审核队列推送（V82）：缺席 = 照常落人工队列，只是管理端收不到即时提醒。
        com.feige.v2.content.port.ReviewQueueAlertPort alerts = reviewAlerts.getIfAvailable();
        if (alerts != null) {
            contents.setReviewQueueAlertPort(alerts);
        }
        return contents;
    }

    /**
     * 匿名 persona 派生密钥装配（V138，fail-closed）：
     * <ul>
     *   <li>未配置（空）→ 注入空字节供给器：匿名发布在写路径显式 CAPABILITY_NOT_CONFIGURED 拒绝，
     *       非匿名发布不受影响——按「未配置的外部能力显式降级或拒绝」，绝不静默发出无 persona 的匿名帖；</li>
     *   <li>已配置但弱于 32 字节 → 启动即失败（与 {@code V2Secrets} 同口径）：弱密钥要等到
     *       第一个匿名帖才炸，等于把故障挪出发布窗口。</li>
     * </ul>
     * 密钥只进内存供给器，不打日志、不进 toString。
     */
    private static void wireAnonymousPersonaSecret(ContentApplicationService contents, String personaSecret) {
        if (personaSecret == null || personaSecret.isBlank()) {
            log.warn("feige.v2.security.anon.persona-secret 未配置：匿名发布将一律显式拒绝（fail-closed），"
                    + "非匿名发布不受影响。启用匿名发帖请注入 ANON_PERSONA_SECRET（≥32 字节）。");
            contents.setAnonymousPersonaSecretSupplier(() -> new byte[0]);
            return;
        }
        byte[] key = personaSecret.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (key.length < 32) {
            throw new IllegalStateException("V2 启动配置不合规：feige.v2.security.anon.persona-secret "
                    + "至少 32 字节，实际 " + key.length);
        }
        contents.setAnonymousPersonaSecretSupplier(() -> key);
    }

    /**
     * 微信内容安全机审（V69）：appid/secret 任一缺失时 available()=false，发布链路按
     * "未配置"显式降级进人工队列；配置齐备后每次发布对文本调 msg_sec_check v2，
     * pass 自动发布、疑似转人工。HTTP 出口与身份侧微信网关同一模式：内联 JdkHttpTransport；
     * openid 绑定仓储缺席（切片装配）时直接不出端口——按"未接入"降级，不阻断上下文启动。
     */
    @Bean
    com.feige.v2.content.port.ContentSecurityScanPort contentSecurityScanPort(
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.identity.port.WechatBindingRepository> wechatBindings,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.identity.wechat.app-id:}") String appId,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.identity.wechat.app-secret:}") String appSecret) {
        com.feige.v2.identity.port.WechatBindingRepository bindings = wechatBindings.getIfAvailable();
        if (bindings == null) {
            return new com.feige.v2.content.port.ContentSecurityScanPort() {
                @Override
                public boolean available() {
                    return false;
                }

                @Override
                public com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scanText(long tenantId, com.feige.v2.kernel.id.PublicId authorId, String text) {
                    return ScanResult.error("wechat-not-configured");
                }
            };
        }
        return new com.feige.v2.infrastructure.content.WxContentSecurityScanner(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(java.time.Duration.ofSeconds(5), false),
                bindings, appId, appSecret);
    }

    /** 定时发布到期扫描（过审持有模型）：多副本重复扫描由 applyScheduledPublish 的 CAS 裁决。 */
    @Bean
    com.feige.v2.bootstrap.event.ContentScheduledPublishDispatcher contentScheduledPublishDispatcher(
            ContentApplicationService contents,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.content.scheduled-publish.batch-size:50}") int batchSize) {
        return new com.feige.v2.bootstrap.event.ContentScheduledPublishDispatcher(
                com.feige.v2.bootstrap.event.ContentScheduledPublishDispatcher.ScheduledPublishes.of(contents),
                batchSize);
    }

    // ---------------------------------------------------------------- 人审超时可观测性

    /**
     * 人审 SLA 超时探针（OBSERVABILITY §3.7 的 Gauge 数据源）。整表聚合、不带租户谓词，
     * 与 {@code EventBacklogProbe} 同口径；超时口径向 {@code ContentReviewSlaSql} 要，
     * 与管理端概况卡片是同一个谓词。
     */
    @Bean
    com.feige.v2.content.port.ContentReviewSlaProbe contentReviewSlaProbe(DSLContext dsl,
            com.feige.v2.kernel.time.TimeProvider time) {
        return new com.feige.v2.infrastructure.db.content.JooqContentReviewSlaProbe(dsl, time);
    }

    @Bean
    com.feige.v2.bootstrap.event.ContentReviewSlaGauges contentReviewSlaGauges(
            com.feige.v2.content.port.ContentReviewSlaProbe probe,
            io.micrometer.core.instrument.MeterRegistry registry) {
        return new com.feige.v2.bootstrap.event.ContentReviewSlaGauges(probe, registry);
    }

    /** 独立 Bean 承载 @Scheduled，便于单测直接调 refresh 而不起调度（同 EventBacklogRefresher）。 */
    @Bean
    ContentReviewSlaRefresher contentReviewSlaRefresher(
            com.feige.v2.bootstrap.event.ContentReviewSlaGauges gauges) {
        return new ContentReviewSlaRefresher(gauges);
    }

    static final class ContentReviewSlaRefresher {

        private final com.feige.v2.bootstrap.event.ContentReviewSlaGauges gauges;

        ContentReviewSlaRefresher(com.feige.v2.bootstrap.event.ContentReviewSlaGauges gauges) {
            this.gauges = java.util.Objects.requireNonNull(gauges, "gauges");
        }

        @org.springframework.scheduling.annotation.Scheduled(
                fixedDelayString = "${feige.v2.content.review-sla.poll-interval:15s}")
        public void refresh() {
            gauges.refresh();
        }
    }

    @Bean
    ContentOutletService contentOutletService(ContentConfiguration.ContentServices services,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
            com.feige.v2.content.port.BlockVisibilityPort blockVisibility,
            com.feige.v2.content.port.TopicQueryPort topicQueryPort,
            com.feige.v2.content.port.PollVoteRepository pollVoteRepository,
            com.feige.v2.content.port.PartyRepository partyRepository,
            com.feige.v2.content.port.AnonymousPersonaPort anonymousPersonaPort,
            com.feige.v2.content.port.ContentStatsQuery contentStatsQuery,
            com.feige.v2.content.port.ContentEngagementStatsQuery contentEngagementStatsQuery,
            com.feige.v2.content.port.ContentViewPort contentViewPort) {
        ContentOutletService outlets = services.outlets();
        outlets.setActionDecisions(actionDecisions);
        // UV/新用户维度（2026-11-06）：独立浏览用户事实的写入与读出同一实现实例。
        outlets.setContentViewPort(contentViewPort);
        outlets.setBlockVisibilityPort(blockVisibility);
        outlets.setTopicQueryPort(topicQueryPort);
        outlets.setPollVoteRepository(pollVoteRepository);
        outlets.setPartyRepository(partyRepository);
        outlets.setAnonymousPersonaPort(anonymousPersonaPort);
        outlets.setStatsQuery(contentStatsQuery);
        outlets.setEngagementStatsQuery(contentEngagementStatsQuery);
        return outlets;
    }

    /** 内容五格计数（V-14）：content_fact / content_comment / content_reaction / content 四源一次聚合。 */
    @Bean
    com.feige.v2.content.port.ContentStatsQuery contentStatsQuery(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.content.JooqContentStatsQuery(dsl);
    }

    @Bean
    com.feige.v2.content.port.ContentEngagementStatsQuery contentEngagementStatsQuery(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.content.JooqContentEngagementStatsQuery(dsl);
    }

    /** 聚合搜索跨域读端口（V124 search_log 写入/热搜聚合 + account/secondhand_listing 只读投影）。 */
    @Bean
    com.feige.v2.content.port.AggregateSearchPort aggregateSearchPort(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.content.JooqAggregateSearchPort(dsl);
    }

    /** 聚合搜索编排（/api/v2/search 三域分组 + /search/hot 近 7 天热搜词）。 */
    @Bean
    com.feige.v2.content.application.AggregateSearchService aggregateSearchService(
            ContentOutletService contentOutletService,
            com.feige.v2.content.port.AggregateSearchPort aggregateSearchPort,
            TimeProvider time) {
        return new com.feige.v2.content.application.AggregateSearchService(
                contentOutletService, aggregateSearchPort, time);
    }

    /** 投票事实（V57）：content_poll_vote 直查；应用服务与出口共享同一实现实例。 */
    @Bean
    com.feige.v2.content.port.PollVoteRepository pollVoteRepository(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.content.JooqPollVoteRepository(dsl);
    }

    /** 组局事实（组局 v1）：content_party / content_party_member 直查；应用服务与出口共享同一实现实例。 */
    @Bean
    com.feige.v2.content.port.PartyRepository partyRepository(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.content.JooqPartyRepository(dsl);
    }

    /** V55 列表出口拉黑过滤：直查 social 的 user_block 表（content 侧只认端口）。 */
    @Bean
    com.feige.v2.content.port.BlockVisibilityPort blockVisibilityPort(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqBlockVisibilityAdapter(dsl);
    }

    /** forum_setting int 档位（0=OFF/1=ON/2=COLD_START）→ ContentPolicyConfiguration 枚举名。 */
    private static String feedRecommendModeName(int mode) {
        return switch (mode) {
            case com.feige.v2.platform.operation.ForumSettingRegistry.FEED_RECOMMEND_MODE_OFF -> "OFF";
            case com.feige.v2.platform.operation.ForumSettingRegistry.FEED_RECOMMEND_MODE_COLD_START -> "COLD_START";
            default -> "ON";
        };
    }

    /**
     * 本地敏感词库（V82）：一个实例同时实现管理面仓储与发布链路缓存读端口——
     * 写路径（加词/启停/删词）在同一实例上失效读取缓存，"本副本加词即时生效"才有意义。
     * 缓存 TTL 可配（缺省 60s）：跨副本失效靠 TTL 收敛，词表低频变更下可接受。
     */
    @Bean
    com.feige.v2.infrastructure.db.content.JooqSensitiveWordRepository sensitiveWordRepository(
            org.jooq.DSLContext dsl,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.content.sensitive-word.cache-ttl:60s}") java.time.Duration cacheTtl) {
        return new com.feige.v2.infrastructure.db.content.JooqSensitiveWordRepository(dsl, cacheTtl);
    }

    /** 敏感词管理用例（V82）：列表/批量添加/启停/删除；审计由交付层控制器登记。 */
    @Bean
    com.feige.v2.content.application.SensitiveWordService sensitiveWordService(
            com.feige.v2.content.port.SensitiveWordRepository sensitiveWordRepository) {
        return new com.feige.v2.content.application.SensitiveWordService(sensitiveWordRepository);
    }

    /** 话题系统 v1 读路径：topic/content_topic 直查 + 复用共享的列表出口。 */
    @Bean
    com.feige.v2.content.application.TopicQueryService topicQueryService(
            com.feige.v2.content.port.TopicQueryPort topicQueryPort,
            ContentOutletService contentOutletService,
            java.util.function.Supplier<com.feige.v2.content.config.ContentPolicyConfiguration> settings) {
        return new com.feige.v2.content.application.TopicQueryService(topicQueryPort,
                contentOutletService, settings);
    }

    @Bean
    com.feige.v2.content.port.TopicQueryPort topicQueryPort(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.content.JooqTopicQueryAdapter(dsl);
    }

    /** UV/新用户维度（V147，2026-11-06）：content_view_user 的 jOOQ 适配器。 */
    @Bean
    com.feige.v2.content.port.ContentViewPort contentViewPort(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.content.JooqContentViewAdapter(dsl);
    }

    /** 交付层需要单独做判定时（如新出口接入检查）只允许复用这份实例，不得自行 new。 */
    @Bean
    ContentAccessPolicy contentAccessPolicy(ContentConfiguration.ContentServices services) {
        return services.access();
    }

    /**
     * 组局报名通知桥（P0-8，2026-11-06）：内容域端口 → 社交通知域 Issuance。
     * 动作 = PARTY_JOIN/PARTY_QUIT（targetType=CONTENT，targetId=组局帖）；
     * eventId 含成员与轮次信息保证弱网重试幂等；route 直连组局帖详情（客户端信任 /v2/ 前缀）。
     */
    static final class JooqPartyNotificationBridge implements com.feige.v2.content.port.PartyNotificationPort {

        private final com.feige.v2.social.application.NotificationApplicationService notifications;

        JooqPartyNotificationBridge(com.feige.v2.social.application.NotificationApplicationService notifications) {
            this.notifications = notifications;
        }

        @Override
        public void onMemberJoined(long tenantId, com.feige.v2.kernel.id.PublicId contentId,
                                   com.feige.v2.kernel.id.PublicId organizerId,
                                   com.feige.v2.kernel.id.PublicId memberId) {
            issue(tenantId, contentId, organizerId, memberId,
                    com.feige.v2.social.domain.Notification.NotificationAction.PARTY_JOIN);
        }

        @Override
        public void onMemberQuit(long tenantId, com.feige.v2.kernel.id.PublicId contentId,
                                 com.feige.v2.kernel.id.PublicId organizerId,
                                 com.feige.v2.kernel.id.PublicId memberId) {
            issue(tenantId, contentId, organizerId, memberId,
                    com.feige.v2.social.domain.Notification.NotificationAction.PARTY_QUIT);
        }

        private void issue(long tenantId, com.feige.v2.kernel.id.PublicId contentId,
                           com.feige.v2.kernel.id.PublicId organizerId,
                           com.feige.v2.kernel.id.PublicId memberId,
                           com.feige.v2.social.domain.Notification.NotificationAction action) {
            notifications.issue(new com.feige.v2.social.application.NotificationApplicationService.Issuance(
                    organizerId, memberId, action,
                    com.feige.v2.social.domain.Notification.NotificationTargetType.CONTENT,
                    contentId, contentId, tenantId,
                    "party." + (action == com.feige.v2.social.domain.Notification.NotificationAction.PARTY_JOIN
                            ? "join" : "quit") + ":" + contentId.value() + ":" + memberId.value(),
                    memberId,
                    String.valueOf(System.currentTimeMillis()),
                    null,
                    "/v2/pages/content-detail/index?id=" + contentId.value()));
        }
    }
}

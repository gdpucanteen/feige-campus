package com.feige.v2.bootstrap.config;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.feige.v2.infrastructure.ai.UnconfiguredAiGatewayAdapter;
import com.feige.v2.infrastructure.db.platform.JooqAdSlotRepository;
import com.feige.v2.infrastructure.db.platform.JooqAdminExportJobRepository;
import com.feige.v2.infrastructure.db.platform.JooqAdminReadGateway;
import com.feige.v2.infrastructure.db.platform.JooqAiRecordStore;
import com.feige.v2.infrastructure.db.platform.JooqAnnouncementRepository;
import com.feige.v2.infrastructure.db.platform.JooqCallbackInboxRepository;
import com.feige.v2.infrastructure.db.platform.JooqContentAccessGateway;
import com.feige.v2.infrastructure.db.platform.JooqContentReportRepository;
import com.feige.v2.infrastructure.db.platform.JooqCourseRatingRepository;
import com.feige.v2.infrastructure.db.platform.JooqCrossTenantReadGateway;
import com.feige.v2.infrastructure.db.platform.JooqCrossTenantRollupGateway;
import com.feige.v2.infrastructure.db.platform.JooqDurableJobRepository;
import com.feige.v2.infrastructure.db.platform.JooqFeedbackTicketRepository;
import com.feige.v2.infrastructure.db.platform.JooqInboxRepository;
import com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository;
import com.feige.v2.infrastructure.db.platform.JooqModerationQueueRepository;
import com.feige.v2.infrastructure.db.platform.JooqNotificationFactGateway;
import com.feige.v2.infrastructure.db.platform.JooqNotificationPreferenceGateway;
import com.feige.v2.infrastructure.db.platform.JooqOperationAuditGateway;
import com.feige.v2.infrastructure.db.platform.JooqPageTemplateRepository;
import com.feige.v2.infrastructure.db.platform.JooqQuestionAccessGateway;
import com.feige.v2.infrastructure.db.platform.JooqQuestionBankRepository;
import com.feige.v2.infrastructure.db.platform.JooqScheduleRepository;
import com.feige.v2.infrastructure.db.platform.JooqSearchBuildRunRepository;
import com.feige.v2.infrastructure.db.platform.JooqSearchMirrorStore;
import com.feige.v2.infrastructure.db.platform.JooqSettlementGateway;
import com.feige.v2.infrastructure.db.platform.JooqStatsCounterGateway;
import com.feige.v2.infrastructure.db.platform.UnconfiguredNotificationChannelAdapter;
import com.feige.v2.infrastructure.mediascan.UnconfiguredVirusScanAdapter;
import com.feige.v2.infrastructure.search.UnavailableSearchAdapter;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.storage.UnconfiguredBlobStorageAdapter;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.platform.ai.AiApplicationService;
import com.feige.v2.platform.ai.AiChargePolicy;
import com.feige.v2.platform.ai.AiGatewayPort;
import com.feige.v2.bootstrap.event.AiRecoveryDispatcher;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.EventReplayService;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.jobs.DurableJobRunner;
import com.feige.v2.platform.operation.ActivityApplicationService;
import com.feige.v2.platform.operation.ActivityCancellationNotifier;
import com.feige.v2.platform.operation.AdminExportJobWorker;
import com.feige.v2.platform.operation.BoardApplicationService;
import com.feige.v2.bootstrap.event.PlatformJobDispatcher;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaModerationApplicationService;
import com.feige.v2.platform.media.MediaPolicy;
import com.feige.v2.platform.moderation.ModerationApplicationService;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.PlatformNotificationInboxService;
import org.springframework.beans.factory.ObjectProvider;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.platform.port.AdSlotRepository;
import com.feige.v2.platform.port.AdminExportJobRepository;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AiRecordStore;
import com.feige.v2.platform.port.AnnouncementRepository;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.ContentReportRepository;
import com.feige.v2.platform.port.CourseRatingRepository;
import com.feige.v2.platform.port.CrossTenantReadGateway;
import com.feige.v2.platform.port.CrossTenantRollupGateway;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.FeedbackTicketRepository;
import com.feige.v2.platform.port.InboxRepository;
import com.feige.v2.platform.port.MediaObjectRepository;
import com.feige.v2.platform.port.ModerationQueueRepository;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.NotificationFactGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.platform.port.OutboxRepository;
import com.feige.v2.platform.port.PageTemplateRepository;
import com.feige.v2.platform.port.QuestionAccessGateway;
import com.feige.v2.platform.port.QuestionBankRepository;
import com.feige.v2.platform.port.ScheduleRepository;
import com.feige.v2.platform.port.SearchBuildRunRepository;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.port.SettlementGateway;
import com.feige.v2.platform.port.StatsCounterGateway;
import com.feige.v2.platform.port.VirusScanGateway;
import com.feige.v2.platform.rating.RatingApplicationService;
import com.feige.v2.platform.schedule.ScheduleApplicationService;
import com.feige.v2.platform.search.SearchApplicationService;
import com.feige.v2.platform.search.SearchPort;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 平台上下文的装配：端口适配器 + 11 个应用服务 + 事件/任务基础设施。
 *
 * <p>这是 V2 最后一个未装配的上下文，也是进程此前起不来的直接原因
 * （{@code V2AdminModerationController} 注入不到 {@code RatingApplicationService}）。
 * 与其它上下文同一约定：本文件只做"端口实现 → 应用服务"的映射，不写任何 if/else、
 * 权限判定或状态迁移——那些漏到装配层就说明领域建模没做完。
 *
 * <p>外部系统一律以降级式或拒绝式桩接入，并在启动日志显式告警，绝不静默返回"看起来成功的空结果"：
 * <ul>
 *   <li>{@link SearchPort} → {@link UnavailableSearchAdapter}：ES 缺席时读路径降级到
 *       {@code search_mirror}（MySQL），检索照常服务用户，来源标记成 MYSQL_MIRROR；</li>
 *   <li>{@link AiGatewayPort} / {@link BlobStorageGateway} / {@link VirusScanGateway} →
 *       可重试故障或 {@code CAPABILITY_NOT_CONFIGURED}：AI 回合失败会触发额度回补，
 *       媒体上传/扫描失败就不产出可用媒体；</li>
 *   <li>三个 {@link NotificationChannelGateway} 渠道各一个桩：渠道缺席只影响"推不推得出去"，
 *       {@code notification_fact} 与偏好仍然完整落库——渠道是投影，不是真相。</li>
 * </ul>
 *
 * <p>{@link JooqSettlementGateway} 是唯一跨上下文的适配器：把 platform 的结算端口委托给
 * money 的 {@code SettlementApplicationService}，因此本配置依赖 {@link V2MoneyConfiguration}
 * 的 Bean（Spring 按依赖图自动排序）。
 */
@Configuration(proxyBeanMethods = false)
public class V2PlatformConfiguration {

    private static final Logger log = LoggerFactory.getLogger(V2PlatformConfiguration.class);

    /** 别名：platform 的端口与其上下文类型同名，按类型注入时靠 Bean 名区分。 */
    private static final String PLATFORM_EVENTS = "platformEvents";

    // ---------------------------------------------------------------- 数据库端口适配器

    @Bean
    ContentAccessGateway contentAccessGateway(DSLContext dsl) {
        return new JooqContentAccessGateway(dsl);
    }

    @Bean
    OperationAuditGateway operationAuditGateway(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqOperationAuditGateway(dsl, cipher);
    }

    @Bean
    ModerationQueueRepository moderationQueueRepository(DSLContext dsl) {
        return new JooqModerationQueueRepository(dsl);
    }

    @Bean
    ContentReportRepository contentReportRepository(DSLContext dsl) {
        return new JooqContentReportRepository(dsl);
    }

    @Bean
    AnnouncementRepository announcementRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqAnnouncementRepository(dsl, cipher);
    }

    @Bean
    AdSlotRepository adSlotRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqAdSlotRepository(dsl, cipher);
    }

    @Bean
    FeedbackTicketRepository feedbackTicketRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqFeedbackTicketRepository(dsl, cipher);
    }

    /** 客户端错误上报仓储（V120 client_error_report；只存不处理的可观测队列）。 */
    @Bean
    com.feige.v2.platform.port.ClientErrorReportRepository clientErrorReportRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqClientErrorReportRepository(dsl);
    }

    @Bean
    PageTemplateRepository pageTemplateRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqPageTemplateRepository(dsl, cipher);
    }

    /**
     * 页面修订保留策略（P2-3）：最新 200 版 ∪ 180 天，跳过被 release 引用的版本。
     * 默认开启；staging 需回退时置 {@code feige.v2.lowcode.revision-purge.enabled=false}。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.lowcode.revision-purge", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    com.feige.v2.bootstrap.event.PageRevisionPurgeWorker pageRevisionPurgeWorker(
            PageTemplateRepository pageTemplateRepository,
            @org.springframework.beans.factory.annotation.Value("${feige.v2.lowcode.revision-purge.keep-latest:200}")
            int keepLatest,
            @org.springframework.beans.factory.annotation.Value("${feige.v2.lowcode.revision-purge.keep-days:180}")
            int keepDays) {
        return new com.feige.v2.bootstrap.event.PageRevisionPurgeWorker(
                pageTemplateRepository, keepLatest, java.time.Duration.ofDays(keepDays));
    }

    @Bean
    StatsCounterGateway statsCounterGateway(DSLContext dsl, Clock clock) {
        return new JooqStatsCounterGateway(dsl, clock);
    }

    @Bean
    CourseRatingRepository courseRatingRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqCourseRatingRepository(dsl, cipher);
    }

    @Bean
    QuestionBankRepository questionBankRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqQuestionBankRepository(dsl, cipher);
    }

    @Bean
    QuestionAccessGateway questionAccessGateway(DSLContext dsl) {
        return new JooqQuestionAccessGateway(dsl);
    }

    @Bean
    ScheduleRepository scheduleRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqScheduleRepository(dsl, cipher);
    }

    @Bean
    MediaObjectRepository mediaObjectRepository(DSLContext dsl) {
        return new JooqMediaObjectRepository(dsl);
    }

    @Bean
    DurableJobRepository durableJobRepository(DSLContext dsl, Clock clock, ObjectProvider<V2Metrics> metrics) {
        JooqDurableJobRepository repository = new JooqDurableJobRepository(dsl, clock);
        // O-03：FAILED 终态行被同键排期复活时必须留下计数（与 money 侧 JooqMoneyDurableJobRepository 同一观测口径）
        repository.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return repository;
    }

    @Bean
    InboxRepository inboxRepository(DSLContext dsl, Clock clock) {
        return new JooqInboxRepository(dsl, clock);
    }

    /** 事件总线积压探针（W5-5）：四条聚合 SQL 喂 Gauge，只读、无租户谓词（平台全局视角）。 */
    @Bean
    com.feige.v2.platform.port.EventBacklogProbe eventBacklogProbe(DSLContext dsl, TimeProvider time,
            DurableJobRepository durableJobRepository) {
        return new com.feige.v2.infrastructure.db.platform.JooqEventBacklogProbe(dsl, time, durableJobRepository);
    }

    /** 供应商回调收件箱（platform 侧）；money 侧另有一份带加密摘要的实现，两者类型不同不冲突。 */
    @Bean
    com.feige.v2.platform.port.CallbackInboxRepository platformCallbackInboxRepository(DSLContext dsl) {
        return new JooqCallbackInboxRepository(dsl);
    }

    @Bean
    SearchMirrorStore searchMirrorStore(DSLContext dsl, Clock clock) {
        return new JooqSearchMirrorStore(dsl, clock);
    }

    @Bean
    SearchBuildRunRepository searchBuildRunRepository(DSLContext dsl) {
        return new JooqSearchBuildRunRepository(dsl);
    }

    @Bean
    AdminReadGateway adminReadGateway(DSLContext dsl) {
        return new JooqAdminReadGateway(dsl);
    }

    @Bean
    com.feige.v2.platform.port.SecondhandOrderReportingGateway secondhandOrderReportingGateway(DSLContext dsl,
            com.feige.v2.commerce.port.IdempotentCommandRepository commands) {
        return new com.feige.v2.infrastructure.db.platform.JooqSecondhandOrderReportingGateway(dsl, commands);
    }

    @Bean
    com.feige.v2.platform.operation.SecondhandOrderReportingService secondhandOrderReportingService(
            com.feige.v2.platform.port.SecondhandOrderReportingGateway reporting,
            AdminAuditService audit, UnitOfWork transactions, TimeProvider time) {
        return new com.feige.v2.platform.operation.SecondhandOrderReportingService(reporting, audit, transactions, time);
    }

    @Bean
    CrossTenantReadGateway crossTenantReadGateway(DSLContext dsl) {
        return new JooqCrossTenantReadGateway(dsl);
    }

    @Bean
    CrossTenantRollupGateway crossTenantRollupGateway(DSLContext dsl, TimeProvider time) {
        return new JooqCrossTenantRollupGateway(dsl, time);
    }

    @Bean
    AdminExportJobRepository adminExportJobRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqAdminExportJobRepository(dsl, cipher);
    }

    @Bean
    com.feige.v2.platform.port.BoardRepository boardRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqBoardRepository(dsl);
    }

    @Bean
    com.feige.v2.platform.port.ActivityRepository activityRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new com.feige.v2.infrastructure.db.platform.JooqActivityRepository(dsl, cipher);
    }

    @Bean
    AiRecordStore aiRecordStore(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqAiRecordStore(dsl, cipher);
    }

    @Bean
    NotificationFactGateway notificationFactGateway(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqNotificationFactGateway(dsl, cipher);
    }

    @Bean
    PlatformNotificationInboxService platformNotificationInboxService(NotificationFactGateway facts,
                                                                       TimeProvider time) {
        return new PlatformNotificationInboxService(facts, time);
    }

    @Bean
    NotificationPreferenceGateway notificationPreferenceGateway(DSLContext dsl, AesGcmCipher cipher, Clock clock) {
        return new JooqNotificationPreferenceGateway(dsl, cipher, clock);
    }

    /**
     * 通知渠道按 kind 的配置端口（V111 {@code notification_channel_config}，GLOBAL）：
     * 订阅消息/服务号模板 ID、跳转路由模板、三路开关。读路径不缓存，管理端改完立即生效。
     */
    @Bean
    com.feige.v2.platform.port.NotificationChannelConfigPort notificationChannelConfigPort(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqNotificationChannelConfigRepository(dsl);
    }

    /**
     * 底部导航配置存储（V107 {@code nav_config} 单行）：管理端管控页的持久化半区。
     */
    @Bean
    com.feige.v2.platform.operation.NavConfigStore navConfigStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqNavConfigRepository(dsl);
    }

    /**
     * 底部导航配置服务（V107）：管理端保存即写库并失效本实例缓存，C 端接口
     * （/api/v2/nav-config）由小程序启动拉取，两端各自回落本地默认。
     */
    @Bean
    com.feige.v2.platform.operation.NavConfigService navConfigService(
            com.feige.v2.platform.operation.NavConfigStore store, TimeProvider time) {
        return new com.feige.v2.platform.operation.NavConfigService(store, time);
    }

    /**
     * 原生页皮肤存储（V160 {@code page_skin_config} 单行）：原生页页面级令牌覆盖。
     */
    @Bean
    com.feige.v2.platform.operation.PageSkinStore pageSkinStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqPageSkinRepository(dsl);
    }

    /**
     * 原生页皮肤服务（V160）：管理端保存即写库并失效本实例缓存，C 端启动/回前台拉取
     * （/api/v2/page-skins）按当前路由套用。
     */
    @Bean
    com.feige.v2.platform.operation.PageSkinService pageSkinService(
            com.feige.v2.platform.operation.PageSkinStore store, TimeProvider time) {
        return new com.feige.v2.platform.operation.PageSkinService(store, time);
    }

    /**
     * 协议/政策文档存储（V109 {@code agreement_document}，GLOBAL）：管理端改写、发布、下线
     * 与 C 端公开读的持久化半区。
     */
    @Bean
    com.feige.v2.platform.operation.AgreementStore agreementStore(DSLContext dsl,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        return new com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository(dsl, unitOfWork);
    }

    /**
     * 协议/政策文档服务（V109）：状态机（DRAFT/PUBLISHED/OFFLINE）守门 + 校验。
     * 审计由交付层控制器在动作成功后经 AdminAuditService 写入。
     */
    @Bean
    com.feige.v2.platform.operation.AgreementService agreementService(
            com.feige.v2.platform.operation.AgreementStore store, TimeProvider time) {
        return new com.feige.v2.platform.operation.AgreementService(store, time);
    }

    @Bean
    com.feige.v2.platform.operation.AgreementActionPolicyStore agreementActionPolicyStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqAgreementActionPolicyRepository(dsl);
    }

    @Bean
    com.feige.v2.platform.operation.AgreementActionPolicyService agreementActionPolicyService(
            com.feige.v2.platform.operation.AgreementActionPolicyStore store,
            com.feige.v2.platform.operation.AgreementService agreements, TimeProvider time) {
        return new com.feige.v2.platform.operation.AgreementActionPolicyService(store, agreements, time);
    }

    @Bean
    com.feige.v2.platform.operation.AgreementPublicationScheduleStore agreementPublicationScheduleStore(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqAgreementPublicationScheduleRepository(dsl);
    }

    @Bean
    com.feige.v2.platform.operation.AgreementPublicationScheduleService agreementPublicationScheduleService(
            com.feige.v2.platform.operation.AgreementService agreements,
            com.feige.v2.platform.operation.AgreementPublicationScheduleStore schedules,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork, TimeProvider time) {
        return new com.feige.v2.platform.operation.AgreementPublicationScheduleService(
                agreements, schedules, unitOfWork, time);
    }

    @Bean
    com.feige.v2.bootstrap.event.AgreementScheduledPublishWorker agreementScheduledPublishWorker(
            com.feige.v2.platform.operation.AgreementPublicationScheduleService schedules, TimeProvider time) {
        return new com.feige.v2.bootstrap.event.AgreementScheduledPublishWorker(schedules, time);
    }

    /** 结算端口桥接：platform 只声明"投递一笔结算命令"，资金事实在 money 上下文落账。 */
    @Bean
    SettlementGateway settlementGateway(SettlementApplicationService settlements,
                                        SettlementRepository settlementRecords) {
        return new JooqSettlementGateway(settlements, settlementRecords);
    }

    // ---------------------------------------------------------------- 外部系统（真适配器 / 拒绝式桩，按能力开关严格互补）

    /**
     * 检索读端口：{@code feige.v2.search.enabled=true} 时注册 ES 真适配器（连接/读超时、
     * 有限重试、熔断、指标在适配器内）；开关为 false 时的降级桩使读路径落到
     * {@code search_mirror}（MySQL），检索照常服务用户，来源标记成 MYSQL_MIRROR。
     * 任何环境恰好一个 Bean——与缓存开关同一条严格互补纪律。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.search", name = "enabled", havingValue = "true")
    SearchPort elasticsearchSearchPort(V2AdapterConfiguration.V2ExternalProperties props,
                                       com.feige.v2.infrastructure.observability.AdapterMetrics metrics) {
        V2AdapterConfiguration.V2ExternalProperties.Search search = props.search();
        log.info("SearchPort 使用 Elasticsearch 真适配器: {}", search.uris());
        return new com.feige.v2.infrastructure.search.ElasticsearchSearchAdapter(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(search.connectTimeout(), search.trustAll()),
                search.uris(), search.indexPrefix(), search.username(), search.password(),
                search.readTimeout(), metrics);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.search", name = "enabled", havingValue = "false", matchIfMissing = true)
    SearchPort searchPort() {
        log.warn("SearchPort 使用降级实现：未接入 Elasticsearch，检索读路径落到 search_mirror（MySQL）");
        return new UnavailableSearchAdapter();
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.storage", name = "enabled", havingValue = "true")
    BlobStorageGateway s3BlobStorageGateway(V2AdapterConfiguration.V2ExternalProperties props,
                                            TimeProvider time,
                                            com.feige.v2.infrastructure.observability.AdapterMetrics metrics) {
        V2AdapterConfiguration.V2ExternalProperties.Storage storage = props.storage();
        log.info("BlobStorageGateway 使用 S3 兼容对象存储: {}", storage.endpoint());
        return new com.feige.v2.infrastructure.storage.S3BlobStorageAdapter(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(storage.connectTimeout(), false),
                storage.endpoint(), storage.region(), storage.bucket(),
                storage.accessKey(), storage.secretKey(), storage.connectTimeout(), storage.readTimeout(),
                time, metrics);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.storage", name = "enabled", havingValue = "false", matchIfMissing = true)
    BlobStorageGateway blobStorageGateway() {
        log.warn("BlobStorageGateway 使用拒绝式实现：未接入对象存储，媒体上传/签名下载一律 CAPABILITY_NOT_CONFIGURED");
        return new UnconfiguredBlobStorageAdapter();
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.virus-scan", name = "enabled", havingValue = "true")
    VirusScanGateway clamAvVirusScanGateway(V2AdapterConfiguration.V2ExternalProperties props) {
        V2AdapterConfiguration.V2ExternalProperties.VirusScan scan = props.virusScan();
        log.info("VirusScanGateway 使用 ClamAV clamd: {}:{}", scan.host(), scan.port());
        return new com.feige.v2.infrastructure.mediascan.ClamAvVirusScanAdapter(
                scan.host(), scan.port(), scan.connectTimeout(), scan.readTimeout());
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.virus-scan", name = "enabled", havingValue = "false", matchIfMissing = true)
    VirusScanGateway virusScanGateway() {
        log.warn("VirusScanGateway 使用拒绝式实现：未接入病毒扫描，媒体在扫描环节显式失败而不是跳过");
        return new UnconfiguredVirusScanAdapter();
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.ai", name = "enabled", havingValue = "true")
    AiGatewayPort httpAiGatewayPort(V2AdapterConfiguration.V2ExternalProperties props) {
        V2AdapterConfiguration.V2ExternalProperties.Ai ai = props.ai();
        log.info("AiGatewayPort 使用 OpenAI 兼容流式网关: {}", ai.baseUrl());
        return new com.feige.v2.infrastructure.ai.HttpAiGatewayAdapter(
                ai.baseUrl(), ai.apiKey(), ai.model(), ai.connectTimeout(), ai.readTimeout());
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.ai", name = "enabled", havingValue = "false", matchIfMissing = true)
    AiGatewayPort aiGatewayPort() {
        log.warn("AiGatewayPort 使用拒绝式实现：未接入 AI 供应商，回合以可重试故障拒绝并触发额度回补");
        return new UnconfiguredAiGatewayAdapter();
    }

    /** WS 渠道经 Redis pub/sub 跨副本扇出（{@code RedisWsNotificationChannelAdapter}）。 */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.websocket", name = "enabled", havingValue = "true")
    NotificationChannelGateway redisWebsocketChannelGateway(
            org.springframework.data.redis.core.StringRedisTemplate redis) {
        return new com.feige.v2.infrastructure.notify.RedisWsNotificationChannelAdapter(redis);
    }

    /**
     * WS 通知扇出的<b>订阅侧</b>（fullaudit-20261006 D-FA-002）：与发布侧同开关——
     * 没有订阅者的发布等于把通知记成「已投递」却无人收到。每副本 pattern 订阅
     * {@code feige.v2.ws.notify.*}，收件人落在本副本连接表才推，其余副本静默忽略。
     * 注入<b>具体类型</b>（IM 打磨 2026-10-24 R-1）：通知只做本地推送——
     * {@code RealtimeDeliveryPort} 在 fanout 开启时是聊天扇出装饰器，经它投递会把通知
     * 负载当聊天帧二次广播到聊天频道。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.websocket", name = "enabled", havingValue = "true")
    org.springframework.data.redis.listener.RedisMessageListenerContainer redisWsNotifyListenerContainer(
            org.springframework.data.redis.connection.RedisConnectionFactory connectionFactory,
            com.feige.v2.infrastructure.realtime.InMemoryRealtimeDelivery realtime) {
        org.springframework.data.redis.listener.RedisMessageListenerContainer container =
                new org.springframework.data.redis.listener.RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(
                new com.feige.v2.infrastructure.notify.RedisWsNotifySubscriber(realtime),
                new org.springframework.data.redis.listener.PatternTopic(
                        com.feige.v2.infrastructure.notify.RedisWsNotificationChannelAdapter.CHANNEL_PREFIX + "*"));
        return container;
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.websocket", name = "enabled", havingValue = "false", matchIfMissing = true)
    NotificationChannelGateway websocketChannelGateway() {
        return new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.WEBSOCKET);
    }

    /** SMS 渠道真适配器：单次投递 + 韧性执行器，重试语义归 durable job（见适配器 javadoc）。 */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.sms", name = "enabled", havingValue = "true")
    NotificationChannelGateway smsHttpChannelAdapter(V2AdapterConfiguration.V2ExternalProperties props,
                                                     com.feige.v2.infrastructure.observability.AdapterMetrics metrics) {
        V2AdapterConfiguration.V2ExternalProperties.Sms sms = props.notification().sms();
        log.info("SMS 渠道使用 HTTP 网关: {}", sms.endpoint());
        return new com.feige.v2.infrastructure.notify.HttpNotificationChannelAdapter.Sms(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(sms.connectTimeout(), false),
                sms.endpoint(), sms.authHeaderName(), sms.authHeaderValue(),
                sms.connectTimeout(), sms.readTimeout(), metrics);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.sms", name = "enabled", havingValue = "false", matchIfMissing = true)
    NotificationChannelGateway smsChannelGateway() {
        return new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.SMS);
    }

    /** PUSH 渠道真适配器：目标设备令牌取服务端签发的 payloadToken。 */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.push", name = "enabled", havingValue = "true")
    NotificationChannelGateway pushHttpChannelAdapter(V2AdapterConfiguration.V2ExternalProperties props,
                                                      com.feige.v2.infrastructure.observability.AdapterMetrics metrics) {
        V2AdapterConfiguration.V2ExternalProperties.Push push = props.notification().push();
        log.info("PUSH 渠道使用 HTTP 网关: {}", push.endpoint());
        return new com.feige.v2.infrastructure.notify.HttpNotificationChannelAdapter.Push(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(push.connectTimeout(), false),
                push.endpoint(), push.authHeaderName(), push.authHeaderValue(),
                push.connectTimeout(), push.readTimeout(), metrics);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.push", name = "enabled", havingValue = "false", matchIfMissing = true)
    NotificationChannelGateway pushChannelGateway() {
        return new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.PUSH);
    }

    /**
     * 微信小程序订阅消息渠道（E1 代码闭环）：模板 ID 从
     * {@code feige.v2.notification.wechat.templates.*} 按 kind 读取。
     *
     * <p>enabled=true 时注册真适配器；未配置模板 ID 的 kind 在投递时抛非重试 ChannelException，
     * 由编排层降级为仅站内信——不伪装成功，不阻塞启动（模板申请是产品侧外部动作，
     * 可灰度：先申请一个模板接一个事件，其余 kind 继续走站内信）。
     *
     * <p>openid 从 {@link com.feige.v2.identity.port.WechatBindingRepository} 查；
     * access_token 复用 {@link com.feige.v2.infrastructure.identity.WxOfficialWechatGateway}
     * （同小程序 appid/secret）。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.wechat", name = "enabled", havingValue = "true")
    NotificationChannelGateway wechatSubscribeChannelGateway(
            V2AdapterConfiguration.V2ExternalProperties props,
            com.feige.v2.infrastructure.observability.AdapterMetrics metrics,
            com.feige.v2.infrastructure.identity.WxOfficialWechatGateway wechatGateway,
            com.feige.v2.identity.port.WechatBindingRepository bindings,
            com.feige.v2.platform.port.NotificationChannelConfigPort channelConfig) {
        V2AdapterConfiguration.V2ExternalProperties.Wechat wechat = props.notification().wechat();
        log.info("微信订阅消息渠道启用：已配置模板 {} 个（DB 渠道配置优先）", wechat.templates().size());
        return new com.feige.v2.infrastructure.notify.WechatSubscribeMessageChannelAdapter(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(wechat.connectTimeout(), false),
                wechatGateway, bindings, wechat.templates(), wechat.defaultPage(),
                wechat.connectTimeout(), wechat.readTimeout(), metrics, channelConfig);
    }

    /**
     * 微信服务号模板消息渠道（V111，{@code cgi-bin/message/template/send}）：
     * 关注服务号后按模板长期下发，支持 miniprogram 跳转（pagepath = delivery.route）。
     * 模板 ID 从 notification_channel_config.official_template_id 按 kind 读取；未配置 fail-closed。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.wechat", name = "enabled", havingValue = "true")
    NotificationChannelGateway wechatOfficialChannelGateway(
            V2AdapterConfiguration.V2ExternalProperties props,
            com.feige.v2.infrastructure.observability.AdapterMetrics metrics,
            com.feige.v2.infrastructure.identity.WxOfficialWechatGateway wechatGateway,
            com.feige.v2.identity.port.WechatBindingRepository bindings,
            com.feige.v2.platform.port.NotificationChannelConfigPort channelConfig,
            @Value("${feige.v2.identity.wechat.app-id:}") String miniprogramAppId) {
        V2AdapterConfiguration.V2ExternalProperties.Wechat wechat = props.notification().wechat();
        log.info("微信服务号模板消息渠道启用：模板 ID 由 notification_channel_config.official_template_id 配置");
        return new com.feige.v2.infrastructure.notify.WechatOfficialTemplateChannelAdapter(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(wechat.connectTimeout(), false),
                wechatGateway, bindings, channelConfig, miniprogramAppId,
                wechat.connectTimeout(), wechat.readTimeout(), metrics);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.wechat", name = "enabled", havingValue = "false", matchIfMissing = true)
    NotificationChannelGateway wechatSubscribeChannelGatewayStub() {
        return new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.WECHAT_SUBSCRIBE);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.notification.wechat", name = "enabled", havingValue = "false", matchIfMissing = true)
    NotificationChannelGateway wechatOfficialChannelGatewayStub() {
        return new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.WECHAT_OFFICIAL);
    }

    // ---------------------------------------------------------------- 应用服务

    @Bean
    SearchApplicationService platformSearchApplicationService(SearchPort port,
                                                              SearchMirrorStore mirror,
                                                              ContentAccessGateway access,
                                                              com.feige.v2.platform.port.DomainEventPublisher events,
                                                              TimeProvider time,
                                                              @Value("${feige.v2.search.index-prefix:feige_v2_content}")
                                                              String indexPrefix,
                                                              org.springframework.beans.factory.ObjectProvider<com.feige.v2.kernel.observability.V2Metrics> metrics) {
        SearchApplicationService service = new SearchApplicationService(port, mirror, access, events, time, indexPrefix);
        service.setMetrics(metrics.getIfAvailable(com.feige.v2.kernel.observability.V2Metrics::noop));
        return service;
    }

    /**
     * 媒体命令幂等适配：委托 identity 的 {@code idempotency_record} 事实表（同表同唯一索引），
     * 平台侧只按自己的端口形状消费（platform 不依赖 identity，类型各说各话、事实只有一份）。
     */
    @Bean
    com.feige.v2.platform.port.MediaIdempotencyLog mediaIdempotencyLog(
            com.feige.v2.identity.port.IdempotentRequestLog idempotentRequestLog) {
        return new com.feige.v2.infrastructure.db.platform.JooqMediaIdempotencyLog(idempotentRequestLog);
    }

    @Bean
    MediaApplicationService mediaApplicationService(MediaObjectRepository media,
                                                    BlobStorageGateway storage,
                                                    VirusScanGateway virusScanner,
                                                    ModerationQueueRepository moderationQueue,
                                                    DurableJobRepository jobs,
                                                    ContentAccessGateway access,
                                                    TimeProvider time,
                                                    com.feige.v2.platform.port.MediaIdempotencyLog mediaIdempotency,
                                                    com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
                                                    ObjectProvider<V2Metrics> metrics,
                                                    org.springframework.beans.factory.ObjectProvider<
                                                            com.feige.v2.platform.port.MediaMachineScanPort> machineScan,
                                                    com.feige.v2.platform.operation.ForumSettingsService forumSettings,
                                                    ObjectProvider<com.feige.v2.social.application.CommentApplicationService> comments,
                                                    ObjectProvider<com.feige.v2.social.port.ContentAccessQueryPort> posts,
                                                    com.feige.v2.contracts.access.ActionDecisionPort actions) {
        MediaApplicationService service = new MediaApplicationService(media, storage, virusScanner, moderationQueue,
                jobs, access, MediaPolicy.defaults(), time, mediaIdempotency, unitOfWork);
        service.setForumUploadAccess(actor -> actions.require(actor, null, null,
                com.feige.v2.contracts.access.BusinessAction.FORUM_POST_ATTACHMENT));
        service.setForumAccess((viewer, mediaId, targetId, comment) -> {
            if (comment) {
                var view = comments.getObject().single(viewer, targetId);
                return !view.denied() && view.status().visibleToReaders() && view.mediaIds().contains(mediaId);
            }
            actions.require(viewer.actionActor(), targetId, null, com.feige.v2.contracts.access.BusinessAction.FORUM_DETAIL);
            return posts.getObject().decideRead(viewer, targetId).allowed();
        });
        service.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        // 图片机审端口缺席（切片装配/显式排除）= 未接入，按"未配置"降级，不阻断上下文启动。
        com.feige.v2.platform.port.MediaMachineScanPort scan = machineScan.getIfAvailable();
        if (scan != null) {
            service.setMediaMachineScanPort(scan);
        }
        // 媒体图片机审开关（CP-04）：每次请求热读设置中心，admin 保存即生效（与发帖机审开关同语义）。
        service.setMediaMachineReviewEnabled(() ->
                com.feige.v2.platform.operation.ForumSettingRegistry.intValue(
                        forumSettings.current().values(),
                        com.feige.v2.platform.operation.ForumSettingRegistry.MEDIA_MACHINE_REVIEW_ENABLED) == 1);
        return service;
    }

    /**
     * 微信图片机审（CP-04）：imgSecCheck 同步通道。凭据与文本链 msg_sec_check 是同一对
     * app-id/app-secret（imgSecCheck 不需要 openid，无需绑定仓储）；任一缺失时 available()=false，
     * 媒体受理链路按"未配置"显式降级进人工审核队列。HTTP 出口与文本机审同一模式：内联 JdkHttpTransport。
     */
    @Bean
    com.feige.v2.platform.port.MediaMachineScanPort mediaMachineScanPort(
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.identity.wechat.app-id:}") String appId,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.identity.wechat.app-secret:}") String appSecret) {
        return new com.feige.v2.infrastructure.content.WxMediaContentSecurityScanner(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(java.time.Duration.ofSeconds(5), false),
                appId, appSecret);
    }

    /**
     * 媒体回收循环（P2-35）。
     *
     * <p>{@code MediaApplicationService#reclaimExpired} 与仓储谓词一直都在、单测也覆盖，
     * 唯独没有生产调用方——{@code retire()} 标了 {@code deleted_at} 与承诺的 {@code retention_until}，
     * 到期后没人来删，回收站永不真正清空（行与对象存储字节永久留存）。注册这个 Bean 把它接进
     * {@code @EnableScheduling} 的调度循环。
     */
    @Bean
    com.feige.v2.bootstrap.event.MediaReclaimWorker mediaReclaimWorker(MediaApplicationService media) {
        return new com.feige.v2.bootstrap.event.MediaReclaimWorker(media);
    }

    @Bean
    ModerationApplicationService moderationApplicationService(ModerationQueueRepository queue,
                                                              ContentReportRepository reports,
                                                              com.feige.v2.platform.port.DomainEventPublisher events,
                                                              OperationAuditGateway audit,
                                                              TimeProvider time) {
        return new ModerationApplicationService(queue, reports, events, audit, time);
    }

    /**
     * 媒体审核台桥接服务（P0-4 接入层收尾）。
     *
     * <p>它是 P0-4 的<b>缺失那一环</b>：队列写入（{@code MediaApplicationService}）与队列决策
     * （{@code ModerationApplicationService}）与媒体回写（{@code MediaApplicationService#applyModerationResult}）
     * 三处一直都在，唯独没有把它们串起来的调用者——媒体恒停在 PENDING，证据策略设为 REQUIRED
     * 时取货/送达 100% 阻断。注册这个 Bean 之后，{@code V2AdminMediaModerationController} 才有可注入的依赖。
     */
    @Bean
    MediaModerationApplicationService mediaModerationApplicationService(
            ModerationApplicationService moderation, MediaApplicationService media) {
        return new MediaModerationApplicationService(moderation, media);
    }

    @Bean
    OperationApplicationService operationApplicationService(AnnouncementRepository announcements,
                                                            AdSlotRepository adSlots,
                                                            FeedbackTicketRepository feedback,
                                                            ContentAccessGateway access,
                                                            OperationAuditGateway audit,
                                                            com.feige.v2.platform.port.DomainEventPublisher events,
                                                            TimeProvider time, UnitOfWork unitOfWork,
                                                            NotificationFactGateway notificationFacts,
                                                            com.feige.v2.platform.port.FeedbackFollowUpRepository followUps,
                                                            com.feige.v2.identity.application.AdminPermissionService permissions) {
        return new OperationApplicationService(announcements, adSlots, feedback, access, audit, events, time,
                unitOfWork, notificationFacts, followUps,
                (school, member) -> !permissions.eligibleMembers(school, "feedback.manage", "", null, member, 1).isEmpty());
    }

    @Bean
    PagePublisher pagePublisher(PageTemplateRepository pages,
                                com.feige.v2.platform.port.DomainEventPublisher events,
                                TimeProvider time,
                                UnitOfWork unitOfWork, com.feige.v2.platform.operation.AgreementService agreements) {
        return new PagePublisher(pages, events, time, unitOfWork,
                key -> agreements.findPublishedSummary(key).isPresent());
    }

    @Bean
    AdminAuditService adminAuditService(OperationAuditGateway audit, TimeProvider time) {
        return new AdminAuditService(audit, time);
    }

    /** 管理端审批单仓储（V129）：复核与执行的 CAS 条件写在 SQL 里，见 {@code ApprovalRepository}。 */
    @Bean
    com.feige.v2.platform.port.ApprovalRepository approvalRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqApprovalRepository(dsl);
    }

    /** 审批中心用例（V129）：申请/复核/带审批执行强操作，审批消费与业务动作同一事务。 */
    @Bean
    com.feige.v2.platform.operation.ApprovalApplicationService approvalApplicationService(
            com.feige.v2.platform.port.ApprovalRepository approvals, AdminAuditService adminAudit,
            UnitOfWork unitOfWork, TimeProvider time,
            com.feige.v2.bootstrap.event.ApprovalReviewNotifier approvalReviewNotifier,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings) {
        com.feige.v2.platform.operation.ApprovalApplicationService service =
                new com.feige.v2.platform.operation.ApprovalApplicationService(approvals, adminAudit,
                        unitOfWork, time, approvalReviewNotifier);
        // 双人复核金额门槛（money.dualApprovalThresholdMinor）：热读 forum_setting，0=任何金额都双人复核；
        // 分级创建时定格，调门槛只对之后创建的单生效，不回改在途单。
        service.setDualApprovalThresholdMinor(() -> {
            Object value = forumSettings.current().values()
                    .get(com.feige.v2.platform.operation.ForumSettingRegistry.MONEY_DUAL_APPROVAL_THRESHOLD_MINOR);
            return value == null
                    ? com.feige.v2.platform.operation.ApprovalRequest.DUAL_APPROVAL_THRESHOLD_MINOR
                    : ((Number) value).longValue();
        });
        return service;
    }

    /**
     * 审批到达提醒（V141）：把待复核事实写成复核人的站内平台通知，读者是管理端控制台的
     * 平台通知收件箱（{@code GET /api/v2/notifications/platform}）与小程序本人收件箱。
     * 收件人解析在装配层，因为 {@code feige-platform} 看不见 {@code tenant_membership}。
     */
    @Bean
    com.feige.v2.bootstrap.event.ApprovalReviewNotifier approvalReviewNotifier(
            com.feige.v2.platform.notification.NotificationApplicationService notifications,
            com.feige.v2.identity.port.TenantMembershipRepository memberships,
            com.feige.v2.platform.port.NotificationChannelConfigPort channelConfig) {
        return new com.feige.v2.bootstrap.event.ApprovalReviewNotifier(notifications, memberships,
                channelConfig);
    }

    /** 客户端错误上报服务（V120）：校验+软限流+脱敏落库；管理端浏览/标记已处理。 */
    @Bean
    com.feige.v2.platform.operation.ClientErrorReportService clientErrorReportService(
            com.feige.v2.platform.port.ClientErrorReportRepository repository,
            AdminAuditService audit,
            TimeProvider time) {
        return new com.feige.v2.platform.operation.ClientErrorReportService(repository, audit, time);
    }

    @Bean
    AdminQueryService adminQueryService(AdminReadGateway read,
                                        CrossTenantReadGateway crossTenant,
                                        CrossTenantRollupGateway crossTenantRollup,
                                        AdminExportJobRepository exports,
                                        OperationAuditGateway audit,
                                        TimeProvider time) {
        return new AdminQueryService(read, crossTenant, crossTenantRollup, exports, audit, time);
    }

    @Bean
    BoardApplicationService boardApplicationService(com.feige.v2.platform.port.BoardRepository boards,
                                                    OperationAuditGateway audit,
                                                    TimeProvider time) {
        return new BoardApplicationService(boards, audit, time);
    }

    @Bean
    ActivityApplicationService activityApplicationService(com.feige.v2.platform.port.ActivityRepository activities,
                                                          OperationAuditGateway audit,
                                                          TimeProvider time,
                                                          com.feige.v2.platform.media.MediaApplicationService media,
                                                          com.feige.v2.contracts.access.ActionDecisionPort actions) {
        var service = new ActivityApplicationService(activities, audit, time, media);
        service.setActionDecisions(actions);
        return service;
    }

    /** 活动结算封账（V161）：状态 CAS + 报名计数快照 + 审计，由控制器放进同一事务。 */
    @Bean
    com.feige.v2.platform.operation.ActivitySettlementApplicationService activitySettlementApplicationService(
            com.feige.v2.platform.port.ActivityRepository activities,
            com.feige.v2.platform.port.ActivitySignupRepository signups,
            OperationAuditGateway audit,
            TimeProvider time) {
        return new com.feige.v2.platform.operation.ActivitySettlementApplicationService(activities, signups, audit, time);
    }

    /** 活动取消后给报名人发站内/微信通知（V160）；不参与取消事务，由控制器 afterCommit 调用。 */
    @Bean
    ActivityCancellationNotifier activityCancellationNotifier(NotificationApplicationService notifications) {
        return new ActivityCancellationNotifier(notifications);
    }

    /**
     * 活动报名仓储（V94）。占座裁决是一条单行条件 UPDATE，见端口注释——
     * 不要在这里换成"服务层先 count 再 insert"的任何变体。
     */
    @Bean
    com.feige.v2.platform.port.ActivitySignupRepository activitySignupRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqActivitySignupRepository(dsl);
    }

    @Bean
    com.feige.v2.platform.operation.ActivitySignupApplicationService activitySignupApplicationService(
            com.feige.v2.platform.port.ActivityRepository activities,
            com.feige.v2.platform.port.ActivitySignupRepository signups,
            OperationAuditGateway audit,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
            TimeProvider time,
            com.feige.v2.contracts.access.ActionDecisionPort actions) {
        var service = new com.feige.v2.platform.operation.ActivitySignupApplicationService(activities, signups, audit,
                unitOfWork, time);
        service.setActionDecisions(actions);
        return service;
    }

    /**
     * 活动过期清扫器：把报名已截止的活动从 OPEN/FULL 落到 CLOSED（V94）。
     *
     * <p>没有它，"过期仍显示报名中"就修不干净——只在报名入口拦"已截止"只解决写侧，
     * 读侧（列表/详情）看到的仍是 OPEN。多副本重复扫描由 SQL 的
     * {@code state IN ('OPEN','FULL')} 谓词裁决，后到的副本改不到同一行。
     *
     * <p>独立 Bean 承载 {@code @Scheduled}，便于单测直接调 {@code sweep()} 而不起调度
     * （同 {@code ContentReviewSlaRefresher}）。
     */
    @Bean
    ActivityExpiredSweeper activityExpiredSweeper(
            com.feige.v2.platform.operation.ActivitySignupApplicationService signups,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.platform.activity.expired-sweep.batch-size:200}") int batchSize) {
        return new ActivityExpiredSweeper(signups, batchSize);
    }

    static final class ActivityExpiredSweeper {

        private static final org.slf4j.Logger log =
                org.slf4j.LoggerFactory.getLogger(ActivityExpiredSweeper.class);

        private final com.feige.v2.platform.operation.ActivitySignupApplicationService signups;
        private final int batchSize;

        ActivityExpiredSweeper(com.feige.v2.platform.operation.ActivitySignupApplicationService signups,
                              int batchSize) {
            this.signups = java.util.Objects.requireNonNull(signups, "signups");
            this.batchSize = batchSize;
        }

        @org.springframework.scheduling.annotation.Scheduled(
                fixedDelayString = "${feige.v2.platform.activity.expired-sweep.poll-interval:60s}")
        public void sweep() {
            try {
                int closed = signups.closeExpired(batchSize);
                if (closed > 0) {
                    log.info("活动过期清扫：{} 条 OPEN/FULL 落到 CLOSED", closed);
                }
                int expiredHolds = signups.expirePendingPayments(batchSize);
                if (expiredHolds > 0) {
                    log.info("活动锁座清扫：{} 条 PENDING_PAYMENT 超时落到 EXPIRED（座位已释放）", expiredHolds);
                }
            } catch (RuntimeException ex) {
                // 清扫失败不能拖垮调度线程（同 EventBacklogRefresher 的做法）：下一轮重试，
                // 状态没改就是没改，不谎报已收敛
                log.warn("活动过期清扫失败，下一轮重试", ex);
            }
        }
    }

    /**
     * 管理端导出 worker：把 admin_export_job 的 QUEUED→RUNNING→SUCCEEDED/FAILED 状态机跑完，
     * 产物写对象存储、下载地址带 TTL；对象存储未配置（fail-closed 适配器）时任务 FAILED 并点名
     * 原因，绝不假装成功。参数走 {@code feige.v2.admin.export.*}，缺省与
     * {@code AdminQueryService.EXPORT_URL_TTL} 的 30 分钟口径一致。
     */
    @Bean
    AdminExportJobWorker adminExportJobWorker(AdminExportJobRepository exports,
                                              AdminReadGateway read,
                                              BlobStorageGateway storage,
                                              TimeProvider time,
                                              @Value("${feige.v2.admin.export.batch-size:500}") int batchSize,
                                              @Value("${feige.v2.admin.export.url-ttl:30m}") Duration urlTtl,
                                              @Value("${feige.v2.admin.export.stale-after:30m}") Duration staleAfter,
                                              @Value("${feige.v2.admin.export.max-batch-attempts:3}") int maxBatchAttempts) {
        return new AdminExportJobWorker(exports, read, storage, time, batchSize, urlTtl, staleAfter,
                maxBatchAttempts);
    }

    @Bean
    RatingApplicationService ratingApplicationService(CourseRatingRepository ratings,
                                                      QuestionBankRepository questions,
                                                      ScheduleRepository schedule,
                                                      StatsCounterGateway stats,
                                                      ContentReportRepository reports,
                                                      ContentAccessGateway access,
                                                      QuestionAccessGateway questionAccess,
                                                      TimeProvider time) {
        return new RatingApplicationService(ratings, questions, schedule, stats, reports, access, questionAccess, time);
    }

    @Bean
    ScheduleApplicationService scheduleApplicationService(ScheduleRepository schedule,
                                                          MediaApplicationService media,
                                                          TimeProvider time,
                                                          UnitOfWork unitOfWork) {
        return new ScheduleApplicationService(schedule, media, time, unitOfWork);
    }

    @Bean
    NotificationApplicationService platformNotificationApplicationService(NotificationFactGateway facts,
                                                                          NotificationPreferenceGateway preferences,
                                                                          ContentAccessGateway access,
                                                                          DurableJobRepository jobs,
                                                                          TimeProvider time,
                                                                          List<NotificationChannelGateway> channels,
                                                                          ObjectProvider<com.feige.v2.social.application.NotificationApplicationService> social,
                                                                          ObjectProvider<com.feige.v2.identity.application.StudentVerificationApplicationService> identities,
                                                                          com.feige.v2.commerce.port.SecondhandGlobalSettingRepository secondhandSettings) {
        var service = new NotificationApplicationService(facts, preferences, access, jobs, time, channels,
                (tenantId, now) -> secondhandSettings.find(tenantId)
                        .flatMap(saved -> saved.settings().operational().marketingQuietHours().resumeAt(now)));
        service.setReferenceProjection(fact -> {
            if (fact.kind() == null || !fact.kind().startsWith("SOCIAL")) return fact;
            if (com.feige.v2.kernel.id.PublicId.isValid(fact.sourceEventId())) {
                var identity = identities.getObject().snapshotFor(fact.recipientId(), fact.tenantId());
                var viewer = new com.feige.v2.contracts.access.ViewerAccess(fact.recipientId(),
                        com.feige.v2.contracts.tenant.ActorRole.STUDENT, fact.tenantId(), identity.status(),
                        identity.verificationSchoolId(), identity.policyVersion());
                try {
                    var original = social.getObject().viewFor(viewer, com.feige.v2.kernel.id.PublicId.parse(fact.sourceEventId()));
                    if (original.allowed()) return fact;
                } catch (com.feige.v2.kernel.error.V2Exception ex) {
                    if (ex.errorCode().httpStatus() != 404 && ex.errorCode().httpStatus() != 403) throw ex;
                }
            }
            String placeholder = com.feige.v2.contracts.access.AccessDecision.MASKED_EXCERPT;
            return fact.maskedAs(placeholder, placeholder);
        });
        return service;
    }

    @Bean
    AiApplicationService aiApplicationService(AiRecordStore store,
                                              AiGatewayPort gateway,
                                              SettlementGateway settlement,
                                              SearchApplicationService search,
                                              ContentAccessGateway access,
                                              com.feige.v2.platform.port.DomainEventPublisher events,
                                              TimeProvider time,
                                              ObjectProvider<V2Metrics> metrics) {
        AiApplicationService service = new AiApplicationService(store, gateway, settlement, search, access, events,
                time, AiChargePolicy.defaults());
        service.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return service;
    }

    @Bean
    AiRecoveryDispatcher aiRecoveryDispatcher(AiApplicationService service,
                                              TimeProvider time,
                                              @Value("${feige.v2.ai.recovery.stale-after:10m}") Duration staleAfter,
                                              @Value("${feige.v2.ai.recovery.batch-size:100}") int batchSize,
                                              @Value("${feige.v2.ai.recovery.worker-id:}") String workerId) {
        return new AiRecoveryDispatcher(service, time, staleAfter, batchSize, workerId);
    }

    // ---------------------------------------------------------------- 事件与任务基础设施

    @Bean
    EventReplayService eventReplayService(OutboxRepository outbox) {
        return new EventReplayService(outbox);
    }

    @Bean
    InboxConsumerTemplate inboxConsumerTemplate(InboxRepository inbox,
                                                com.feige.v2.platform.port.DeadLetterRepository deadLetters,
                                                TimeProvider time,
                                                EventBusMetrics eventBusMetrics,
                                                @Value("${feige.v2.events.inbox.max-attempts:5}") int maxAttempts) {
        return new InboxConsumerTemplate(inbox, deadLetters, time, maxAttempts, eventBusMetrics);
    }

    /**
     * 任务平台执行骨架。租约/退避来自 {@code feige.v2.events.jobs.*}；每个 {@code job_type}
     * 的业务处理器由所属上下文在消费者侧登记，本装配不猜有哪些任务要跑。
     */
    @Bean
    DurableJobRunner durableJobRunner(DurableJobRepository jobs,
                                       TimeProvider time,
                                       @Value("${feige.v2.events.jobs.lease:60s}") Duration lease,
                                       @Value("${feige.v2.events.jobs.backoff:30s}") Duration backoff,
                                       ObjectProvider<V2Metrics> metrics) {
        DurableJobRunner runner = new DurableJobRunner(jobs, time, lease, backoff);
        runner.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return runner;
    }

    /**
     * 平台任务消费循环：只登记<b>确有用例出口</b>的类型（HANDOFF §15.5.4 的收口）。
     * notification.channelRetry（重建投递 → retryChannel）与 notification.quietHoursRelease
     * （V-02：免打扰到点按键内渠道清单真正外呼）都有完整出口；media.transcode /
     * media.virusScanRetry 有排产路径但执行出口随 Task 10（OSS/渠道）落地，dispatcher 构造时
     * 会点名 WARN，这些类型留在队列里可数，绝不领进来假装跑过。
     */
    @Bean
    PlatformJobDispatcher platformJobDispatcher(DurableJobRunner runner,
                                                NotificationApplicationService notifications,
                                                @Value("${feige.v2.events.jobs.worker-id:}") String configuredWorkerId,
                                                @Value("${feige.v2.events.jobs.batch-size:20}") int batchSize) {
        String workerId = configuredWorkerId == null || configuredWorkerId.isBlank()
                ? "platform-job-" + java.util.UUID.randomUUID().toString().substring(0, 8)
                : configuredWorkerId.trim();
        Map<String, DurableJobRunner.JobHandler> handlers = Map.of(
                NotificationApplicationService.JOB_NOTIFY_RETRY,
                job -> {
                    if (!notifications.retryFromJob(job.businessKey())) {
                        // 渠道仍失败：抛回执行器按退避把同一行转 RETRY、预算耗尽落 FAILED（可告警）。
                        // 不在这里自排同键新任务——本行还 RUNNING 时 INSERT 必撞唯一键；也不得
                        // done(false) 结单——那是把失败伪装成成功。退避与预算统一归 DurableJobRunner。
                        throw new IllegalStateException(
                                "通知渠道重试仍失败，按退避重试 businessKey=" + job.businessKey());
                    }
                    return DurableJobRunner.Progress.done(1);
                },
                NotificationApplicationService.JOB_NOTIFY_QUIET,
                job -> DurableJobRunner.Progress.done(
                        notifications.releaseQuietHoursFromJob(job.businessKey())));
        return new PlatformJobDispatcher(runner, workerId, batchSize, handlers,
                List.of(MediaApplicationService.JOB_TRANSCODE, MediaApplicationService.JOB_SCAN_RETRY));
    }

    /**
     * 管理端导出 worker 的调度壳：执行 QUEUED、回收陈旧 RUNNING、转存过期产物。
     * worker-id 与平台任务同一套配置语义（多副本必须互异，留空随机兜底）。
     */
    @Bean
    com.feige.v2.bootstrap.event.AdminExportJobDispatcher adminExportJobDispatcher(
            AdminExportJobWorker worker,
            @Value("${feige.v2.events.jobs.worker-id:}") String configuredWorkerId,
            @Value("${feige.v2.admin.export.batch-size:500}") int batchSize) {
        String workerId = configuredWorkerId == null || configuredWorkerId.isBlank()
                ? "admin-export-" + java.util.UUID.randomUUID().toString().substring(0, 8)
                : configuredWorkerId.trim();
        return new com.feige.v2.bootstrap.event.AdminExportJobDispatcher(worker, workerId, batchSize);
    }

    // ---------------------------------------------------------------- 运营推送（V126）

    /** {@code admin_push_task} 仓储（V126，GLOBAL）。 */
    @Bean
    com.feige.v2.platform.port.AdminPushTaskRepository adminPushTaskRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqAdminPushTaskRepository(dsl);
    }

    /** 推送目标枚举（account LEFT JOIN user_points：按学校/活跃度分层分批游标读）。 */
    @Bean
    com.feige.v2.platform.port.AdminPushTargetGateway adminPushTargetGateway(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqAdminPushTargetGateway(dsl);
    }

    /** 推送应用服务：创建（dryRun 预览）/ 历史列表 / 详情统计。 */
    @Bean
    com.feige.v2.platform.push.AdminPushApplicationService adminPushApplicationService(
            com.feige.v2.platform.port.AdminPushTaskRepository tasks,
            com.feige.v2.platform.port.AdminPushTargetGateway targets,
            TimeProvider time) {
        return new com.feige.v2.platform.push.AdminPushApplicationService(tasks, targets, time);
    }

    /**
     * 推送异步分发 worker：PENDING 任务逐收件人走既有通知编排（站内信必达，外部通道
     * 按开关/授权尽力而为），如实累计 delivered/skipped/failed。
     */
    @Bean
    com.feige.v2.platform.push.AdminPushTaskWorker adminPushTaskWorker(
            com.feige.v2.platform.port.AdminPushTaskRepository tasks,
            com.feige.v2.platform.port.AdminPushTargetGateway targets,
            NotificationApplicationService notifications,
            NotificationPreferenceGateway preferences,
            NotificationFactGateway facts,
            TimeProvider time,
            @Value("${feige.v2.admin.push.batch-size:200}") int batchSize,
            @Value("${feige.v2.admin.push.stale-after:30m}") Duration staleAfter) {
        return new com.feige.v2.platform.push.AdminPushTaskWorker(tasks, targets, notifications,
                preferences, facts, time, batchSize, staleAfter);
    }

    /** 推送 worker 的调度壳：执行 PENDING、回收崩溃遗留的 RUNNING（与导出调度同纪律）。 */
    @Bean
    com.feige.v2.bootstrap.event.AdminPushTaskDispatcher adminPushTaskDispatcher(
            com.feige.v2.platform.push.AdminPushTaskWorker worker,
            @Value("${feige.v2.events.jobs.worker-id:}") String configuredWorkerId,
            @Value("${feige.v2.admin.push.batch-size:200}") int batchSize) {
        String workerId = configuredWorkerId == null || configuredWorkerId.isBlank()
                ? "admin-push-" + java.util.UUID.randomUUID().toString().substring(0, 8)
                : configuredWorkerId.trim();
        return new com.feige.v2.bootstrap.event.AdminPushTaskDispatcher(worker, workerId, batchSize);
    }

    /** 布尔结果 → 行数：重试成功与否是 handler 唯一能如实上报的事实。 */
    // ---------------------------------------------------------------- 平台客服联系方式（V137）

    /**
     * 平台客服联系方式存储（V137 {@code platform_contact_config} 单行）：管理端
     * 「客服联系方式」页的持久化半区。配置只存媒体 UUID，签名 URL 由端上按需换取。
     */
    @Bean
    com.feige.v2.platform.operation.PlatformContactConfigStore platformContactConfigStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.platform.JooqPlatformContactConfigRepository(dsl);
    }

    /**
     * 平台客服联系方式服务（V137）：管理端保存即写库并失效本实例缓存；C 端
     * （/api/v2/contact-support，匿名可达）由帮助页「微信客服」入口拉取，
     * 未配置时端上 fail-closed 隐藏入口。
     */
    @Bean
    com.feige.v2.platform.operation.PlatformContactConfigService platformContactConfigService(
            com.feige.v2.platform.operation.PlatformContactConfigStore store, TimeProvider time) {
        return new com.feige.v2.platform.operation.PlatformContactConfigService(store, time);
    }
}

package com.feige.v2.bootstrap.config;

import java.time.Duration;

import com.feige.v2.bootstrap.event.CommerceSettlementWorker;
import com.feige.v2.bootstrap.event.CommerceTimeoutDispatcher;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.ContactDirectoryPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandDisputeRepository;
import com.feige.v2.commerce.port.ErrandEvidenceMediaPort;
import com.feige.v2.commerce.port.ErrandEvidenceRepository;
import com.feige.v2.commerce.port.ErrandLocationRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandPhoneWindowRepository;
import com.feige.v2.commerce.port.ErrandReceiptCodeRepository;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.ReceiptCodeCodec;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.infrastructure.db.commerce.AesGcmReceiptDisplayCipher;
import com.feige.v2.infrastructure.db.commerce.BcryptReceiptCodeCodec;
import com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier;
import com.feige.v2.infrastructure.db.commerce.JooqContactDirectory;
import com.feige.v2.infrastructure.db.commerce.JooqErrandDisputeRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandFulfillmentConfigRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandEvidenceMedia;
import com.feige.v2.infrastructure.db.commerce.JooqErrandEvidenceRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandLocationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandPhoneWindowRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandReceiptCodeRepository;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.commerce.JooqOrderNumberAllocator;
import com.feige.v2.infrastructure.db.commerce.JooqPaymentQuery;
import com.feige.v2.infrastructure.db.commerce.JooqReservationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderDocumentRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility;
import com.feige.v2.infrastructure.db.commerce.JooqRiderProfileRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSettlementCommandQueue;
import com.feige.v2.infrastructure.db.commerce.JooqStateMoveAudit;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 交易竖切片的装配：十三个 jOOQ 适配器 + {@link CommerceConfiguration#compose} 得到四个用例入口。
 *
 * <p>本文件是"端口→适配器"的唯一映射处，只允许出现构造适配器的代码。
 * Bean 方法名一律带 {@code commerce} 前缀：{@code commerce.port.IdempotentCommandRepository} 与
 * {@code money.port.IdempotentCommandRepository} 是两个不同端口，但默认 Bean 名都是方法名——
 * 两边若都叫 {@code idempotentCommandRepository}，Spring 在禁用覆盖时会因重名直接拒绝刷新上下文。
 *
 * <p>资金域零依赖：{@link JooqPaymentQuery} 直读同库的资金事实表（只读复核），
 * {@link JooqSettlementCommandQueue} 只写 {@code commerce_settlement_command} 队列表由资金侧消费——
 * 交易域不需要 money 模块的任何 Bean，先于资金装配上线也不会断。
 */
@Configuration(proxyBeanMethods = false)
public class V2CommerceConfiguration {

    /** 默认系统执行者：跨重启稳定，使"timeout:AUTO_CONFIRM"类审计可归因到同一服务账号；生产可用配置覆写。 */
    static final String DEFAULT_SYSTEM_OPERATOR_ID = "01988880-8888-7000-8000-0000000000c0";

    @Bean
    SecondhandOrderRepository commerceSecondhandOrderRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqSecondhandOrderRepository(dsl, cipher);
    }

    /** 商品正文（{@code description_ciphertext}）与订单仲裁案同一把 AES 密钥、各自的 AAD 绑定行身份。 */
    @Bean
    SecondhandListingRepository commerceSecondhandListingRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqSecondhandListingRepository(dsl, cipher);
    }

    @Bean
    ErrandOrderRepository commerceErrandOrderRepository(DSLContext dsl) {
        return new JooqErrandOrderRepository(dsl);
    }

    /** 跑腿阶段证据（V37）：归属/策略校验在应用服务，这里只管隔离与落库。 */
    @Bean
    ErrandEvidenceRepository commerceErrandEvidenceRepository(DSLContext dsl) {
        return new JooqErrandEvidenceRepository(dsl);
    }

    /** 证据媒体资格判定直读 media_object：交易域不复制审核/隔离规则。 */
    @Bean
    ErrandEvidenceMediaPort commerceErrandEvidenceMedia(DSLContext dsl) {
        return new JooqErrandEvidenceMedia(dsl);
    }

    /** 定位轨迹：updated_at 需要时钟（业务事实取自轨迹自身）。 */
    @Bean
    ErrandLocationRepository commerceErrandLocationRepository(DSLContext dsl, TimeProvider time) {
        return new JooqErrandLocationRepository(dsl, time);
    }

    @Bean
    ErrandReceiptCodeRepository commerceErrandReceiptCodeRepository(DSLContext dsl) {
        return new JooqErrandReceiptCodeRepository(dsl);
    }

    /** 四位码搜索空间小，必须口令哈希（BCrypt）而不是裸摘要；强度用 Spring Security 缺省。 */
    @Bean
    ReceiptCodeCodec commerceReceiptCodeCodec() {
        return new BcryptReceiptCodeCodec();
    }

    /** 展示密文 AAD 绑订单；实现直接就是 PortBundle 声明的 ErrandReceiptServiceCipher。 */
    @Bean
    CommerceConfiguration.PortBundle.ErrandReceiptServiceCipher commerceReceiptDisplayCipher(
            AesGcmCipher cipher) {
        return new AesGcmReceiptDisplayCipher(cipher);
    }

    @Bean
    ErrandDisputeRepository commerceErrandDisputeRepository(DSLContext dsl) {
        return new JooqErrandDisputeRepository(dsl);
    }

    @Bean
    ErrandPhoneWindowRepository commerceErrandPhoneWindowRepository(DSLContext dsl) {
        return new JooqErrandPhoneWindowRepository(dsl);
    }

    /** 配置版本链仓储（E08）：发布不覆盖历史行，回滚 = 以历史 payload 发布新版本。 */
    @Bean
    com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository commerceErrandFulfillmentConfigRepository(
            DSLContext dsl) {
        return new JooqErrandFulfillmentConfigRepository(dsl);
    }

    /** 分层 SLA 救援任务仓储（6.2）：同单同类型唯一，重复告警不重复建任务。 */
    @Bean
    com.feige.v2.commerce.port.ErrandSlaTaskRepository commerceErrandSlaTaskRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandSlaTaskRepository(dsl);
    }

    /** 风险误判申诉仓储（6.4）：一单一申诉，翻案后不得重复申诉。 */
    @Bean
    com.feige.v2.commerce.port.ErrandRiskAppealRepository commerceErrandRiskAppealRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandRiskAppealRepository(dsl);
    }

    /** 校园服务区域仓储（6.1）：同校同区唯一，接单/履约服务范围判据的读路径。 */
    @Bean
    com.feige.v2.commerce.port.ErrandCampusZoneRepository commerceErrandCampusZoneRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandCampusZoneRepository(dsl);
    }

    /** 骑手中转交接仓储（6.1）：同单同发起骑手只一条 OPEN，承接确认走 CAS。 */
    @Bean
    com.feige.v2.commerce.port.ErrandHandoffRepository commerceErrandHandoffRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandHandoffRepository(dsl);
    }

    /** 联系方式目录（手机号解密/脱敏）：跑腿联系方式窗口与后续 IM 能力的唯一号码出口。 */
    @Bean
    ContactDirectoryPort commerceContactDirectory(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqContactDirectory(dsl, cipher);
    }

    @Bean
    RiderProfileRepository commerceRiderProfileRepository(DSLContext dsl) {
        return new JooqRiderProfileRepository(dsl);
    }

    @Bean
    RiderDocumentRepository commerceRiderDocumentRepository(DSLContext dsl) {
        return new JooqRiderDocumentRepository(dsl);
    }

    /**
     * 预约 TTL 只能来自 {@code policy.timeouts().reservationWindow()}：另配一个数会出现
     * "订单还在待支付、库存先被释放"的超卖窗口，所以这里依赖 {@link CommercePolicy} Bean 而不是 @Value。
     */
    @Bean
    ReservationRepository commerceReservationRepository(DSLContext dsl, TimeProvider time,
                                                        CommercePolicy policy) {
        return new JooqReservationRepository(dsl, time, policy.timeouts().reservationWindow());
    }

    @Bean
    IdempotentCommandRepository commerceIdempotentCommandRepository(DSLContext dsl) {
        return new JooqIdempotentCommandRepository(dsl);
    }

    @Bean
    SettlementCommandPort commerceSettlementCommandQueue(DSLContext dsl, TimeProvider time) {
        return new JooqSettlementCommandQueue(dsl, time);
    }

    /** 只读复核资金事实（同库 jOOQ 直读），不接受"通知即事实"。 */
    @Bean
    PaymentQueryPort commercePaymentQuery(DSLContext dsl) {
        return new JooqPaymentQuery(dsl);
    }

    @Bean
    RiderEligibilityPort commerceRiderEligibility(DSLContext dsl, TimeProvider time,
                                                  @Value("${feige.v2.commerce.rider.max-distance-meters:5000}") int maxDistanceMeters,
                                                  @Value("${feige.v2.commerce.rider.daily-accepted-quota:20}") int dailyAcceptedQuota) {
        return new JooqRiderEligibility(dsl, time, maxDistanceMeters, dailyAcceptedQuota);
    }

    @Bean
    NotificationPort commerceNotifier(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqCommerceNotifier(dsl, cipher);
    }

    @Bean
    OrderNumberGenerator commerceOrderNumberAllocator(DSLContext dsl, TimeProvider time) {
        return new JooqOrderNumberAllocator(dsl, time);
    }

    @Bean
    AuditTrailPort commerceStateMoveAudit(DSLContext dsl) {
        return new JooqStateMoveAudit(dsl);
    }

    @Bean
    CommerceConfiguration.PortBundle commercePorts(SecondhandOrderRepository secondhandOrders,
                                                   SecondhandListingRepository secondhandListings,
                                                   ErrandOrderRepository errandOrders,
                                                   ErrandEvidenceRepository errandEvidence,
                                                   ErrandEvidenceMediaPort errandEvidenceMedia,
                                                   ErrandLocationRepository errandLocations,
                                                   ErrandReceiptCodeRepository errandReceiptCodes,
                                                   ReceiptCodeCodec receiptCodeCodec,
                                                   CommerceConfiguration.PortBundle.ErrandReceiptServiceCipher receiptDisplayCipher,
                                                   ErrandDisputeRepository errandDisputes,
                                                   ErrandPhoneWindowRepository errandPhoneWindows,
                                                   ReservationRepository reservations,
                                                   SettlementCommandPort settlements,
                                                   PaymentQueryPort payments,
                                                   RiderEligibilityPort riderEligibility,
                                                   RiderProfileRepository riderProfiles,
                                                   RiderDocumentRepository riderDocuments,
                                                   NotificationPort notifications,
                                                   IdempotentCommandRepository idempotency,
                                                   DomainEventPublisher events,
                                                   AuditTrailPort audit,
                                                   OrderNumberGenerator identifiers,
                                                   TimeProvider time) {
        // events 由 V2InfrastructureConfiguration 的 commerceEvents（OutboxAppenders.ForCommerce）提供。
        return new CommerceConfiguration.PortBundle(secondhandOrders, secondhandListings, errandOrders,
                errandEvidence, errandEvidenceMedia, errandLocations, errandReceiptCodes, receiptCodeCodec,
                receiptDisplayCipher, errandDisputes, errandPhoneWindows,
                reservations, settlements, payments, riderEligibility, riderProfiles, riderDocuments,
                notifications, idempotency, events, audit, identifiers, time);
    }

    /**
     * 生产口径的费率/时限；{@code system-operator-id} 是超时任务与回执消费的署名身份，
     * 缺省用固定服务账号而不是每次启动随机——审计要能回答"这次自动确认是谁干的"。
     */
    @Bean
    CommerceConfiguration commerceConfiguration(
            @Value("${feige.v2.commerce.system-operator-id:" + DEFAULT_SYSTEM_OPERATOR_ID + "}") String systemOperatorId) {
        PublicId operator;
        try {
            operator = PublicId.parse(systemOperatorId.trim());
        } catch (IllegalArgumentException malformed) {
            throw new IllegalArgumentException(
                    "feige.v2.commerce.system-operator-id 必须是 UUID: " + systemOperatorId, malformed);
        }
        return CommerceConfiguration.productionDefaults(operator);
    }

    @Bean
    CommercePolicy commercePolicy(CommerceConfiguration configuration) {
        return configuration.policy();
    }

    /** 只 compose 一次：拆开各 compose 会得到两套幂等仓储与订单号发生器，重复放款要到并发才暴露。 */
    @Bean
    CommerceConfiguration.CommerceServices commerceServices(CommerceConfiguration configuration,
                                                            CommerceConfiguration.PortBundle ports,
                                                            UnitOfWork unitOfWork,
                                                            ErrandCampusZoneService campusZones,
                                                            @Value("${feige.v2.errand.rider-terms-version:"
                                                                    + CommerceConfiguration.DEFAULT_RIDER_TERMS_VERSION
                                                                    + "}") String riderTermsVersion) {
        CommerceConfiguration.CommerceServices services = configuration.compose(ports, unitOfWork,
                riderTermsVersion);
        // 校园服务区域闸（6.1）后置注入：compose 出口只有一个 errands 实例，注入即对全部接单入口生效；
        // 与 zone/handoff 服务共享同一批端口单例（见下方两个 @Bean 的构造注释）。
        services.errands().setCampusZoneService(campusZones);
        return services;
    }

    @Bean
    TradeApplicationService tradeApplicationService(CommerceConfiguration.CommerceServices services) {
        return services.trades();
    }

    @Bean
    ErrandApplicationService errandApplicationService(CommerceConfiguration.CommerceServices services) {
        return services.errands();
    }

    /** 履约子服务从同一 compose 出口取，保证与 ErrandApplicationService 共享同一批端口实例。 */
    @Bean
    com.feige.v2.commerce.application.ErrandEvidenceService errandEvidenceService(
            CommerceConfiguration.CommerceServices services) {
        return services.evidence();
    }

    @Bean
    com.feige.v2.commerce.application.ErrandLocationService errandLocationService(
            CommerceConfiguration.CommerceServices services) {
        return services.location();
    }

    @Bean
    com.feige.v2.commerce.application.ErrandReceiptCodeService errandReceiptCodeService(
            CommerceConfiguration.CommerceServices services) {
        return services.receiptCodes();
    }

    /**
     * 联系方式窗口服务不进 {@code compose}（二手链不需要它），直接从端口构造：
     * 与 {@code commerceErrandOrderRepository}/{@code commerceContactDirectory} 同一批单例端口，
     * 避免出现第二套仓储实例。
     */
    @Bean
    com.feige.v2.commerce.application.ErrandContactService errandContactService(
            ErrandOrderRepository errandOrders, ContactDirectoryPort contactDirectory, TimeProvider time) {
        return new com.feige.v2.commerce.application.ErrandContactService(errandOrders, contactDirectory, time);
    }

    /** 配置中心服务（E08）：草稿/发布/回滚版本链；payload 规则经 ErrandFulfillmentPolicy 构造校验兜底。 */
    @Bean
    com.feige.v2.commerce.application.ErrandFulfillmentConfigService errandFulfillmentConfigService(
            com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository configs, TimeProvider time,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        return new com.feige.v2.commerce.application.ErrandFulfillmentConfigService(configs, time, unitOfWork);
    }

    /**
     * 分层 SLA 救援 + 风险申诉服务（6.2/6.4）：不进 {@code compose}（二手链不需要它），
     * 直接从两个端口构造，与上面两个仓储 Bean 同一批单例。
     */
    @Bean
    com.feige.v2.commerce.application.ErrandSlaTaskService errandSlaTaskService(
            com.feige.v2.commerce.port.ErrandSlaTaskRepository slaTasks,
            com.feige.v2.commerce.port.ErrandRiskAppealRepository riskAppeals, TimeProvider time,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        return new com.feige.v2.commerce.application.ErrandSlaTaskService(slaTasks, riskAppeals, time,
                unitOfWork);
    }

    /**
     * 校园服务区域服务（6.1）：不进 {@code compose}（写面只在管理端），直接从端口构造；
     * 生产接单闸的注入点在上方 {@code commerceServices}（compose 之后 set 进 errands）。
     */
    @Bean
    com.feige.v2.commerce.application.ErrandCampusZoneService errandCampusZoneService(
            com.feige.v2.commerce.port.ErrandCampusZoneRepository campusZones, TimeProvider time,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        return new com.feige.v2.commerce.application.ErrandCampusZoneService(campusZones, time, unitOfWork);
    }

    /**
     * 骑手中转交接服务（6.1）：与 {@code commerceErrandOrderRepository}/{@code commerceStateMoveAudit}
     * 同一批单例端口；订单换人的聚合落账按 transferTo 授权口径以系统执行者代行。
     */
    @Bean
    com.feige.v2.commerce.application.ErrandHandoffService errandHandoffService(
            com.feige.v2.commerce.port.ErrandHandoffRepository handoffs,
            com.feige.v2.commerce.port.ErrandOrderRepository errandOrders,
            AuditTrailPort audit, CommercePolicy policy, TimeProvider time,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        return new com.feige.v2.commerce.application.ErrandHandoffService(handoffs, errandOrders, audit,
                policy.systemOperatorId(), time, unitOfWork);
    }

    @Bean
    SecondhandListingApplicationService secondhandListingApplicationService(
            CommerceConfiguration.CommerceServices services) {
        return services.listings();
    }

    @Bean
    RiderApplicationService riderApplicationService(CommerceConfiguration.CommerceServices services) {
        return services.riders();
    }

    /**
     * 超时任务调度器：把 {@code dueTimeouts/applyTimeout} 接进 {@code @EnableScheduling} 的调度循环。
     * 在此之前超时用例没有生产调用方——未付款单永不关单、库存永不释放、退款永不自动审核。
     */
    @Bean
    CommerceTimeoutDispatcher commerceTimeoutDispatcher(TradeApplicationService trades,
                                                        ErrandApplicationService errands,
                                                        @Value("${feige.v2.commerce.timeout.batch-size:50}")
                                                        int batchSize) {
        return new CommerceTimeoutDispatcher(CommerceTimeoutDispatcher.TradeTimeouts.of(trades),
                CommerceTimeoutDispatcher.ErrandTimeouts.of(errands), batchSize);
    }

    /**
     * 结算命令 worker：轮询 {@code commerce_settlement_command} → 资金域出账 → 回执推进订单。
     * 在此之前命令队列只有写入方——放款/退款命令永远 PENDING，担保资金卡死在平台户。
     * {@link com.feige.v2.platform.port.SettlementGateway} 由 V2PlatformConfiguration 装配，
     * 是 platform→money 的唯一跨上下文结算通道。
     */
    @Bean
    CommerceSettlementWorker commerceSettlementWorker(SettlementCommandPort settlements,
                                                      com.feige.v2.platform.port.SettlementGateway settlementGateway,
                                                      TradeApplicationService trades,
                                                      ErrandApplicationService errands,
                                                      @Value("${feige.v2.commerce.settlement.batch-size:20}")
                                                      int batchSize) {
        return new CommerceSettlementWorker(settlements, settlementGateway,
                CommerceSettlementWorker.SecondhandSettlementReceipts.of(trades),
                CommerceSettlementWorker.ErrandSettlementReceipts.of(errands), batchSize);
    }
}

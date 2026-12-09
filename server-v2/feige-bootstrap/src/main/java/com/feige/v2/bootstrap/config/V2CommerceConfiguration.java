package com.feige.v2.bootstrap.config;

import java.time.Duration;

import com.feige.v2.bootstrap.event.CommerceSettlementWorker;
import com.feige.v2.bootstrap.event.CommerceTimeoutDispatcher;
import com.feige.v2.bootstrap.event.SecondhandCampaignReminderWorker;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandMembershipApplicationService;
import com.feige.v2.commerce.application.SecondhandOrderImageRetentionService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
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
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandCampaignReminderRepository;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandLegacyRepublishPort;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.commerce.port.TimeoutFailureLedger;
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
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandLegacyRepublishRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderImageRetentionRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSettlementCommandQueue;
import com.feige.v2.infrastructure.db.commerce.JooqStateMoveAudit;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.HmacIndexer;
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
 * <p>订单交易域不直接依赖资金域：{@link JooqPaymentQuery} 只读复核同库资金事实，
 * {@link JooqSettlementCommandQueue} 只写由资金侧消费的命令队列。专题补贴的复式账务通过单独端口在本装配层
 * 连接资金账本服务，避免 commerce 领域模块反向依赖 money。
 */
@Configuration(proxyBeanMethods = false)
public class V2CommerceConfiguration {

    @Bean
    com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort commerceSecondhandCampaignSubsidyAccounting(
            com.feige.v2.money.application.LedgerApplicationService ledger) {
        return new com.feige.v2.infrastructure.db.commerce.LedgerSecondhandCampaignSubsidyAccounting(ledger);
    }

    @Bean
    com.feige.v2.commerce.port.ErrandActionReceiptRepository commerceErrandActionReceiptRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandActionReceiptRepository(dsl);
    }

    @Bean
    com.feige.v2.commerce.port.ErrandImpactReadPort errandImpactReadPort(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandImpactReadPort(dsl);
    }

    @Bean
    com.feige.v2.commerce.port.AdminErrandFinanceReadPort adminErrandFinanceReadPort(
            DSLContext dsl, com.feige.v2.kernel.pagination.CursorCodec cursors, TimeProvider time) {
        return new com.feige.v2.infrastructure.db.commerce.JooqAdminErrandFinanceReadPort(dsl, cursors, time);
    }

    @Bean
    com.feige.v2.commerce.port.AdminErrandRiderFinanceReadPort adminErrandRiderFinanceReadPort(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqAdminErrandRiderFinanceReadPort(dsl);
    }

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

    /** UV/新用户维度（V149，2026-11-06）：secondhand_listing_view_user 的 jOOQ 适配器。 */
    @Bean
    com.feige.v2.commerce.port.ListingViewPort listingViewPort(org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqListingViewAdapter(dsl);
    }

    /** 二手议价仓储（V131）：有效报价唯一性靠生成列 uk_offer_active。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandOfferRepository commerceSecondhandOfferRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandOfferRepository(dsl);
    }

    /** 二手议价时限配置（V182）：一个租户一行，没配过回落领域默认 24h/2h。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandTradeTimingRepository commerceSecondhandTradeTiming(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandTradeTimingRepository(dsl);
    }

    /** 二手议价时限用例：读/存租户配置，供管理端卡片与议价用例共用。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandTradeTimingService secondhandTradeTiming(
            com.feige.v2.commerce.port.SecondhandTradeTimingRepository settings) {
        return new com.feige.v2.commerce.application.SecondhandTradeTimingService(settings);
    }

    /** 二手交易节点时限配置（V183）：兜底放款等待与举证窗，一个租户一行，没配过回落 7 天/48 小时。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository commerceSecondhandTradeNodeSettings(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandTradeNodeSettingsRepository(dsl);
    }

    /** 二手交易节点时限用例：扫描、放款判定、仲裁立案与管理端卡片共用。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService secondhandTradeNodeSettings(
            com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository settings) {
        return new com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService(settings);
    }

    /** 历史匿名内容提醒策略（V229）：按学校版本化，管理端与定时 worker 使用同一读口。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository commerceLegacyNoticePolicyRepository(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandLegacyNoticePolicyRepository(dsl);
    }

    @Bean
    com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService secondhandLegacyNoticePolicyService(
            com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository policies) {
        return new com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService(policies);
    }

    @Bean
    com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository secondhandLegacyPolicyApprovalRepository(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandLegacyPolicyApprovalRepository(dsl);
    }

    @Bean
    com.feige.v2.commerce.application.SecondhandLegacyPolicyApprovalService secondhandLegacyPolicyApprovalService(
            com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository approvals,
            com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService policies,
            UnitOfWork unitOfWork, TimeProvider time) {
        return new com.feige.v2.commerce.application.SecondhandLegacyPolicyApprovalService(
                approvals, policies, unitOfWork, time);
    }

    @Bean
    com.feige.v2.commerce.port.LegacyNoticeHistoryRepository legacyNoticeHistoryRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqLegacyNoticeHistoryRepository(dsl);
    }

    @Bean
    com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository legacyContentOverdueAuditRepository(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueAuditRepository(dsl);
    }

    @Bean
    com.feige.v2.commerce.application.LegacyContentOverdueAuditService legacyContentOverdueAuditService(
            com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository audits) {
        return new com.feige.v2.commerce.application.LegacyContentOverdueAuditService(audits);
    }

    @Bean
    com.feige.v2.commerce.port.LegacyContentOverdueActionPort legacyContentOverdueActionPort(
            DSLContext dsl, UnitOfWork unitOfWork,
            com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository audits,
            com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository policies,
            com.feige.v2.social.port.CommentPinLifecyclePort commentPins,
            com.feige.v2.kernel.growth.GrowthEventPort growth, TimeProvider time) {
        var actions = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                dsl, unitOfWork, audits, commentPins, growth);
        return new com.feige.v2.commerce.application.ApprovedLegacyContentOverdueAction(
                policies, actions, unitOfWork, time);
    }

    @Bean
    com.feige.v2.bootstrap.event.LegacyContentOverdueDispatcher legacyContentOverdueDispatcher(
            com.feige.v2.commerce.port.LegacyNoticeHistoryRepository histories,
            com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService policies,
            com.feige.v2.commerce.port.LegacyContentOverdueActionPort actions,
            NotificationPort notifications,
            CommerceConfiguration configuration) {
        return new com.feige.v2.bootstrap.event.LegacyContentOverdueDispatcher(
                histories, policies, actions, notifications, configuration.policy().systemOperatorId());
    }

    @Bean
    com.feige.v2.bootstrap.event.LegacyNoticeDispatcher legacyNoticeDispatcher(
            com.feige.v2.commerce.port.LegacyNoticeHistoryRepository histories,
            com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService policies,
            NotificationPort notifications,
            com.feige.v2.bootstrap.event.LegacyContentOverdueDispatcher overdue) {
        return new com.feige.v2.bootstrap.event.LegacyNoticeDispatcher(histories, policies, notifications, overdue);
    }

    /** 二手议价用例（V131）：还价/接受/拒绝/撤销/查询。P0-2：接入认证闸与幂等键消费。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandOfferApplicationService secondhandOfferApplicationService(
            com.feige.v2.commerce.port.SecondhandOfferRepository offers,
            SecondhandListingRepository listings,
            SecondhandListingApplicationService listingService,
            StudentVerificationSnapshotPort verifications,
            com.feige.v2.commerce.port.IdempotentCommandRepository idempotency,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork, TimeProvider time,
            com.feige.v2.commerce.application.SecondhandTradeTimingService tradeTimings,
            SecondhandGlobalSettingRepository settingsStore, SecondhandOrderRepository orders,
            ReservationRepository stock, com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        var service = new com.feige.v2.commerce.application.SecondhandOfferApplicationService(offers, listings,
                listingService, verifications, idempotency, unitOfWork, time, tradeTimings);
        service.setActionDecisions(actionDecisions);
        service.setMessageLimit(tenantId -> publishBounds(settingsStore, tenantId).maxOfferMessageChars());
        service.setReservationPolicy(settingsStore, orders, stock, () -> intFlagOn(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.COMMERCE_SECONDHAND_ORDER_ENABLED));
        return service;
    }

    @Bean
    ErrandOrderRepository commerceErrandOrderRepository(DSLContext dsl,
            com.feige.v2.infrastructure.db.commerce.JooqErrandRiskSignalRepository risks) {
        return new JooqErrandOrderRepository(dsl, risks);
    }

    @Bean
    com.feige.v2.commerce.port.ErrandUrgeReceiptRepository commerceErrandUrgeReceiptRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandUrgeReceiptRepository(dsl);
    }

    @Bean
    com.feige.v2.commerce.application.ErrandAdminOrderAccess errandAdminOrderAccess(ErrandOrderRepository orders) {
        return new com.feige.v2.commerce.application.ErrandAdminOrderAccess(orders);
    }

    @Bean
    com.feige.v2.commerce.application.ErrandAdminRiskRead errandAdminRiskRead(
            com.feige.v2.commerce.port.ErrandRiskSignalRepository signals) {
        return new com.feige.v2.commerce.application.ErrandAdminRiskRead(signals);
    }

    /** 定向邀约（V175）：后台点名请某位骑手接单；只写邀约行，不碰接单状态机。 */
    @Bean
    com.feige.v2.commerce.port.ErrandRiderInviteRepository commerceErrandRiderInviteRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandRiderInviteRepository(dsl);
    }

    @Bean
    com.feige.v2.commerce.port.ErrandRiderInviteEventRepository commerceErrandRiderInviteEventRepository(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandRiderInviteEventRepository(dsl);
    }

    @Bean
    com.feige.v2.commerce.application.ErrandRiderInviteService errandRiderInviteService(
            com.feige.v2.commerce.port.ErrandOrderRepository orders,
            com.feige.v2.commerce.port.ErrandRiderInviteRepository invites,
            com.feige.v2.commerce.port.ErrandRiderInviteEventRepository inviteEvents,
            RiderEligibilityPort.Candidates candidates,
            OrderNumberGenerator identifiers, TimeProvider time,
            com.feige.v2.commerce.port.DomainEventPublisher events,
            UnitOfWork unitOfWork, IdempotentCommandRepository idempotency,
            com.feige.v2.commerce.port.ErrandCampusPolicyRepository campusPolicy,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings) {
        var service = new com.feige.v2.commerce.application.ErrandRiderInviteService(orders, invites, inviteEvents,
                candidates, identifiers, time, events, unitOfWork, idempotency);
        service.setSchoolAcceptEnabled(tenantId -> intFlagOn(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.ERRAND_ACCEPT_ENABLED)
                && campusPolicy.find(tenantId)
                .map(com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyRow::acceptEnabled)
                .orElse(true));
        return service;
    }

    /** 二手闲置跑腿计价（V164）：设置行 + 档位表合成一个聚合根，读写都走这份仓储。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandErrandPricingRepository commerceSecondhandErrandPricingRepository(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandErrandPricingRepository(dsl);
    }

    /** 发布时选的跑腿费承担方（V166）：一条侧表，缺行 = 没选过 = 下单用后台默认承担方。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository commerceSecondhandListingErrandBearerRepository(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingErrandBearerRepository(dsl);
    }

    /** 承担方读写用例（V166）：交付层只经此访问，不直接持有 Repository 端口（架构规则）。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandListingErrandBearerService secondhandListingErrandBearerService(
            com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository bearers) {
        return new com.feige.v2.commerce.application.SecondhandListingErrandBearerService(bearers);
    }

    /** 二手闲置跑腿计价用例（V164）：后台读写 + 下单取价（唯一取价口径）。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandErrandPricingService secondhandErrandPricingService(
            com.feige.v2.commerce.port.SecondhandErrandPricingRepository secondhandPricing,
            TimeProvider time) {
        return new com.feige.v2.commerce.application.SecondhandErrandPricingService(secondhandPricing, time);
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

    /** 跑腿双向评价仓储（P0-1）：append-only，唯一键 (order_id, rater_account_id)。 */
    @Bean
    com.feige.v2.commerce.port.ErrandRatingRepository commerceErrandRatingRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandRatingRepository(dsl);
    }

    /** 催单应用服务（P1）：冷却窗读本校配置（0 = 禁用），CAS 在仓储实现里，通知走交易通知端口。 */
    @Bean
    com.feige.v2.commerce.application.ErrandUrgeService errandUrgeService(
            com.feige.v2.commerce.port.ErrandOrderRepository orders,
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs,
            NotificationPort notifier, TimeProvider time,
            com.feige.v2.commerce.port.ErrandUrgeReceiptRepository receipts,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        return new com.feige.v2.commerce.application.ErrandUrgeService(
                orders, configs, notifier, time, receipts, unitOfWork);
    }

    /**
     * 双向评价应用服务（P0-1）：敏感词端口经 ObjectProvider 可选装配（缺席 = 不扫，
     * 与 DM R-82 同语义）。social 域端口在接线处适配为 commerce 同形端口——
     * commerce 不反向依赖 social，模块边界由 bootstrap 的这段代码独自承担。
     */
    @Bean
    com.feige.v2.commerce.application.ErrandRatingService errandRatingService(
            com.feige.v2.commerce.port.ErrandRatingRepository ratings, TimeProvider time,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.social.port.SensitiveWordScanPort> sensitiveWords,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        com.feige.v2.social.port.SensitiveWordScanPort socialPort = sensitiveWords.getIfAvailable();
        com.feige.v2.commerce.port.SensitiveWordScanPort commercePort = socialPort == null ? null
                : (tenantId, text) -> socialPort.firstHit(tenantId, text);
        var service = new com.feige.v2.commerce.application.ErrandRatingService(ratings, time, unitOfWork, commercePort);
        service.setActionDecisions(actionDecisions);
        return service;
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

    /** 本校跑腿开关、区域时区及 append-only 修改审计。 */
    @Bean
    com.feige.v2.commerce.port.ErrandCampusPolicyRepository commerceErrandCampusPolicyRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandCampusPolicyRepository(dsl);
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
    com.feige.v2.commerce.application.SecondhandRestockSubscriptionService secondhandRestockSubscriptionService(
            DSLContext dsl, SecondhandListingRepository listings, ReservationRepository reservations,
            SecondhandGlobalSettingRepository settings, NotificationPort notifications,
            IdempotentCommandRepository commands, com.feige.v2.contracts.access.ActionDecisionPort actions,
            TimeProvider time, UnitOfWork unitOfWork,
            com.feige.v2.commerce.port.SecondhandOfferRepository offers,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings) {
        return new com.feige.v2.commerce.application.SecondhandRestockSubscriptionService(
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandRestockSubscriptionRepository(dsl), listings,
                reservations, settings, notifications, commands, actions, time, unitOfWork, offers,
                () -> intFlagOn(forumSettings, com.feige.v2.platform.operation.ForumSettingRegistry.COMMERCE_SECONDHAND_ORDER_ENABLED));
    }

    @Bean
    com.feige.v2.bootstrap.event.SecondhandRestockNoticeWorker secondhandRestockNoticeWorker(
            com.feige.v2.commerce.application.SecondhandRestockSubscriptionService subscriptions,
            com.feige.v2.identity.application.TenantApplicationService tenants) {
        return new com.feige.v2.bootstrap.event.SecondhandRestockNoticeWorker(subscriptions, tenants);
    }

    @Bean
    com.feige.v2.commerce.application.SecondhandPriceDropSubscriptionService secondhandPriceDropSubscriptionService(
            DSLContext dsl, SecondhandListingRepository listings, SecondhandGlobalSettingRepository settings,
            NotificationPort notifications, IdempotentCommandRepository commands,
            com.feige.v2.contracts.access.ActionDecisionPort actions, TimeProvider time, UnitOfWork unitOfWork,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings) {
        return new com.feige.v2.commerce.application.SecondhandPriceDropSubscriptionService(
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandPriceDropSubscriptionRepository(dsl),
                listings, settings, notifications, commands, actions, time, unitOfWork,
                () -> intFlagOn(forumSettings,
                        com.feige.v2.platform.operation.ForumSettingRegistry.COMMERCE_SECONDHAND_ORDER_ENABLED));
    }

    @Bean
    com.feige.v2.bootstrap.event.SecondhandPriceDropNoticeWorker secondhandPriceDropNoticeWorker(
            com.feige.v2.commerce.application.SecondhandPriceDropSubscriptionService subscriptions,
            com.feige.v2.identity.application.TenantApplicationService tenants) {
        return new com.feige.v2.bootstrap.event.SecondhandPriceDropNoticeWorker(subscriptions, tenants);
    }

    @Bean
    com.feige.v2.bootstrap.notification.SecondhandCampaignReminderService secondhandCampaignReminderService(
            DSLContext dsl, SecondhandGlobalSettingRepository settings, NotificationPort notifications,
            IdempotentCommandRepository commands, UnitOfWork unitOfWork, TimeProvider time,
            com.feige.v2.commerce.application.SecondhandCampusService campuses) {
        return new com.feige.v2.bootstrap.notification.SecondhandCampaignReminderService(
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampaignReminderRepository(dsl, unitOfWork),
                settings, notifications, commands, unitOfWork, time, campuses);
    }

    @Bean
    SecondhandCampaignReminderWorker secondhandCampaignReminderWorker(
            com.feige.v2.bootstrap.notification.SecondhandCampaignReminderService reminders) {
        return new SecondhandCampaignReminderWorker(reminders);
    }

    @Bean
    IdempotentCommandRepository commerceIdempotentCommandRepository(
            DSLContext dsl,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.kernel.observability.V2Metrics> metrics) {
        JooqIdempotentCommandRepository repository = new JooqIdempotentCommandRepository(dsl);
        repository.setMetrics(metrics.getIfAvailable(com.feige.v2.kernel.observability.V2Metrics::noop));
        return repository;
    }

    @Bean
    SecondhandLegacyRepublishPort commerceSecondhandLegacyRepublishRepository(DSLContext dsl) {
        return new JooqSecondhandLegacyRepublishRepository(dsl);
    }

    @Bean
    SettlementCommandPort commerceSettlementCommandQueue(DSLContext dsl, TimeProvider time,
                                                         @Value("${feige.v2.commerce.settlement.claim-lease:60s}")
                                                         java.time.Duration claimLease,
                                                         @Value("${feige.v2.commerce.settlement.max-attempts:12}")
                                                         int maxAttempts) {
        return new JooqSettlementCommandQueue(dsl, time, claimLease, maxAttempts);
    }

    /** 只读复核资金事实（同库 jOOQ 直读），不接受"通知即事实"。 */
    @Bean
    PaymentQueryPort commercePaymentQuery(DSLContext dsl) {
        return new JooqPaymentQuery(dsl);
    }

    /**
     * 骑手资格判定（接单闸 + "我能接单吗"共用同一实现）。
     *
     * <p>P3-29：校园区域仓储在这里注入——{@code allowed_zone} 判定要按订单校园取区域行。
     * 未注入（测试直构 4 参构造器）= 不判区域，与校园闸同一约定。
     *
     * <p>V147：距离上限与当日配额优先取本校发布配置；两个部署变量退化为"本校尚无发布配置"时的缺省。
     */
    @Bean
    JooqRiderEligibility commerceRiderEligibility(DSLContext dsl, TimeProvider time,
                                                  com.feige.v2.commerce.port.ErrandCampusZoneRepository campusZones,
                                                  com.feige.v2.commerce.port.ErrandCampusPolicyRepository campusPolicies,
                                                  com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository fulfillmentConfigs,
                                                  @Value("${feige.v2.commerce.rider.max-distance-meters:5000}") int maxDistanceMeters,
                                                  @Value("${feige.v2.commerce.rider.daily-accepted-quota:20}") int dailyAcceptedQuota) {
        return new JooqRiderEligibility(dsl, time, maxDistanceMeters, dailyAcceptedQuota, campusZones,
                campusPolicies, fulfillmentConfigs);
    }

    @Bean
    NotificationPort commerceNotifier(DSLContext dsl, AesGcmCipher cipher,
                                      com.feige.v2.commerce.port.SecondhandNotificationTemplatePort templates,
                                      org.springframework.beans.factory.ObjectProvider<com.feige.v2.platform.notification.NotificationApplicationService> platformNotifications) {
        // 2026-11-15 接线：发送侧渲染前读后台"通知模板覆盖"——此前这条主发送路径从不读覆盖，
        // 管理端 17 个键里 14 个的覆盖保存成功却永远不生效（只有事件扇出路径的两个键生效）。
        return new JooqCommerceNotifier(dsl, cipher, templates, platformNotifications.getIfAvailable());
    }

    @Bean
    com.feige.v2.bootstrap.event.SecondhandLegacyCommentNoticeWorker secondhandLegacyCommentNoticeWorker(
            com.feige.v2.commerce.port.SecondhandListingCommentRepository comments,
            NotificationPort notifications, TimeProvider time,
            com.feige.v2.bootstrap.event.LegacyNoticeDispatcher dispatcher,
            @Value("${feige.v2.commerce.legacy-comment-notice.max-pages-per-sweep:10}") int maxPages,
            @Value("${feige.v2.commerce.legacy-comment-notice.page-size:100}") int pageSize) {
        return new com.feige.v2.bootstrap.event.SecondhandLegacyCommentNoticeWorker(
                comments, notifications, time, dispatcher, maxPages, pageSize);
    }

    @Bean
    com.feige.v2.bootstrap.event.SecondhandSaleReminderWorker secondhandSaleReminderWorker(
            com.feige.v2.commerce.port.SecondhandGlobalSettingRepository settings,
            com.feige.v2.commerce.port.SecondhandListingRepository listings,
            com.feige.v2.commerce.port.SecondhandOrderRepository orders,
            NotificationPort notifications, TimeProvider time, com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
            com.feige.v2.commerce.port.SecondhandOfferRepository offers) {
        return new com.feige.v2.bootstrap.event.SecondhandSaleReminderWorker(
                settings, listings, orders, notifications, time, unitOfWork, offers);
    }

    @Bean
    com.feige.v2.bootstrap.event.SecondhandLegacyListingNoticeWorker secondhandLegacyListingNoticeWorker(
            com.feige.v2.commerce.port.SecondhandListingRepository listings,
            NotificationPort notifications, TimeProvider time,
            com.feige.v2.bootstrap.event.LegacyNoticeDispatcher dispatcher,
            @Value("${feige.v2.commerce.legacy-listing-notice.max-pages-per-sweep:10}") int maxPages,
            @Value("${feige.v2.commerce.legacy-listing-notice.page-size:100}") int pageSize) {
        return new com.feige.v2.bootstrap.event.SecondhandLegacyListingNoticeWorker(
                listings, notifications, time, dispatcher, maxPages, pageSize);
    }

    @Bean
    com.feige.v2.bootstrap.event.LegacyForumCommentNoticeWorker legacyForumCommentNoticeWorker(
            com.feige.v2.social.port.CommentRepository comments, NotificationPort notifications,
            TimeProvider time, com.feige.v2.bootstrap.event.LegacyNoticeDispatcher dispatcher,
            @Value("${feige.v2.social.legacy-comment-notice.max-pages-per-sweep:10}") int maxPages,
            @Value("${feige.v2.social.legacy-comment-notice.page-size:100}") int pageSize) {
        return new com.feige.v2.bootstrap.event.LegacyForumCommentNoticeWorker(
                comments, notifications, time, dispatcher, maxPages, pageSize);
    }

    @Bean
    OrderNumberGenerator commerceOrderNumberAllocator(DSLContext dsl, TimeProvider time) {
        return new JooqOrderNumberAllocator(dsl, time);
    }

    @Bean
    AuditTrailPort commerceStateMoveAudit(DSLContext dsl) {
        return new JooqStateMoveAudit(dsl);
    }

    // ------------------------------------------------------------------ 二手闲置 V2 批次（V41）

    /** 二手全局设置（单行/租户、版本化）：额度/会员/毕业季/IM 保留的唯一解释源。 */
    @Bean
    SecondhandPayoutHoldSettingsRepository commercePayoutHoldSettings(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandPayoutHoldSettingsRepository(dsl);
    }

    /** V173 冻结核销台账：一次放款一条，提现闸门按它汇总"看得见、提不走"的金额。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandPayoutHoldRepository commercePayoutHolds(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandPayoutHoldRepository(dsl);
    }

    /** V177 卖家售后欠款台账：钱已放给他、买家的仲裁退款却付不出（他提走了）。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandSellerDebtRepository commerceSellerDebts(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandSellerDebtRepository(dsl);
    }



    @Bean
    SecondhandGlobalSettingRepository commerceSecondhandSettings(DSLContext dsl, UnitOfWork unitOfWork) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandGlobalSettingRepository(dsl, unitOfWork);
    }

    /** 会员权益：PENDING 建单 → 支付回执激活恰好一次。 */
    @Bean
    SecondhandMembershipEntitlementRepository commerceMembershipEntitlements(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandMembershipEntitlementRepository(dsl);
    }

    /** 历史计分事件只读审计读取；当前交易链不再调用该仓储的计分写入口。 */
    @Bean
    SecondhandCreditRepository commerceSecondhandCreditStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandCreditRepository(dsl);
    }

    /** 订单创建时冻结费用事实；结算只读取该快照，避免后台改费率影响已成立订单。 */
    @Bean
    SecondhandFeeSnapshotRepository commerceSecondhandFeeSnapshotStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandFeeSnapshotRepository(dsl);
    }

    /**
     * 学生认证快照端口：把身份上下文的生效口径快照翻译给交易域准入策略。
     * 二手交易独立于论坛全局准入策略：发布、购买和商品关联私聊始终要求本校有效学生认证。
     */
    @Bean
    StudentVerificationSnapshotPort commerceStudentVerificationSnapshot(
            com.feige.v2.identity.application.StudentVerificationApplicationService verifications) {
        return (accountId, tenantId) -> {
            var snapshot = verifications.snapshotFor(accountId, tenantId);
            boolean required = snapshot.effectiveMode()
                    != com.feige.v2.contracts.access.SchoolAccessPolicyMode.OFF;
            return new StudentVerificationSnapshotPort.Snapshot(snapshot.status(), snapshot.verificationSchoolId(),
                    required);
        };
    }

    /** 商品审核记录（V43，append-only）：决策留痕的唯一落点。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandListingReviewRepository commerceListingReviews(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingReviewRepository(dsl);
    }

    /** 商品申诉提交、附件和终局裁决（V269，全部 append-only）。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandListingAppealRepository commerceListingAppeals(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingAppealRepository(dsl);
    }

    // ------------------------------------------------------------------ 二手互动批次（V65/V66）

    /** "想要"事实（V65）：(tenant, listing, user) 唯一，取消删行。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandListingWantRepository commerceSecondhandListingWants(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingWantRepository(dsl);
    }

    /** 地址簿（V70）：电话密文在持久化边界加解密，AAD 绑行身份（address:<id>:phone）。 */
    @Bean
    com.feige.v2.commerce.port.AddressBookRepository commerceAddressBook(DSLContext dsl, AesGcmCipher cipher) {
        return new com.feige.v2.infrastructure.db.commerce.JooqAddressBookRepository(dsl, cipher);
    }

    /** 地址簿用例（V70）：跑腿取送与二手自取共用的地址选择器事实，订单侧只存文本快照。 */
    @Bean
    com.feige.v2.commerce.application.AddressBookApplicationService addressBookService(
            com.feige.v2.commerce.port.AddressBookRepository addresses, TimeProvider time, UnitOfWork unitOfWork,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.kernel.observability.V2Metrics> metrics) {
        var service = new com.feige.v2.commerce.application.AddressBookApplicationService(addresses, time,
                unitOfWork);
        service.setMetrics(metrics.getIfAvailable(com.feige.v2.kernel.observability.V2Metrics::noop));
        return service;
    }

    /** 商品留言（V66）：正文密文与商品描述同一把 AES 密钥、各自的 AAD 绑行身份。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandListingCommentRepository commerceSecondhandListingComments(
            DSLContext dsl, AesGcmCipher cipher) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingCommentRepository(dsl, cipher);
    }

    /** 卖家成交/评价概览（V65）：两条只读聚合，事实源是订单与评价既有表。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandSellerSummaryRepository commerceSecondhandSellerSummaries(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandSellerSummaryRepository(dsl);
    }

    /** 二手用户归属学校直读（V65）：卖家概览租户闸的事实源，与内容域作者快照同列。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandSellerDirectoryPort commerceSecondhandSellerDirectory(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandSellerDirectory(dsl);
    }

    /** "想要"用例：可见性复用商品详情用例，不复制第二份 403/404 判定。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandListingWantApplicationService secondhandListingWantService(
            SecondhandListingApplicationService listings,
            com.feige.v2.commerce.port.SecondhandListingWantRepository wants, TimeProvider time,
            SecondhandGlobalSettingRepository settingsStore, UnitOfWork unitOfWork,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        var service = new com.feige.v2.commerce.application.SecondhandListingWantApplicationService(listings, wants,
                time, tenantId -> settingsStore.find(tenantId)
                        .map(saved -> saved.settings().operational().wantControls())
                        .orElse(com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.WantControls.defaults()),
                unitOfWork);
        service.setActionDecisions(actionDecisions);
        return service;
    }

    /** 商品留言用例：认证快照与二手准入策略同源（commerceStudentVerificationSnapshot）。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandListingCommentApplicationService secondhandListingCommentService(
            SecondhandListingApplicationService listings,
            com.feige.v2.commerce.port.SecondhandListingCommentRepository comments,
            StudentVerificationSnapshotPort verifications, IdempotentCommandRepository idempotency,
            TimeProvider time, UnitOfWork unitOfWork,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.content.port.AuthorQueryPort> contentAuthors,
            org.springframework.beans.factory.ObjectProvider<com.feige.v2.social.port.SensitiveWordScanPort> sensitiveWords,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            SecondhandGlobalSettingRepository settingsStore,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        // P0-5 三闸（2026-11-06）：作者状态与敏感词端口桥接（缺席=切片跳过，生产装配必接）——
        // 复用 content 端口的同一适配器实例（JooqAuthorQueryAdapter），实例转发不是复制查询。
        com.feige.v2.content.port.AuthorQueryPort contentAuthor = contentAuthors.getIfAvailable();
        com.feige.v2.commerce.port.AuthorStandingPort authors = contentAuthor == null ? null
                : contentAuthor::findAuthor;
        com.feige.v2.social.port.SensitiveWordScanPort socialPort = sensitiveWords.getIfAvailable();
        com.feige.v2.commerce.port.SensitiveWordScanPort commercePort = socialPort == null ? null
                : (tenantId, text) -> socialPort.firstHit(tenantId, text);
        var svc = new com.feige.v2.commerce.application.SecondhandListingCommentApplicationService(listings,
                comments, verifications, idempotency, time, unitOfWork, authors, commercePort);
        svc.setActionDecisions(actionDecisions);
        // 二手留言冷却/日上限热读（commerce.secondhandComment*）：0=不限制，缺省 30s/50 条。
        svc.setCommentCooldownSeconds(() -> {
            Object v = forumSettings.current().values()
                    .get(com.feige.v2.platform.operation.ForumSettingRegistry.COMMERCE_SECONDHAND_COMMENT_COOLDOWN_SECONDS);
            return v == null ? 30 : ((Number) v).intValue();
        });
        svc.setCommentDailyLimit(() -> {
            Object v = forumSettings.current().values()
                    .get(com.feige.v2.platform.operation.ForumSettingRegistry.COMMERCE_SECONDHAND_COMMENT_DAILY_LIMIT);
            return v == null ? 50 : ((Number) v).intValue();
        });
        svc.setCommentLengthLimit(tenantId -> publishBounds(settingsStore, tenantId).maxCommentCodePoints());
        return svc;
    }

    /** 卖家概览用例：租户闸（404/403）在应用服务裁决，交付层不复制。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandSellerSummaryApplicationService secondhandSellerSummaryService(
            com.feige.v2.commerce.port.SecondhandSellerSummaryRepository summaries,
            com.feige.v2.commerce.port.SecondhandSellerDirectoryPort directory,
            SecondhandGlobalSettingRepository settingsStore,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        var service = new com.feige.v2.commerce.application.SecondhandSellerSummaryApplicationService(summaries,
                directory, settingsStore);
        service.setActionDecisions(actionDecisions);
        return service;
    }

    /** 通知模板覆盖端口（阶段 5.10）：读全局设置 notificationTemplates 组,未配置走内置文案。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandNotificationTemplatePort commerceNotificationTemplates(
            SecondhandGlobalSettingRepository settingsStore) {
        return (tenantId, recipientId, templateKey) -> settingsStore.find(tenantId)
                .map(saved -> saved.settings().notificationTemplates().overrideOf(templateKey))
                .flatMap(override -> override == null
                        ? java.util.Optional.empty()
                        : java.util.Optional.of(
                                com.feige.v2.commerce.port.SecondhandNotificationTemplatePort.Override.of(override)));
    }

    /** 用户档案访问审计（V45，append-only）：查看即留痕的 subject 维度落点。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository commerceProfileAccessAudit(
            DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandProfileAccessAuditRepository(dsl);
    }

    /** 管理端二手用户目录：手机号只走 HMAC 精确查找，明文仅在审计响应内存中短暂存在。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandUserDirectoryPort commerceSecondhandUserDirectory(
            DSLContext dsl, AesGcmCipher cipher, HmacIndexer phoneIndexer) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandUserDirectory(dsl, cipher, phoneIndexer);
    }

    /** 二手用户 360° 档案（V45）：聚合只读 + 查看即审计；web 层不直依赖仓储。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandAdminProfileReadPort commerceSecondhandAdminProfileRead(
            SecondhandListingRepository listings, SecondhandOrderRepository orders,
            ErrandOrderRepository errands,
            com.feige.v2.social.port.ConversationListingLinkPort links,
            com.feige.v2.social.port.DirectMessageAdminReadPort messages,
            SecondhandCreditRepository credits,
            com.feige.v2.commerce.port.SecondhandTransactionRatingRepository ratings) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandAdminProfileReadPort(
                listings, orders, errands, links, messages, credits, ratings);
    }

    @Bean
    com.feige.v2.commerce.application.SecondhandUserProfileApplicationService secondhandUserProfileService(
            SecondhandListingRepository listings,
            SecondhandOrderRepository orders,
            com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository accessAudit,
            StudentVerificationSnapshotPort verifications,
            TimeProvider time,
            com.feige.v2.kernel.observability.V2Metrics metrics,
            com.feige.v2.commerce.port.SecondhandUserDirectoryPort directory,
            com.feige.v2.commerce.port.SecondhandAdminProfileReadPort profileRead) {
        return new com.feige.v2.commerce.application.SecondhandUserProfileApplicationService(listings, orders,
                accessAudit, verifications, time, metrics, directory, profileRead);
    }

    @Bean
    com.feige.v2.commerce.port.SecondhandTransactionRatingRepository commerceSecondhandTransactionRatings(
            DSLContext dsl, com.feige.v2.infrastructure.security.AesGcmCipher cipher) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandTransactionRatingRepository(dsl, cipher);
    }

    @Bean
    com.feige.v2.commerce.application.SecondhandTransactionRatingApplicationService secondhandTransactionRatingService(
            com.feige.v2.commerce.port.SecondhandTransactionRatingRepository ratings,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            TimeProvider time, SecondhandGlobalSettingRepository settingsStore,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        // 评价窗口（2026-11-14）走与其余四枚时限同一条热供值口：每单判定都读当前设置，保存即生效
        var service = new com.feige.v2.commerce.application.SecondhandTransactionRatingApplicationService(ratings, time,
                tradeDeadlines(forumSettings));
        service.setCommentLimit(tenantId -> publishBounds(settingsStore, tenantId).maxRatingChars());
        service.setActionDecisions(actionDecisions);
        return service;
    }

    /** 运营发布边界只在租户从未配置时使用领域默认；仓储读取异常原样上抛，绝不静默放宽。 */
    private static com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.PublishBounds publishBounds(
            SecondhandGlobalSettingRepository settingsStore, long tenantId) {
        return settingsStore.find(tenantId)
                .map(saved -> saved.settings().operational().publishBounds())
                .orElse(com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.PublishBounds.defaults());
    }

    /** 好评率聚合读仓储（V115）：跨校汇总 errand_rating + secondhand_transaction_rating 的被评人统计。 */
    @Bean
    com.feige.v2.commerce.port.UserReputationQuery userReputationQuery(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqUserReputationQuery(dsl);
    }

    /** 好评率应用服务（V115）：好评数/总数 → rate 与展示文案，替代原信用分。 */
    @Bean
    com.feige.v2.commerce.application.UserReputationApplicationService userReputationApplicationService(
            com.feige.v2.commerce.port.UserReputationQuery query) {
        return new com.feige.v2.commerce.application.UserReputationApplicationService(query);
    }
    /** 商品审核用例（V43）：恰好一次在商品状态 CAS，本服务只编排决策与留痕。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandListingReviewApplicationService secondhandListingReviewService(
            SecondhandListingRepository listings,
            com.feige.v2.commerce.port.SecondhandListingReviewRepository reviews,
            com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository feeSnapshots,
            com.feige.v2.commerce.application.SecondhandPolicyApplicationService policy,
            TimeProvider time, UnitOfWork unitOfWork, IdempotentCommandRepository idempotency,
            NotificationPort notifications, com.feige.v2.commerce.port.SecondhandCatalogRepository catalog,
            CommerceConfiguration.CommerceServices commerce) {
        commerce.listings().setListingReviews(reviews);
        var service = new com.feige.v2.commerce.application.SecondhandListingReviewApplicationService(listings,
                reviews, feeSnapshots, policy, time, unitOfWork, idempotency, notifications);
        service.setCategoryCodesByName(name -> catalog.listCategories(false).stream()
                .filter(row -> row.name().equals(name)).map(row -> row.code()).toList());
        return service;
    }

    @Bean
    com.feige.v2.commerce.application.SecondhandListingAppealApplicationService secondhandListingAppealService(
            SecondhandListingRepository listings,
            com.feige.v2.commerce.port.SecondhandListingReviewRepository reviews,
            com.feige.v2.commerce.port.SecondhandListingAppealRepository appeals,
            com.feige.v2.commerce.port.SecondhandListingMediaPort media,
            IdempotentCommandRepository idempotency, UnitOfWork unitOfWork, TimeProvider time) {
        return new com.feige.v2.commerce.application.SecondhandListingAppealApplicationService(
                listings, reviews, appeals, media, idempotency, unitOfWork, time);
    }

    /** 会话 ↔ 商品绑定：二手咨询会话在 conversation.listing_id 登记商品归属。 */
    @Bean
    com.feige.v2.infrastructure.db.social.JooqConversationListingLinkPort commerceConversationListingLinks(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqConversationListingLinkPort(dsl);
    }

    /** 商品媒体引用校验与商品写事务共用数据库连接，且媒体适配器以 FOR UPDATE 锁媒体行。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandListingMediaPort secondhandListingMediaPort(
            com.feige.v2.content.port.MediaAccessPort mediaAccess) {
        return mediaAccess::requireAttachableImages;
    }

    /** IM 保留期销毁：扫描/清空/审计一个事务。 */
    @Bean
    com.feige.v2.social.port.ImRetentionPort commerceImRetention(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.social.JooqImRetentionPort(dsl);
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
                                                   TimeProvider time,
                                                   SecondhandGlobalSettingRepository secondhandSettings,
                                                   SecondhandMembershipEntitlementRepository membershipEntitlements,
                                                   StudentVerificationSnapshotPort studentVerifications,
                                                   SecondhandFeeSnapshotRepository feeSnapshots,
                                                   com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository
                                                           payoutHoldSettings,
                                                   com.feige.v2.commerce.port.SecondhandPayoutHoldRepository
                                                           payoutHolds,
                                                   com.feige.v2.commerce.port.SecondhandSellerDebtRepository
                                                           sellerDebts,
                                                   com.feige.v2.commerce.port.SecondhandOrderConversationLinkPort
                                                           orderConversationLinks,
                                                   com.feige.v2.commerce.port.SecondhandListingMediaPort
                                                           secondhandListingMedia) {
        // events 由 V2InfrastructureConfiguration 的 commerceEvents（OutboxAppenders.ForCommerce）提供。
        return new CommerceConfiguration.PortBundle(secondhandOrders, secondhandListings, errandOrders,
                errandEvidence, errandEvidenceMedia, errandLocations, errandReceiptCodes, receiptCodeCodec,
                receiptDisplayCipher, errandDisputes, errandPhoneWindows,
                reservations, settlements, payments, riderEligibility, riderProfiles, riderDocuments,
                notifications, idempotency, events, audit, identifiers, time,
                secondhandSettings, membershipEntitlements, studentVerifications, feeSnapshots,
                payoutHoldSettings, payoutHolds, sellerDebts, orderConversationLinks, secondhandListingMedia);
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
                                                            org.springframework.beans.factory.ObjectProvider<com.feige.v2.kernel.observability.V2Metrics> metrics,
                                                            ErrandCampusZoneService campusZones,
                                                            com.feige.v2.commerce.application.ErrandSlaTaskService errandSlaTasks,
                                                            com.feige.v2.commerce.application.ErrandFulfillmentConfigService errandFulfillmentConfigs,
                                                            com.feige.v2.commerce.port.SecondhandListingRepository listings,
                                                            com.feige.v2.commerce.port.SecondhandListingReviewRepository listingReviews,
                                                            com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository bearers,
                                                            com.feige.v2.commerce.application.SecondhandErrandPricingService pricing,
                                                            V2MoneyConfiguration.PayoutHoldLookup payoutHolds,
                                                            V2MoneyConfiguration.SellerDebtLookup sellerDebt,
                                                            @Value("${feige.v2.errand.rider-terms-version:"
                                                                    + CommerceConfiguration.DEFAULT_RIDER_TERMS_VERSION
                                                                    + "}") String riderTermsVersion) {
        CommerceConfiguration.CommerceServices services = configuration.compose(ports, unitOfWork,
                riderTermsVersion,
                metrics.getIfAvailable() != null ? metrics.getIfAvailable()
                        : com.feige.v2.kernel.observability.V2Metrics.noop());
        services.listings().setListingReviews(listingReviews);
        // 校园服务区域闸（6.1）后置注入：compose 出口只有一个 errands 实例，注入即对全部接单入口生效；
        // 与 zone/handoff 服务共享同一批端口单例（见下方两个 @Bean 的构造注释）。
        services.errands().setCampusZoneService(campusZones);
        // SLA 救援任务服务（P1-15）后置注入：DELIVERY_TIMEOUT 靠它把"货在骑手手上、钱在担保户"的
        // 卡死单升成 CRITICAL 救援任务；不注入则该分支抛错（配置缺失必须吵，不能静默）。
        services.errands().setSlaTaskService(errandSlaTasks);
        // V172 卖家包邮（包邮=我承担）：这一趟由平台先垫、二手结算从卖家净额扣回。
        // 取价只认"承担方（V168 侧表）+ 商品重量（V169）+ 后台档位（V164）"；算不出价就不垫。
        services.errands().setSellerAdvancePolicy(
                new com.feige.v2.commerce.application.SecondhandSellerAdvancePolicy(
                        (tenantId, listingId) -> listings.findByIdInTenant(listingId, tenantId)
                                .map(listing -> listing.weightGrams()).orElse(0),
                        bearers, pricing));
        // 运营参数（V147）后置注入：收货码锁定时长/重生成冷却、定位失联/跳点阈值按本校发布配置即时生效。
        services.receiptCodes().setOperations(errandFulfillmentConfigs::operationsOf);
        services.location().setOperations(errandFulfillmentConfigs::operationsOf);
        // V173 售后冻结：把"这个账户被冻了多少"接到钱包提现闸门（同一上下文，不绕环）。
        payoutHolds.bind((tenantId, wallet) -> services.payoutHolds().heldFor(tenantId, wallet));
        // V177 卖家欠款：提现闸门的第二个减项（冻结是暂时扣着，欠款是要还给人家的）。
        sellerDebt.bind((tenantId, wallet) -> services.sellerDebts()
                .outstandingOfWallet(tenantId, wallet, com.feige.v2.kernel.money.Money.CNY));
        return services;
    }

    @Bean
    com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderTermsAdapter secondhandOrderTerms(
            DSLContext dsl, com.feige.v2.platform.operation.AgreementService agreements) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderTermsAdapter(dsl, agreements);
    }

    @Bean
    com.feige.v2.commerce.port.SecondhandSellerTermsPort secondhandSellerTerms(DSLContext dsl,
            com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderTermsAdapter rules) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandSellerTermsAdapter(dsl, rules);
    }

    @Bean
    com.feige.v2.commerce.port.SecondhandOrderListingSnapshotRepository secondhandListingSnapshots(
            DSLContext dsl, AesGcmCipher cipher) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderListingSnapshotRepository(dsl, cipher);
    }

    @Bean
    com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort secondhandOrderImageRetentionPort(DSLContext dsl) {
        return new JooqSecondhandOrderImageRetentionRepository(dsl);
    }

    @Bean
    SecondhandOrderImageRetentionService secondhandOrderImageRetentionService(
            com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort port) {
        return new SecondhandOrderImageRetentionService(port);
    }

    @Bean
    com.feige.v2.bootstrap.event.SecondhandOrderImageRetentionWorker secondhandOrderImageRetentionWorker(
            SecondhandOrderImageRetentionService service) {
        return new com.feige.v2.bootstrap.event.SecondhandOrderImageRetentionWorker(service);
    }

    @Bean
    TradeApplicationService tradeApplicationService(CommerceConfiguration.CommerceServices services,
            com.feige.v2.kernel.growth.GrowthEventPort growthEventPort,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService tradeNodeSettings,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
            com.feige.v2.content.port.MediaAccessPort mediaAccess,
            com.feige.v2.commerce.port.SecondhandOrderTermsPort orderTerms,
            com.feige.v2.commerce.port.SecondhandSellerTermsPort sellerTerms,
            com.feige.v2.commerce.port.SecondhandOrderListingSnapshotRepository snapshots,
            SecondhandOrderImageRetentionService imageRetention,
            com.feige.v2.commerce.port.SecondhandOfferRepository offers,
            com.feige.v2.commerce.application.SecondhandMeetingService meetings,
            com.feige.v2.commerce.application.SecondhandCampaignSubsidyService campaignSubsidies,
            com.feige.v2.commerce.application.SecondhandCampusService campuses,
            V2Secrets secrets) {
        TradeApplicationService trades = services.trades();
        trades.setCheckoutQuoteSigner(
                new com.feige.v2.commerce.application.SecondhandCheckoutQuoteSigner(secrets.jwtRefreshKey()));
        trades.setCampaignSubsidies(campaignSubsidies);
        trades.setCampaignCampuses(campuses);
        trades.setSecondhandOffers(offers);
        trades.setOrderTerms(orderTerms);
        trades.setSellerTerms(sellerTerms);
        trades.setListingSnapshots(snapshots);
        trades.setOrderImageRetentionSettings(tenantId -> imageRetention.settings(tenantId).settings());
        trades.setSecondhandMeetings(meetings);
        trades.setActionDecisions(actionDecisions);
        trades.setGrowthEventPort(growthEventPort);
        // 交易节点时限（V183，owner：节点都可以自己设置）：兜底放款等待与仲裁举证窗按租户读。
        trades.setTradeNodeSettings(tradeNodeSettings);
        trades.setArbitrationEvidenceMedia((tenantId, uploaderId, mediaId) ->
                mediaAccess.requireAttachableImages(tenantId, uploaderId, java.util.List.of(mediaId)));
        // 二手下单总开关（commerce.secondhandOrderEnabled）：热读 forum_setting，0=关闭下单。
        trades.setOrderEnabled(() -> intFlagOn(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.COMMERCE_SECONDHAND_ORDER_ENABLED));
        // 交易时限热供值（2026-11-10）：发货/买家自动确认两类扫描每轮读当前设置，
        // 0=不自动由 TradeDeadlinePolicy 返回 empty，扫描入口直接空页；不把 0 塞进 OrderTimeoutPolicy。
        trades.setTradeDeadlines(tradeDeadlines(forumSettings));
        return trades;
    }

    /**
     * 交易时限热供值（2026-11-10 引入，V186 起<b>二手与跑腿共用</b>）：每次判定读当前 forum_setting。
     *
     * <p>两个业务读同一枚键 {@code commerce.trade.paymentWindowMinutes}。以前只接到二手侧，
     * 跑腿扫描仍读启动期 {@code CommercePolicy}——运营把 30 分钟改成 10 分钟后，二手 10 分钟关单、
     * 跑腿还是 30 分钟，且无人看得出来。这里抽成一个入口，两边都拿它。
     */
    private static com.feige.v2.commerce.domain.support.TradeDeadlineSource tradeDeadlines(
            com.feige.v2.platform.operation.ForumSettingsService forumSettings) {
        return new com.feige.v2.commerce.domain.support.TradeDeadlineSource() {
            @Override
            public java.util.Optional<Duration> paymentWindow() {
                return com.feige.v2.platform.operation.TradeDeadlinePolicy.of(forumSettings.current())
                        .paymentWindow();
            }

            @Override
            public java.util.Optional<Duration> shipmentWindow() {
                return com.feige.v2.platform.operation.TradeDeadlinePolicy.of(forumSettings.current())
                        .shipDeadlineWindow();
            }

            @Override
            public java.util.Optional<Duration> buyerAutoConfirmWindow() {
                return com.feige.v2.platform.operation.TradeDeadlinePolicy.of(forumSettings.current())
                        .buyerAutoConfirmWindow();
            }

            @Override
            public java.util.Optional<Duration> refundApproveWindow() {
                return com.feige.v2.platform.operation.TradeDeadlinePolicy.of(forumSettings.current())
                        .refundApproveWindow();
            }

            @Override
            public java.util.Optional<Duration> ratingWindow() {
                return com.feige.v2.platform.operation.TradeDeadlinePolicy.of(forumSettings.current())
                        .ratingWindow();
            }
        };
    }

    @Bean
    ErrandApplicationService errandApplicationService(CommerceConfiguration.CommerceServices services,
            com.feige.v2.kernel.growth.GrowthEventPort growthEventPort,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        ErrandApplicationService errands = services.errands();
        errands.setActionDecisions(actionDecisions);
        errands.setGrowthEventPort(growthEventPort);
        // 支付超时窗口（V186）：与二手扫描共用同一枚后台键，接线后运营改数字对跑腿 UNPAID 单立即生效。
        errands.setTradeDeadlines(tradeDeadlines(forumSettings));
        // 跑腿发布/接单总开关（errand.publishEnabled / errand.acceptEnabled）：热读 forum_setting。
        errands.setFeatureFlags(
                () -> intFlagOn(forumSettings,
                        com.feige.v2.platform.operation.ForumSettingRegistry.ERRAND_PUBLISH_ENABLED),
                () -> intFlagOn(forumSettings,
                        com.feige.v2.platform.operation.ForumSettingRegistry.ERRAND_ACCEPT_ENABLED));
        return errands;
    }

    /** 读 forum_setting 0/1 开关键并归一为 boolean（缺省/解析失败 = true=开，不阻断业务）。 */
    private static boolean intFlagOn(com.feige.v2.platform.operation.ForumSettingsService settings, String key) {
        Object value = settings.current().values().get(key);
        return value == null || ((Number) value).intValue() != 0;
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
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        var service = new com.feige.v2.commerce.application.ErrandFulfillmentConfigService(configs, time, unitOfWork);
        service.setActionDecisions(actionDecisions);
        return service;
    }

    /**
     * 配置「定时生效」切换调度器（V98）：把 {@code activateDueConfigs} 接进
     * {@code @EnableScheduling} 的调度循环。在此之前定时发布没有生产调用方——
     * SCHEDULED 行永远停在待生效，配置中心的定时承诺不会兑现。
     */
    @Bean
    com.feige.v2.bootstrap.event.ErrandConfigScheduledPublishWorker errandConfigScheduledPublishWorker(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs, TimeProvider time) {
        return new com.feige.v2.bootstrap.event.ErrandConfigScheduledPublishWorker(configs, time);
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
            com.feige.v2.commerce.port.ErrandCampusZoneRepository campusZones,
            com.feige.v2.commerce.port.ErrandCampusPolicyRepository campusPolicy, TimeProvider time,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        return new com.feige.v2.commerce.application.ErrandCampusZoneService(campusZones, campusPolicy, time,
                unitOfWork);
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
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
            com.feige.v2.commerce.port.RiderEligibilityPort riderEligibility,
            com.feige.v2.commerce.application.ErrandLocationService errandLocationService,
            ErrandCampusZoneService campusZones,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
            com.feige.v2.content.port.MediaAccessPort mediaAccess,
            NotificationPort notifications) {
        var service = new com.feige.v2.commerce.application.ErrandHandoffService(handoffs, errandOrders, audit,
                policy.systemOperatorId(), time, unitOfWork, riderEligibility, errandLocationService, campusZones,
                notifications);
        service.setActionDecisions(actionDecisions);
        service.setEvidenceMedia((tenantId, uploaderId, mediaId) ->
                mediaAccess.requireAttachableImages(tenantId, uploaderId, java.util.List.of(mediaId)));
        service.setAcceptEnabled(() -> intFlagOn(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.ERRAND_ACCEPT_ENABLED));
        return service;
    }

    @Bean
    com.feige.v2.commerce.application.SecondhandCampusService secondhandCampusService(org.jooq.DSLContext dsl) {
        return new com.feige.v2.commerce.application.SecondhandCampusService(
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampusRepository(dsl));
    }

    @Bean
    SecondhandListingApplicationService secondhandListingApplicationService(
            CommerceConfiguration.CommerceServices services,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            SecondhandLegacyRepublishPort legacyRepublishPort,
            com.feige.v2.commerce.port.SecondhandCatalogRepository catalog,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions,
            com.feige.v2.commerce.port.SecondhandOfferRepository offers,
            com.feige.v2.kernel.pagination.CursorCodec cursors,
            com.feige.v2.commerce.port.SecondhandSellerTermsPort sellerTerms,
            com.feige.v2.commerce.application.SecondhandCampusService campuses) {
        SecondhandListingApplicationService listings = services.listings();
        listings.setCampuses(campuses);
        listings.setSellerTerms(sellerTerms);
        listings.setHomeCursor(cursors);
        listings.setSecondhandOffers(offers);
        listings.setActionDecisions(actionDecisions);
        listings.setExpiryRelistCategoryEnabled(code -> catalog.findCategory(code).filter(row -> row.enabled()).isPresent());
        listings.setCategoryCodesByName(name -> catalog.listCategories(false).stream()
                .filter(row -> row.name().equals(name)).map(row -> row.code()).toList());
        listings.setLegacyRepublishPort(legacyRepublishPort);
        // 二手发布总开关（commerce.secondhandPublishEnabled）：热读 forum_setting，0=关闭发布。
        listings.setPublishEnabled(() -> intFlagOn(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.COMMERCE_SECONDHAND_PUBLISH_ENABLED));
        // 降价提醒只发送给主动订阅并重新通过成员/可见性校验的账号。商品改价路径不再把所有“想要”者
        // 隐式当作通知订阅者，价格扫描由有界 worker 异步执行。
        return listings;
    }

    /** 二手准入/额度策略：发布链路与 C 端资格查询共用同一 compose 出口实例。 */
    @Bean
    SecondhandPolicyApplicationService secondhandPolicyApplicationService(
            CommerceConfiguration.CommerceServices services,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            com.feige.v2.contracts.access.ActionDecisionPort actions) {
        SecondhandPolicyApplicationService svc = services.policy();
        svc.setActionDecisions(actions);
        // publish-policy 外显（2026-11-15）：总开关热读桥接（与管理端 switches 页同一事实源）。
        // 读失败 fail-closed 按关闭处理（服务内兜底），键名与 ForumSettingRegistry 登记一致。
        svc.setPublishEnabledSupplier(() -> {
            Object v = forumSettings.current().values()
                    .get(com.feige.v2.platform.operation.ForumSettingRegistry.COMMERCE_SECONDHAND_PUBLISH_ENABLED);
            // 注册表按 int(1/0) 存开关（Entry type="int"），缺省 1=开；读失败由服务内 fail-closed 收敛
            return !(v instanceof Number n) || n.intValue() != 0;
        });
        return svc;
    }

    /** 二手会员：产品配置驱动，购买/激活与发布策略共享同一批端口单例。 */
    @Bean
    SecondhandMembershipApplicationService secondhandMembershipApplicationService(
            CommerceConfiguration.CommerceServices services,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        SecondhandMembershipApplicationService service = services.membership();
        service.setActionDecisions(actionDecisions);
        return service;
    }

    /** 到期超额处理（V46）：DELIST_OLDEST 策略的执行体；KEEP_ALL（默认）干净跳过。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandQuotaGuardApplicationService secondhandQuotaGuardService(
            SecondhandListingRepository listings,
            SecondhandGlobalSettingRepository settingsStore,
            SecondhandMembershipEntitlementRepository membershipEntitlements,
            NotificationPort notifications,
            CommerceConfiguration configuration,
            TimeProvider time,
            UnitOfWork unitOfWork,
            com.feige.v2.kernel.observability.V2Metrics metrics) {
        return new com.feige.v2.commerce.application.SecondhandQuotaGuardApplicationService(listings, settingsStore,
                membershipEntitlements, notifications, configuration.policy().systemOperatorId(), time, metrics,
                unitOfWork);
    }

    /**
     * 到期超额处理调度循环（V46）：固定延迟轮询有在线商品的租户，按配置策略执行。
     * KEEP_ALL（默认）整轮零动作；单租户失败不影响其它租户（与 IM 销毁循环同款纪律）。
     */
    @Bean
    com.feige.v2.bootstrap.event.SecondhandQuotaGuardWorker secondhandQuotaGuardWorker(
            com.feige.v2.commerce.application.SecondhandQuotaGuardApplicationService guard,
            SecondhandListingRepository listings,
            com.feige.v2.kernel.observability.V2Metrics metrics) {
        return new com.feige.v2.bootstrap.event.SecondhandQuotaGuardWorker(guard, listings, metrics);
    }

    /** 二手全局设置用例：管理端读写的唯一入口（web 层不依赖 *Repository 端口）。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandSettingsApplicationService secondhandSettingsApplicationService(
            SecondhandGlobalSettingRepository settingsStore,
            com.feige.v2.commerce.application.SecondhandCampusService campuses) {
        return new com.feige.v2.commerce.application.SecondhandSettingsApplicationService(settingsStore, campuses);
    }

    @Bean
    com.feige.v2.commerce.application.SecondhandSellerCountPreviewService secondhandSellerCountPreviewService(
            SecondhandGlobalSettingRepository settingsStore,
            com.feige.v2.commerce.port.SecondhandSellerSummaryRepository summaries) {
        return new com.feige.v2.commerce.application.SecondhandSellerCountPreviewService(settingsStore, summaries);
    }

    /**
     * IM 保留策略来源：把"该校二手全局设置里的 imRetention 组"翻译成销毁循环能吃的策略。
     * 未配置过设置的租户沿用文档默认（90 天 + 销毁）；读取失败原样上抛，由 worker 按租户隔离记录，
     * 不回退默认——回退会让改小的保留期在故障窗口里静默不生效。
     */
    @Bean
    com.feige.v2.social.port.ImRetentionPolicyPort imRetentionPolicyPort(
            com.feige.v2.commerce.application.SecondhandSettingsApplicationService settingsService) {
        return tenantId -> settingsService.find(tenantId)
                .map(saved -> new com.feige.v2.social.port.ImRetentionPolicyPort.Policy(
                        saved.settings().imRetention().retentionDays(),
                        saved.settings().imRetention().destroyEnabled()))
                .orElse(com.feige.v2.social.port.ImRetentionPolicyPort.Policy.DEFAULT);
    }

    /** IM 保留期销毁调度循环：逐租户读取当前生效策略，单租户失败不影响其它租户。 */
    @Bean
    com.feige.v2.bootstrap.event.ImRetentionDestroyWorker imRetentionDestroyWorker(
            com.feige.v2.social.port.ImRetentionPort retention,
            com.feige.v2.social.port.ImRetentionPolicyPort imRetentionPolicyPort,
            CommerceConfiguration configuration) {
        return new com.feige.v2.bootstrap.event.ImRetentionDestroyWorker(retention, imRetentionPolicyPort,
                configuration.policy().systemOperatorId());
    }

    @Bean
    RiderApplicationService riderApplicationService(CommerceConfiguration.CommerceServices services,
                                                    ErrandCampusZoneService campusZones,
                                                    com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        RiderApplicationService riders = services.riders();
        riders.setActionDecisions(actionDecisions);
        // P3-29 后置注入：setAllowedZone 的区域名存在性校验要用校园区域服务（未注入则该用例显式报错，
        // 校验缺失必须吵——静默跳过会让"写错区域名等于骑手永远接不了单"重新变成不可归因故障）。
        riders.setCampusZoneService(campusZones);
        return riders;
    }

    /**
     * 交易/跑腿异常路径探针（OBSERVABILITY §3.8 那组 Gauge 的数据源，P2-13）。
     * 整表聚合、不带租户谓词，与 {@code EventBacklogProbe}/{@code ContentReviewSlaProbe} 同口径。
     */
    @Bean
    com.feige.v2.commerce.port.CommerceAnomalyProbe commerceAnomalyProbe(DSLContext dsl, TimeProvider time) {
        return new com.feige.v2.infrastructure.db.commerce.JooqCommerceAnomalyProbe(dsl, time);
    }

    @Bean
    com.feige.v2.bootstrap.event.CommerceAnomalyGauges commerceAnomalyGauges(
            com.feige.v2.commerce.port.CommerceAnomalyProbe probe,
            io.micrometer.core.instrument.MeterRegistry registry) {
        return new com.feige.v2.bootstrap.event.CommerceAnomalyGauges(probe, registry);
    }

    /**
     * 卖家售后欠款台账服务（V177）：退款回执冲销与提现/发布闸门共用同一个实例（同一份台账）。
     * V179 起不再产生新行；风险准备金已于 V181 拆除。
     */
    @Bean
    com.feige.v2.commerce.application.SecondhandSellerDebtService secondhandSellerDebts(
            CommerceConfiguration.CommerceServices commerce) {
        return commerce.sellerDebts();
    }

    /** 售后冻结服务（V173）：后台设置接口与到期解冻共用同一个实例（读的是同一份租户配置）。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandPayoutHoldService secondhandPayoutHolds(
            CommerceConfiguration.CommerceServices commerce) {
        return commerce.payoutHolds();
    }

    /**
     * 售后冻结到期解冻（V173）：每分钟把到点的货款打上 released_at，卖家随即可提。
     *
     * <p>独立 Bean 承载 @Scheduled，单测可直接调 {@code sweep()} 而不起调度；重复跑是幂等 UPDATE，
     * 少跑一次只是晚一分钟解冻，不会把已解冻的再冻回去。
     */
    @Bean
    SecondhandPayoutHoldReleaseWorker secondhandPayoutHoldReleaseWorker(
            CommerceConfiguration.CommerceServices commerce) {
        return new SecondhandPayoutHoldReleaseWorker(commerce.payoutHolds());
    }

    static final class SecondhandPayoutHoldReleaseWorker {

        private final com.feige.v2.commerce.application.SecondhandPayoutHoldService payoutHolds;

        SecondhandPayoutHoldReleaseWorker(
                com.feige.v2.commerce.application.SecondhandPayoutHoldService payoutHolds) {
            this.payoutHolds = java.util.Objects.requireNonNull(payoutHolds, "payoutHolds");
        }

        @org.springframework.scheduling.annotation.Scheduled(
                fixedDelayString = "${feige.v2.commerce.payout-hold.poll-interval:60s}")
        public void sweep() {
            payoutHolds.releaseDue(java.time.Instant.now());
        }
    }

    /** 独立 Bean 承载 @Scheduled，便于单测直接调 refresh 而不起调度（同 EventBacklogRefresher）。 */
    @Bean
    CommerceAnomalyRefresher commerceAnomalyRefresher(
            com.feige.v2.bootstrap.event.CommerceAnomalyGauges gauges) {
        return new CommerceAnomalyRefresher(gauges);
    }

    static final class CommerceAnomalyRefresher {

        private final com.feige.v2.bootstrap.event.CommerceAnomalyGauges gauges;

        CommerceAnomalyRefresher(com.feige.v2.bootstrap.event.CommerceAnomalyGauges gauges) {
            this.gauges = java.util.Objects.requireNonNull(gauges, "gauges");
        }

        @org.springframework.scheduling.annotation.Scheduled(
                fixedDelayString = "${feige.v2.commerce.anomaly.poll-interval:15s}")
        public void refresh() {
            gauges.refresh();
        }
    }

    /**
     * 存量明文评价积压 Gauge（OBSERVABILITY §3.3.1，台账 O-04）：V110 的「存量明文由回填
     * 清干净」此前无法被证明也无法被证伪。与 CommerceAnomalyGauges 同一套桥接纪律，
     * 数据源直接取评价仓储的整表 COUNT（跳过行计入）。
     */
    @Bean
    com.feige.v2.bootstrap.event.SecondhandCommentPlaintextGauges secondhandCommentPlaintextGauges(
            com.feige.v2.commerce.port.SecondhandTransactionRatingRepository ratings,
            io.micrometer.core.instrument.MeterRegistry registry) {
        return new com.feige.v2.bootstrap.event.SecondhandCommentPlaintextGauges(ratings, registry);
    }

    /** 独立 Bean 承载 @Scheduled，便于单测直接调 refresh 而不起调度（同 EventBacklogRefresher）。 */
    @Bean
    SecondhandCommentPlaintextRefresher secondhandCommentPlaintextRefresher(
            com.feige.v2.bootstrap.event.SecondhandCommentPlaintextGauges gauges) {
        return new SecondhandCommentPlaintextRefresher(gauges);
    }

    static final class SecondhandCommentPlaintextRefresher {

        private final com.feige.v2.bootstrap.event.SecondhandCommentPlaintextGauges gauges;

        SecondhandCommentPlaintextRefresher(
                com.feige.v2.bootstrap.event.SecondhandCommentPlaintextGauges gauges) {
            this.gauges = java.util.Objects.requireNonNull(gauges, "gauges");
        }

        @org.springframework.scheduling.annotation.Scheduled(
                fixedDelayString = "${feige.v2.commerce.comment-backfill.gauge-poll-interval:15s}")
        public void refresh() {
            gauges.refresh();
        }
    }

    @Bean
    com.feige.v2.infrastructure.db.commerce.JooqErrandRiskSignalRepository errandRiskSignals(DSLContext dsl, CommercePolicy policy) {
        return new com.feige.v2.infrastructure.db.commerce.JooqErrandRiskSignalRepository(dsl, policy.settlementRetryDelay());
    }

    @Bean
    com.feige.v2.commerce.application.ErrandRiskMonitor errandRiskMonitor(ErrandOrderRepository orders,
            com.feige.v2.commerce.port.ErrandRiskSignalRepository signals,
            com.feige.v2.commerce.application.ErrandSlaTaskService tasks, CommercePolicy policy,
            TimeProvider time, com.feige.v2.kernel.tx.UnitOfWork transactions) {
        return new com.feige.v2.commerce.application.ErrandRiskMonitor(orders, signals, tasks,
                policy.systemOperatorId(), time, transactions);
    }

    @Bean
    com.feige.v2.bootstrap.event.ErrandRiskSweepWorker errandRiskSweepWorker(
            com.feige.v2.commerce.port.ErrandRiskSignalRepository signals,
            com.feige.v2.commerce.application.ErrandRiskMonitor monitor, TimeoutFailureLedger ledger,
            TimeoutFailureLedger.Policy failurePolicy, TimeProvider time,
            @Value("${feige.v2.commerce.timeout.batch-size:50}") int batchSize) {
        return new com.feige.v2.bootstrap.event.ErrandRiskSweepWorker(signals, monitor, ledger, failurePolicy, time, batchSize);
    }

    @Bean
    TimeoutFailureLedger.Policy timeoutFailurePolicy(
            @Value("${feige.v2.commerce.timeout.max-attempts:8}") int maxAttempts,
            @Value("${feige.v2.commerce.timeout.retry-backoff:2m}") Duration retryBackoff,
            @Value("${feige.v2.commerce.timeout.dead-letter-backoff:6h}") Duration deadLetterBackoff) {
        return new TimeoutFailureLedger.Policy(maxAttempts, retryBackoff, deadLetterBackoff);
    }

    /**
     * 超时任务调度器：把 {@code dueTimeouts/applyTimeout} 接进 {@code @EnableScheduling} 的调度循环。
     * 在此之前超时用例没有生产调用方——未付款单永不关单、库存永不释放、退款永不自动审核。
     *
     * <p>P1-4 起另接失败账 {@code TimeoutFailureLedger} 与退避口径：确定性失败的单据不再每 30 秒
     * 硬撞一次，而是按 {@code retry-backoff} 退避、达 {@code max-attempts} 转死信并按
     * {@code dead-letter-backoff} 低频重放（默认 2 分钟 / 8 次 / 6 小时：正常故障几轮内自愈，
     * 永久失败从 2880 次/天降到 4 次/天，且死信条数可从失败账读出告警）。
     */
    @Bean
    CommerceTimeoutDispatcher commerceTimeoutDispatcher(TradeApplicationService trades,
                                                        ErrandApplicationService errands,
                                                        TimeoutFailureLedger timeoutFailureLedger,
                                                        TimeProvider time,
                                                        @Value("${feige.v2.commerce.timeout.batch-size:50}")
                                                        int batchSize,
                                                        TimeoutFailureLedger.Policy failurePolicy) {
        return new CommerceTimeoutDispatcher(CommerceTimeoutDispatcher.TradeTimeouts.of(trades),
                CommerceTimeoutDispatcher.ErrandTimeouts.of(errands), timeoutFailureLedger,
                failurePolicy, time, batchSize);
    }

    /**
     * 定位轨迹扫尾调度器：把 {@code markStaleSweep}/{@code anonymizeExpired} 接进
     * {@code @EnableScheduling} 的调度循环。在此之前两条扫尾用例没有生产调用方——
     * 骑手失联无人标 STALE，保留期到期的坐标（合规承诺 1–30 天内清除）永不清除。
     */
    @Bean
    com.feige.v2.bootstrap.event.ErrandLocationSweepWorker errandLocationSweepWorker(
            com.feige.v2.commerce.application.ErrandLocationService locationService,
            com.feige.v2.commerce.application.ErrandHandoffService handoffService) {
        return new com.feige.v2.bootstrap.event.ErrandLocationSweepWorker(locationService, handoffService);
    }

    /**
     * 跑腿证据保留期收口循环（P2-34）：把 {@code restrictExpiredEvidence} 接进调度循环。
     *
     * <p>{@code errand_evidence.expires_at} 与 {@code visibility} 两个字段此前写了从不被读：
     * 保留期承诺不执行、可见范围形同虚设。参与方的实时过滤在 {@code visibleEvidence} 里
     * （不依赖本 worker），本循环负责把状态落成事实。
     */
    @Bean
    com.feige.v2.bootstrap.event.ErrandEvidenceRetentionWorker errandEvidenceRetentionWorker(
            com.feige.v2.commerce.application.ErrandEvidenceService evidenceService) {
        return new com.feige.v2.bootstrap.event.ErrandEvidenceRetentionWorker(evidenceService);
    }

    /**
     * 跑腿证据审核回写循环（ER-4）：把 {@code reconcilePendingEvidence} 接进调度循环。
     *
     * <p>证据提交时媒体尚未过审就落 {@code PENDING}，此后媒体出结论却没有回写点——{@code PENDING}
     * 永不推进、{@code REJECTED} 永不产生，REQUIRED 策略下订单卡死。本循环按媒体当前事实推进。
     */
    @Bean
    com.feige.v2.bootstrap.event.ErrandEvidenceReconciliationWorker errandEvidenceReconciliationWorker(
            com.feige.v2.commerce.application.ErrandEvidenceService evidenceService) {
        return new com.feige.v2.bootstrap.event.ErrandEvidenceReconciliationWorker(evidenceService);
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
                                                      int batchSize,
                                                      @Value("${feige.v2.commerce.settlement.worker-id:}")
                                                      String workerId) {
        // 租约署名必须逐副本互异：留空则启动期随机生成（与 OutboxDispatcher 的 worker-id 同纪律）。
        String effectiveWorkerId = workerId == null || workerId.isBlank()
                ? "settlement-" + java.util.UUID.randomUUID() : workerId.trim();
        return new CommerceSettlementWorker(settlements, settlementGateway,
                CommerceSettlementWorker.SecondhandSettlementReceipts.of(trades),
                CommerceSettlementWorker.ErrandSettlementReceipts.of(errands), effectiveWorkerId, batchSize);
    }

    // ------------------------------------------------------------------ V117/V118 二手社交运营域

    /** 卖家关注关系仓储（V117）。 */
    @Bean
    com.feige.v2.commerce.port.SellerFollowRepository commerceSellerFollows(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSellerFollowRepository(dsl);
    }

    /** 浏览足迹仓储（V117）。 */
    @Bean
    com.feige.v2.commerce.port.BrowseHistoryRepository commerceBrowseHistory(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqBrowseHistoryRepository(dsl);
    }

    /** 类目/成色字典仓储（V118）。 */
    @Bean
    com.feige.v2.commerce.port.SecondhandCatalogRepository commerceSecondhandCatalog(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.commerce.JooqSecondhandCatalogRepository(dsl);
    }

    /** 仲裁队列读端口（P2-7）：复用订单仓储的行映射解密。 */
    @Bean
    com.feige.v2.commerce.port.DisputeQueueReadPort commerceDisputeQueue(
            DSLContext dsl, com.feige.v2.commerce.port.SecondhandOrderRepository orders) {
        return new com.feige.v2.infrastructure.db.commerce.JooqDisputeQueueReadPort(dsl,
                (com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository) orders);
    }

    /** 关注卖家用例（P2-1）：复用社交域双向拉黑校验，并核验卖家归属当前租户。 */
    @Bean
    com.feige.v2.commerce.application.SellerFollowApplicationService sellerFollowService(
            com.feige.v2.commerce.port.SellerFollowRepository follows, TimeProvider time,
            com.feige.v2.social.application.UserBlockApplicationService userBlocks,
            com.feige.v2.commerce.port.SecondhandSellerDirectoryPort sellers,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        var service = new com.feige.v2.commerce.application.SellerFollowApplicationService(
                follows, time, userBlocks::requireNotBlocked, sellers);
        service.setActionDecisions(actionDecisions);
        return service;
    }

    /** 浏览足迹用例（P2-2）。 */
    @Bean
    com.feige.v2.commerce.application.BrowseHistoryApplicationService browseHistoryService(
            com.feige.v2.commerce.port.BrowseHistoryRepository history, TimeProvider time) {
        return new com.feige.v2.commerce.application.BrowseHistoryApplicationService(history, time);
    }

    /** 类目/成色用例（P2-5）。 */
    @Bean
    com.feige.v2.commerce.application.SecondhandCatalogApplicationService secondhandCatalogService(
            com.feige.v2.commerce.port.SecondhandCatalogRepository catalog, TimeProvider time) {
        return new com.feige.v2.commerce.application.SecondhandCatalogApplicationService(catalog, time);
    }
}

package com.feige.v2.bootstrap.config;

import java.time.Duration;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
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
        return new CommerceConfiguration.PortBundle(secondhandOrders, secondhandListings, errandOrders, reservations,
                settlements, payments, riderEligibility, riderProfiles, riderDocuments, notifications, idempotency,
                events, audit, identifiers, time);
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
                                                            @Value("${feige.v2.errand.rider-terms-version:"
                                                                    + CommerceConfiguration.DEFAULT_RIDER_TERMS_VERSION
                                                                    + "}") String riderTermsVersion) {
        return configuration.compose(ports, unitOfWork, riderTermsVersion);
    }

    @Bean
    TradeApplicationService tradeApplicationService(CommerceConfiguration.CommerceServices services) {
        return services.trades();
    }

    @Bean
    ErrandApplicationService errandApplicationService(CommerceConfiguration.CommerceServices services) {
        return services.errands();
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
}

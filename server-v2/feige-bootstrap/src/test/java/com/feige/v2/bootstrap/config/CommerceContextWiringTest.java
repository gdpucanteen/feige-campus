package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Base64;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandMeetingService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommerceConfiguration;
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
import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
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
import com.feige.v2.infrastructure.event.OutboxAppenders;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 交易竖切片装配验证（五上下文生产组装缺口之一）。
 *
 * <p>不起真库——jOOQ 适配器在装配期只被构造，不触库，DSLContext 用替身即可；
 * 本测试证明的是"端口→适配器→compose"这条链在真实 Spring 装配下能刷新成功、
 * 两个应用服务来自同一份 compose（共享幂等仓储与订单号发生器）。
 * 真库行为由竖切片 IT 覆盖（commerce 域已有 SecondhandStateMachineTest / ErrandSettlementIdempotencyTest）。
 */
class CommerceContextWiringTest {

    private static final String AES_B64 = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String HMAC_B64 = Base64.getEncoder().encodeToString(new byte[33]);

    @Configuration(proxyBeanMethods = false)
    static class SupportBeans {

        /** 成长事件端口（V112）：各竖切片服务的可选协作者；生产由身份配置装配，装配测试用 NOOP。 */
        @Bean
        com.feige.v2.kernel.growth.GrowthEventPort growthEventPort() {
            return com.feige.v2.kernel.growth.GrowthEventPort.NOOP;
        }

        @Bean
        V2Secrets v2Secrets() {
            return new V2Secrets(
                    new V2Secrets.Jwt("0123456789abcdef0123456789abcdef", "fedcba9876543210fedcba9876543210fed",
                            "feige-campus-v2", Duration.ofMinutes(15), Duration.ofDays(30)),
                    new V2Secrets.Crypto(AES_B64, HMAC_B64));
        }

        @Bean
        org.jooq.DSLContext dsl() {
            // 装配期只构造适配器，不触库；替身满足构造参数即可
            return org.mockito.Mockito.mock(org.jooq.DSLContext.class);
        }

        @Bean
        tools.jackson.databind.json.JsonMapper jsonMapper() {
            return tools.jackson.databind.json.JsonMapper.builder().build();
        }

        /** commerceSettlementWorker 依赖 platform 的资金结算端口；装配测试不起 money 侧，替身即可。 */
        @Bean
        com.feige.v2.platform.port.SettlementGateway settlementGateway() {
            return org.mockito.Mockito.mock(com.feige.v2.platform.port.SettlementGateway.class);
        }

        @Bean
        com.feige.v2.money.application.LedgerApplicationService ledgerApplicationService() {
            return org.mockito.Mockito.mock(com.feige.v2.money.application.LedgerApplicationService.class);
        }

        @Bean
        com.feige.v2.platform.operation.AgreementService agreementService() {
            return org.mockito.Mockito.mock(com.feige.v2.platform.operation.AgreementService.class);
        }

        /** V41 二手准入策略的认证快照端口依赖身份应用服务；本测试不起 identity 装配，替身即可。 */
        @Bean
        com.feige.v2.identity.application.StudentVerificationApplicationService studentVerificationApplicationService() {
            return org.mockito.Mockito.mock(com.feige.v2.identity.application.StudentVerificationApplicationService.class);
        }

        /** 内容服务新增的租户归属依赖（V196 校规工作流）：本测试不起 identity 装配，替身即可。 */
        @Bean
        com.feige.v2.identity.application.TenantApplicationService tenantApplicationService() {
            return org.mockito.Mockito.mock(com.feige.v2.identity.application.TenantApplicationService.class);
        }

        /** 校规工作流决策端口（V196）：生产由 identity 配置提供，切片测试用替身。 */
        @Bean
        com.feige.v2.contracts.access.ActionDecisionPort actionDecisionPort() {
            return org.mockito.Mockito.mock(com.feige.v2.contracts.access.ActionDecisionPort.class);
        }

        @Bean
        com.feige.v2.kernel.pagination.CursorCodec cursorCodec() {
            return new com.feige.v2.kernel.pagination.CursorCodec(new byte[32], Duration.ofHours(1));
        }

        /** V46 观测端口：装配测试不起 Micrometer，noop 即语义事件零开销形态。 */
        @Bean
        com.feige.v2.kernel.observability.V2Metrics v2Metrics() {
            return com.feige.v2.kernel.observability.V2Metrics.noop();
        }

        /**
         * V173/V177 资金侧的可变接线位：本类不起 {@code V2MoneyConfiguration}（那会连带拉起钱包/结算一整套），
         * 但交易组合器要拿这两个持有者在 compose 之后 bind（提现闸门的减项）。持有者自身就是
         * "未 bind 前恒为零"的空壳，与生产同名 @Bean 语义一致，不是替身。
         */
        @Bean
        V2MoneyConfiguration.PayoutHoldLookup payoutHoldLookup() {
            return new V2MoneyConfiguration.PayoutHoldLookup();
        }

        @Bean
        V2MoneyConfiguration.SellerDebtLookup sellerDebtLookup() {
            return new V2MoneyConfiguration.SellerDebtLookup();
        }


        /** Search mirror substitute keeps this wiring test database-free. */
        @Bean
        com.feige.v2.platform.port.SearchMirrorStore searchMirrorStore() {
            return org.mockito.Mockito.mock(com.feige.v2.platform.port.SearchMirrorStore.class);
        }

        /**
         * 人审 SLA Gauge 随 {@code V2ContentConfiguration} 一并入场（本类把内容装配也拉进来了），
         * 它硬依赖 {@code MeterRegistry}；真应用由 actuator 装配提供，本上下文不起 Micrometer
         * ⇒ 补一个空注册中心，否则本类五条断言全成空转。
         */
        @Bean
        io.micrometer.core.instrument.MeterRegistry meterRegistry() {
            return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class PlatformNotificationSupportBeans {

        @Bean
        com.feige.v2.platform.notification.NotificationApplicationService platformNotificationApplicationService() {
            return mock(com.feige.v2.platform.notification.NotificationApplicationService.class);
        }
    }

    private ApplicationContextRunner runner() {
        // V2InfrastructureConfiguration 一并入场：commerceEvents（OutboxAppenders.ForCommerce）、
        // AesGcmCipher 与 TimeProvider 都由它提供，单独测本配置会漏掉真实依赖边（照 EventTransportWiringTest）。
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .setConversionService(ApplicationConversionService.getSharedInstance()))
                .withUserConfiguration(SupportBeans.class, V2InfrastructureConfiguration.class,
                        V2ContentConfiguration.class, V2SocialConfiguration.class, V2CommerceConfiguration.class,
                        V2SecondhandHandoffConfiguration.class, V2SecondhandMeetingConfiguration.class,
                        SecondhandCampaignSubsidyConfiguration.class);
    }

    @Test
    @DisplayName("上下文刷新成功：十三个 jOOQ 端口适配器全部落位，四个用例入口同时存在")
    void contextStartsWithCommerceServices() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(com.feige.v2.platform.notification.NotificationApplicationService.class);
            assertThat(context).hasSingleBean(TradeApplicationService.class);
            assertThat(context).hasSingleBean(ErrandApplicationService.class);
            assertThat(context).hasSingleBean(SecondhandListingApplicationService.class);
            assertThat(context).hasSingleBean(SecondhandMeetingService.class);
            assertThat(context).hasSingleBean(com.feige.v2.commerce.application.SecondhandHandoffService.class);
            assertThat(context).hasSingleBean(RiderApplicationService.class);
            assertThat(context).hasSingleBean(CommerceConfiguration.CommerceServices.class);
            assertThat(context).hasSingleBean(CommerceConfiguration.PortBundle.class);
            assertThat(context).hasSingleBean(com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort.class);
            assertThat(context.getBean(com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort.class))
                    .isInstanceOf(com.feige.v2.infrastructure.db.commerce.LedgerSecondhandCampaignSubsidyAccounting.class);
        });
    }

    @Test
    @DisplayName("platform 通知服务存在时，commerce 可选商品提醒走统一通知编排")
    void optionalSecondhandReminderUsesPlatformNotificationServiceWhenAvailable() {
        runner().withUserConfiguration(PlatformNotificationSupportBeans.class).run(context -> {
            assertThat(context).hasNotFailed();
            var platformNotifications = context.getBean(
                    com.feige.v2.platform.notification.NotificationApplicationService.class);
            var listingId = com.feige.v2.kernel.id.PublicId.random();
            context.getBean(NotificationPort.class).notify(NotificationPort.Notice.listing(
                    1001L, com.feige.v2.kernel.id.PublicId.random(),
                    SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED, listingId,
                    java.util.Map.of("title", "教材", "priceLabel", "¥8.00"),
                    java.time.Instant.parse("2026-12-07T02:00:00Z"))
                    .withDedupeDiscriminator("subscription-id"));

            verify(platformNotifications).notifyRecipient(argThat(command ->
                    SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED.equals(command.kind())
                            && "listing".equals(command.targetType())
                            && listingId.equals(command.targetId())
                            && "subscription-id".equals(command.dedupeToken())));
        });
    }

    @Test
    @DisplayName("只 compose 一次：四个用例入口共享同一份 CommerceServices（同一套幂等仓储与订单号发生器）")
    void servicesComeFromSingleCompose() {
        runner().run(context -> {
            CommerceConfiguration.CommerceServices services =
                    context.getBean(CommerceConfiguration.CommerceServices.class);
            assertThat(context.getBean(TradeApplicationService.class)).isSameAs(services.trades());
            assertThat(context.getBean(ErrandApplicationService.class)).isSameAs(services.errands());
            assertThat(context.getBean(SecondhandListingApplicationService.class)).isSameAs(services.listings());
            assertThat(context.getBean(RiderApplicationService.class)).isSameAs(services.riders());
        });
    }

    @Test
    @DisplayName("端口→适配器映射正确：十三个端口各自落到 db/commerce 的 jOOQ 实现")
    void adaptersAreMappedToJooqImplementations() {
        runner().run(context -> {
            assertThat(context.getBean(SecondhandOrderRepository.class))
                    .isInstanceOf(JooqSecondhandOrderRepository.class);
            assertThat(context.getBean(SecondhandListingRepository.class))
                    .isInstanceOf(JooqSecondhandListingRepository.class);
            assertThat(context.getBean(ErrandOrderRepository.class)).isInstanceOf(JooqErrandOrderRepository.class);
            assertThat(context.getBean(ReservationRepository.class)).isInstanceOf(JooqReservationRepository.class);
            assertThat(context.getBean(IdempotentCommandRepository.class))
                    .isInstanceOf(JooqIdempotentCommandRepository.class);
            assertThat(context.getBean(SettlementCommandPort.class)).isInstanceOf(JooqSettlementCommandQueue.class);
            assertThat(context.getBean(PaymentQueryPort.class)).isInstanceOf(JooqPaymentQuery.class);
            assertThat(context.getBean(RiderEligibilityPort.class)).isInstanceOf(JooqRiderEligibility.class);
            assertThat(context.getBean(RiderProfileRepository.class)).isInstanceOf(JooqRiderProfileRepository.class);
            assertThat(context.getBean(RiderDocumentRepository.class)).isInstanceOf(JooqRiderDocumentRepository.class);
            assertThat(context.getBean(NotificationPort.class)).isInstanceOf(JooqCommerceNotifier.class);
            assertThat(context.getBean(OrderNumberGenerator.class)).isInstanceOf(JooqOrderNumberAllocator.class);
            assertThat(context.getBean(AuditTrailPort.class)).isInstanceOf(JooqStateMoveAudit.class);
        });
    }

    @Test
    @DisplayName("事件出口复用 V2InfrastructureConfiguration 的 commerceEvents（OutboxAppenders.ForCommerce）")
    void domainEventsGoThroughSharedOutboxAppender() {
        runner().run(context -> {
            assertThat(context).hasSingleBean(DomainEventPublisher.class);
            assertThat(context.getBean(DomainEventPublisher.class)).isInstanceOf(OutboxAppenders.ForCommerce.class);
            assertThat(context.getBean(CommerceConfiguration.PortBundle.class).events())
                    .isSameAs(context.getBean(DomainEventPublisher.class));
        });
    }

    @Test
    @DisplayName("系统执行者身份可覆写：配置 UUID 后审计署名稳定，非法值在装配期即失败")
    void systemOperatorIsConfigurable() {
        runner()
                .withPropertyValues("feige.v2.commerce.system-operator-id=01988880-8888-7000-8000-0000000000ff")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(CommerceConfiguration.class).policy().systemOperatorId().value())
                            .isEqualTo("01988880-8888-7000-8000-0000000000ff");
                });
        runner()
                .withPropertyValues("feige.v2.commerce.system-operator-id=not-a-uuid")
                .run(context -> assertThat(context).hasFailed());
    }
}

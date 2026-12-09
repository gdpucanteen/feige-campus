package com.feige.v2.bootstrap.config;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.feige.v2.bootstrap.event.MoneyJobDispatcher;
import com.feige.v2.infrastructure.channel.TianqueCallbackVerifier;
import com.feige.v2.infrastructure.channel.TianqueChannelGateway;
import com.feige.v2.infrastructure.channel.TianquePaaSCallbackVerifier;
import com.feige.v2.infrastructure.channel.TianquePaaSGateway;
import com.feige.v2.infrastructure.channel.WechatPayGateway;
import com.feige.v2.infrastructure.channel.WechatPayV3Crypto;
import com.feige.v2.infrastructure.channel.WechatPayV3CallbackVerifier;
import com.feige.v2.infrastructure.db.money.JooqCallbackInboxRepository;
import com.feige.v2.infrastructure.db.money.JooqChannelStatementRepository;
import com.feige.v2.infrastructure.db.money.JooqChannelStatementStore;
import com.feige.v2.infrastructure.db.money.JooqCompensationCaseRepository;
import com.feige.v2.infrastructure.db.money.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.MoneyLockContentionGuard;
import com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail;
import com.feige.v2.infrastructure.db.money.JooqMoneyDurableJobRepository;
import com.feige.v2.infrastructure.db.money.JooqPaymentOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqRefundOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqSettlementRepository;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.application.ReconciliationApplicationService;
import com.feige.v2.money.application.MerchantStatementCalendar;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyConfiguration;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.config.PaymentChannelSelection;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.CallbackInboxRepository;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.ChannelRoutingCallbackVerifier;
import com.feige.v2.money.port.ChannelRoutingPaymentGateway;
import com.feige.v2.money.port.ChannelStatementStore;
import com.feige.v2.money.port.CompensationCaseRepository;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.IdempotentCommandRepository;
import com.feige.v2.money.port.LedgerRepository;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.PaymentOrderRepository;
import com.feige.v2.money.port.ReconciliationPort;
import com.feige.v2.money.port.RefundOrderRepository;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.money.port.UnconfiguredCallbackSignatureVerifier;
import com.feige.v2.money.port.UnconfiguredPaymentGateway;
import com.feige.v2.money.port.WalletRepository;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 资金上下文的装配：十一个 jOOQ 仓储 + 审计适配器 + {@link MoneyConfiguration#compose}
 * 得到七个应用服务。解开 {@code PaymentCallbackController} 缺
 * {@code PaymentCallbackApplicationService} Bean 的启动阻塞。
 *
 * <p>本文件是 money"端口→适配器"的唯一映射处。与 {@link V2IdentityConfiguration} 同款护栏：
 * 任何 if/else、任何查询条件、任何资金判定出现在这里，都说明业务规则漏到了装配层。
 * {@code money.port.DomainEventPublisher}（outbox）已由 V2InfrastructureConfiguration 注册，
 * 此处不重复。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({V2MoneyConfiguration.V2WechatPayProperties.class,
        V2MoneyConfiguration.V2TianquePayProperties.class,
        V2MoneyConfiguration.V2TenantChannelProperties.class})
public class V2MoneyConfiguration {

    private static final Logger log = LoggerFactory.getLogger(V2MoneyConfiguration.class);

    /** 游标签名密钥的域分离标签：换标签即换钥，与 refresh 摘要、限流摘要互不可冒充。 */
    private static final String CURSOR_KEY_DOMAIN = "feige.v2.money.cursor.v1";

    // ---------------------------------------------------------------- 游标与仓储适配器

    /**
     * 账本/订单/账单分页游标的签名编解码器。
     *
     * <p>密钥从 {@link V2Secrets} 的 refresh 密钥<b>域分离派生</b>
     * （HMAC-SHA256(key=refresh, message=固定标签)）而不是直接复用任何一把原始密钥：
     * 直接复用会让"能验签游标的人就等于握有 refresh 摘要密钥"，一把钥两种用途互相泄漏
     * （V2Secrets 自己就按这个理由拒绝 access/refresh 同钥）；派生输出 32 字节，
     * 原始密钥保持只服务各自原用途，轮换 refresh 密钥时游标自然全部失效（10 分钟 TTL，
     * 用户最多重翻一页）。新增 CursorCodec Bean 的其他上下文应使用自己的域标签派生，
     * 或复用本 Bean 时保持同一密钥——绝不各自发明第二套密钥来源。
     *
     * <p>命名带 money 前缀：CursorCodec 是 kernel 原语而非 money 端口，其他上下文后续
     * 装配若各自注册，按类型注入会歧义；本类内部注入一律以 {@code @Qualifier} 钉住。
     */
    @Bean
    CursorCodec moneyCursorCodec(V2Secrets secrets,
                                 @Value("${feige.v2.money.cursor-ttl:10m}") Duration ttl) {
        return new CursorCodec(deriveCursorSecret(secrets), ttl);
    }

    @Bean
    LedgerRepository moneyLedgerRepository(DSLContext dsl,
                                           @Qualifier("moneyCursorCodec") CursorCodec cursors,
                                           TimeProvider time,
                                           ObjectProvider<V2Metrics> metrics) {
        JooqLedgerRepository repository = new JooqLedgerRepository(dsl, cursors, time);
        repository.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return repository;
    }

    @Bean
    WalletRepository moneyWalletRepository(DSLContext dsl, TimeProvider time) {
        return new JooqWalletRepository(dsl, time);
    }

    @Bean
    PaymentOrderRepository paymentOrderRepository(DSLContext dsl,
                                                  @Qualifier("moneyCursorCodec") CursorCodec cursors,
                                                  TimeProvider time) {
        return new JooqPaymentOrderRepository(dsl, cursors, time);
    }

    @Bean
    RefundOrderRepository refundOrderRepository(DSLContext dsl) {
        return new JooqRefundOrderRepository(dsl);
    }

    @Bean
    CallbackInboxRepository callbackInboxRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqCallbackInboxRepository(dsl, cipher);
    }

    @Bean
    SettlementRepository settlementRepository(DSLContext dsl,
                                              @Qualifier("moneyCursorCodec") CursorCodec cursors,
                                              TimeProvider time) {
        return new JooqSettlementRepository(dsl, cursors, time);
    }

    @Bean
    CompensationCaseRepository compensationCaseRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqCompensationCaseRepository(dsl, cipher);
    }

    @Bean
    IdempotentCommandRepository moneyIdempotentCommandRepository(
            DSLContext dsl, AesGcmCipher cipher,
            @Value("${feige.v2.money.idempotency.retention:7d}") Duration retention,
            ObjectProvider<V2Metrics> metrics) {
        JooqIdempotentCommandRepository repository = new JooqIdempotentCommandRepository(dsl, cipher, retention);
        repository.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return repository;
    }

    @Bean
    DurableJobPort moneyDurableJobPort(DSLContext dsl, TimeProvider time,
            ObjectProvider<V2Metrics> metrics) {
        JooqMoneyDurableJobRepository repository = new JooqMoneyDurableJobRepository(dsl, time);
        repository.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return repository;
    }

    @Bean
    ReconciliationPort channelStatementRepository(DSLContext dsl,
                                                  @Qualifier("moneyCursorCodec") CursorCodec cursors,
                                                  TimeProvider time) {
        return new JooqChannelStatementRepository(dsl, cursors, time);
    }

    /** 账单导入写半区：幂等导入，同键不同内容 CONFLICT 转人工（对账可复核性的根基）。 */
    @Bean
    ChannelStatementStore channelStatementStore(DSLContext dsl, TimeProvider time) {
        return new JooqChannelStatementStore(dsl, time);
    }

    /** 资金审计：security_event（append-only，与业务写同事务），映射理由见适配器 javadoc。 */
    @Bean
    AuditTrailPort moneyAuditTrail(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqMoneyAuditTrail(dsl, cipher);
    }

    // ---------------------------------------------------------------- 渠道出口（真网关 / 拒绝式桩二选一）

    /**
     * 微信支付真网关：{@code feige.v2.payment.wechat.enabled=true} 时注册。
     * 证书五参与 V2InfrastructureConfiguration 的验签器读同一批配置键，
     * 缺参让上下文刷新失败——渠道密钥绝不允许"缺了就跳过"的兜底。
     */
    /**
     * 以具体类型声明：{@link #paymentGatewayPort} 的多渠道路由要按具体类型收集各渠道网关
     * （JooqReactionRepository 同款口径——端口注入命中路由组合器，具体注入命中本 Bean）。
     */
    @Bean
    @ConditionalOnProperty(prefix = "feige.v2.payment.wechat", name = "enabled", havingValue = "true")
    WechatPayGateway wechatPayGateway(V2WechatPayProperties props, TimeProvider time,
                                      ObjectProvider<V2Metrics> metrics) {
        WechatPayV3Crypto crypto = wechatCrypto(props);
        WechatPayGateway gateway = new WechatPayGateway(crypto,
                WechatPayGateway.jdkTransport(props.connectTimeout()), time,
                props.appId().trim(), props.notifyUrl().trim(), props.refundNotifyUrl(), props.baseUrl(),
                props.connectTimeout(), props.readTimeout(), props.maxRetries());
        gateway.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        return gateway;
    }

    /**
     * 天阙渠道网关：{@code feige.v2.payment.tianque.enabled=true} 时注册，按
     * {@code protocol} 二选一——
     * <ul>
     *   <li>{@code paas}（PaaS 开放平台，RSA 通用报文）：{@link TianquePaaSGateway} 出站齐全
     *       （统一下单/查询/退款/退款查询），回调半区是 {@link TianquePaaSCallbackVerifier}；</li>
     *   <li>{@code legacy-md5}（历史聚合渠道，缺省）：{@link TianqueChannelGateway} 只有回调半区，
     *       出站显式拒绝——保持既有部署行为不变。</li>
     * </ul>
     * 按具名 Bean（端口类型 + {@code @Qualifier("tianqueChannelGateway")}）供
     * {@link #paymentGatewayPort} 的多渠道路由收集。
     */
    @Bean(name = "tianqueChannelGateway")
    @ConditionalOnProperty(prefix = "feige.v2.payment.tianque", name = "enabled", havingValue = "true")
    PaymentGatewayPort tianqueChannelGateway(V2TianquePayProperties props, TimeProvider time) {
        if (props.isPaas()) {
            return new TianquePaaSGateway(WechatPayGateway.jdkTransport(props.connectTimeout()), time,
                    props.orgId(), props.gatewayUrl(), props.appid(), props.notifyUrl(), props.trmIp(),
                    props.merchantPrivateKey(), props.platformPublicKey(),
                    props.connectTimeout(), props.readTimeout(), props.maxRetries());
        }
        return new TianqueChannelGateway();
    }

    /**
     * 渠道运行时注册表（V119 凭据保险柜的活事实）：启动时由环境装配播种，后台保存凭据/
     * 翻开关后原子换入。主端口与验签端口都改为注册表背书（见 {@link #paymentGatewayPort}），
     * 让"上传保存/启停"无需重启即时生效。
     */
    @Bean
    com.feige.v2.money.config.RuntimeChannelRegistry runtimeChannelRegistry(
            org.springframework.beans.factory.ObjectProvider<WechatPayGateway> wechat,
            @Qualifier("tianqueChannelGateway")
            org.springframework.beans.factory.ObjectProvider<PaymentGatewayPort> tianque,
            org.springframework.beans.factory.ObjectProvider<WechatPayV3CallbackVerifier> wechatVerifier,
            @Qualifier("tianqueCallbackVerifier")
            org.springframework.beans.factory.ObjectProvider<CallbackSignatureVerifier> tianqueVerifier) {
        com.feige.v2.money.config.RuntimeChannelRegistry registry =
                new com.feige.v2.money.config.RuntimeChannelRegistry();
        WechatPayGateway wechatGateway = wechat.getIfAvailable();
        if (wechatGateway != null) {
            registry.register(PaymentChannel.WECHAT, wechatGateway, wechatVerifier.getIfAvailable(),
                    true, com.feige.v2.money.config.RuntimeChannelRegistry.Source.ENV);
        }
        PaymentGatewayPort tianqueGateway = tianque.getIfAvailable();
        if (tianqueGateway != null) {
            registry.register(PaymentChannel.TIANQUE, tianqueGateway, tianqueVerifier.getIfAvailable(),
                    true, com.feige.v2.money.config.RuntimeChannelRegistry.Source.ENV);
        }
        if (wechatGateway == null && tianqueGateway == null) {
            log.warn("运行时渠道注册表为空：未配置任何支付渠道（feige.v2.payment.wechat/tianque.enabled "
                    + "均未开启）。可在管理后台保存凭据（保险柜）或配置部署环境后启用。");
        }
        return registry;
    }

    /**
     * 主端口（{@code @Primary}）：注册表背书的动态委托。每次外呼按渠道解析"当前"网关
     * ——环境播种或保险柜换入；未注册渠道按缺配置 503（与启动期拒绝式桩同一语义，
     * 裁决点挪到调用期以支持热切换）。装配测试经 {@link RegistryBackedPaymentGateway#current}
     * 断言各渠道当前网关。
     */
    @Bean
    @org.springframework.context.annotation.Primary
    PaymentGatewayPort paymentGatewayPort(com.feige.v2.money.config.RuntimeChannelRegistry registry) {
        return new com.feige.v2.money.port.RegistryBackedPaymentGateway(registry);
    }

    /**
     * 凭据保险柜的管理面（V119）：DB 加密凭据 + 运行时热切换 + 启停 kill switch。
     * 加密密钥从 refresh 密钥域分离派生（与游标同法不同标签）——轮换 refresh 密钥后
     * 旧密文解不开，自动回退部署环境装配并在状态页点名（fail-closed，不 fail-open）。
     */
    @Bean
    com.feige.v2.infrastructure.channel.PaymentChannelConfigManagerImpl paymentChannelConfigManager(
            org.jooq.DSLContext dsl, V2Secrets secrets, TimeProvider time,
            com.feige.v2.money.config.RuntimeChannelRegistry registry,
            V2WechatPayProperties wechatProps, V2TianquePayProperties tianqueProps) {
        com.feige.v2.infrastructure.channel.EncryptedChannelBundleCodec codec =
                new com.feige.v2.infrastructure.channel.EncryptedChannelBundleCodec(
                        new com.feige.v2.infrastructure.security.AesGcmCipher(
                                deriveVaultSecret(secrets)));
        boolean wechatEnvReady = wechatProps.enabled();
        boolean tianqueEnvReady = tianqueProps.enabled() && tianqueProps.isPaas();
        com.feige.v2.infrastructure.channel.PaymentChannelConfigManagerImpl manager =
                new com.feige.v2.infrastructure.channel.PaymentChannelConfigManagerImpl(
                        new com.feige.v2.infrastructure.db.money.JooqPaymentChannelConfigStore(dsl, time),
                        codec, registry,
                        new com.feige.v2.infrastructure.channel.PaymentChannelConfigManagerImpl.GatewayBuildParams(
                                wechatProps.notifyUrl() == null ? "" : wechatProps.notifyUrl(),
                                wechatProps.refundNotifyUrl(),
                                wechatProps.baseUrl(), wechatProps.connectTimeout(),
                                wechatProps.readTimeout(), wechatProps.maxRetries(),
                                tianqueProps.notifyUrl() == null ? "" : tianqueProps.notifyUrl(),
                                tianqueProps.trmIp() == null ? "127.0.0.1" : tianqueProps.trmIp()),
                        new com.feige.v2.infrastructure.channel.PaymentChannelConfigManagerImpl.EnvPresence(
                                wechatEnvReady, tailOf(wechatProps.appId()), tailOf(wechatProps.merchantId()),
                                tianqueEnvReady, tailOf(tianqueProps.orgId()), tailOf(tianqueProps.appid())),
                        time);
        // 启动装载：DB 行覆盖环境装配（空束行只恢复开关；解密失败回退环境并在状态点名）。
        // 装配期读库异常不阻断启动——保险柜读不出来时回退部署环境装配（fail-closed 到基线），
        // 状态页通过 manager 重试可见；管理面保存动作会再次触发装载。
        try {
            manager.reloadFromStore();
        } catch (RuntimeException ex) {
            log.error("支付渠道保险柜启动装载失败，按部署环境装配继续启动", ex);
        }
        return manager;
    }

    /** 保险柜加密密钥的域分离标签：与游标同法不同标签，互不可冒充。 */
    private static final String VAULT_KEY_DOMAIN = "feige.v2.payment.config.v1";

    private static byte[] deriveVaultSecret(V2Secrets secrets) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secrets.jwtRefreshKey(), "HmacSHA256"));
            return mac.doFinal(VAULT_KEY_DOMAIN.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("凭据保险柜密钥派生失败", ex);
        }
    }

    private static String tailOf(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= 4 ? "****" : "****" + trimmed.substring(trimmed.length() - 4);
    }

    /** 装配决策（包内可见供装配测试直测）：见 {@link #paymentGatewayPort} 的语义说明。 */
    public static PaymentGatewayPort assemblePaymentGateway(WechatPayGateway wechatGateway,
                                                     PaymentGatewayPort tianqueGateway) {
        if (wechatGateway != null && tianqueGateway != null) {
            return new ChannelRoutingPaymentGateway(Map.of(PaymentChannel.WECHAT, wechatGateway,
                    PaymentChannel.TIANQUE, tianqueGateway));
        }
        if (wechatGateway != null) {
            return wechatGateway;
        }
        if (tianqueGateway != null) {
            return tianqueGateway;
        }
        log.warn("PaymentGatewayPort 使用拒绝式实现：未配置任何支付渠道（feige.v2.payment.wechat.enabled / "
                + "feige.v2.payment.tianque.enabled 均未开启），渠道下单/查询/退款/回调确认一律返回 "
                + "CAPABILITY_NOT_CONFIGURED。接入渠道后请开启配置。");
        return new UnconfiguredPaymentGateway();
    }

    /**
     * 天阙回调验签器：{@code feige.v2.payment.tianque.enabled=true} 时注册，与网关同一
     * {@code protocol} 二选一——PaaS 用平台公钥 RSA 验签（{@link TianquePaaSCallbackVerifier}），
     * 历史协议用商户密钥 MD5 验签（{@link TianqueCallbackVerifier}，单商户渠道）。
     * 缺参让上下文刷新失败（fail-closed，无默认密钥兜底）。具名 Bean 供
     * {@link #paymentCallbackSignatureVerifier} 路由收集；微信真验签器在
     * V2InfrastructureConfiguration（同前缀互补条件）。
     */
    @Bean(name = "tianqueCallbackVerifier")
    @ConditionalOnProperty(prefix = "feige.v2.payment.tianque", name = "enabled", havingValue = "true")
    CallbackSignatureVerifier tianqueCallbackSignatureVerifier(V2TianquePayProperties props) {
        if (props.isPaas()) {
            return new TianquePaaSCallbackVerifier(props.platformPublicKey());
        }
        return new TianqueCallbackVerifier(props.merchantId(), props.merchantKey());
    }

    /**
     * 回调验签端口（{@code @Primary}）：注册表背书——验签器随凭据保存热切换，与网关同一事实源。
     * 未装配渠道返回未验证结论（交付层拒收，供应商自动重试）。
     */
    @Bean
    @org.springframework.context.annotation.Primary
    CallbackSignatureVerifier paymentCallbackSignatureVerifier(
            com.feige.v2.money.config.RuntimeChannelRegistry registry) {
        return new com.feige.v2.money.port.RegistryBackedCallbackVerifier(registry);
    }

    /** 装配决策（包内可见供装配测试直测）：见 {@link #paymentCallbackSignatureVerifier} 的语义说明。 */
    public static CallbackSignatureVerifier assembleCallbackVerifier(WechatPayV3CallbackVerifier wechatVerifier,
                                                              CallbackSignatureVerifier tianqueVerifier) {
        if (wechatVerifier != null && tianqueVerifier != null) {
            return new ChannelRoutingCallbackVerifier(Map.of(PaymentChannel.WECHAT, wechatVerifier,
                    PaymentChannel.TIANQUE, tianqueVerifier));
        }
        if (wechatVerifier != null) {
            return wechatVerifier;
        }
        if (tianqueVerifier != null) {
            return tianqueVerifier;
        }
        log.warn("CallbackSignatureVerifier 使用拒绝式实现：未配置任何渠道的支付验签材料，"
                + "供应商回调将收到 CAPABILITY_NOT_CONFIGURED(503) 并按供应商协议自动重试。");
        return new UnconfiguredCallbackSignatureVerifier();
    }

    // ---------------------------------------------------------------- 组装

    @Bean
    MoneyConfiguration.PortBundle moneyPorts(LedgerRepository ledger,
                                             WalletRepository wallets,
                                             PaymentOrderRepository orders,
                                             RefundOrderRepository refunds,
                                             CallbackInboxRepository inbox,
                                             SettlementRepository settlements,
                                             CompensationCaseRepository cases,
                                             IdempotentCommandRepository idempotency,
                                             DurableJobPort jobs,
                                             ReconciliationPort channelBooks,
                                             ChannelStatementStore statements,
                                             PaymentGatewayPort gateway,
                                             CallbackSignatureVerifier verifier,
                                             com.feige.v2.money.port.DomainEventPublisher events,
                                             AuditTrailPort audit,
                                             TimeProvider time) {
        return new MoneyConfiguration.PortBundle(ledger, wallets, orders, refunds, inbox, settlements, cases,
                idempotency, jobs, channelBooks, statements, gateway, verifier, events, audit, time);
    }

    /**
     * 生产默认值：{@code MoneyPolicy.defaults()} + 商户号的两向配置（按渠道各自互相印证）。
     *
     * <p>反向是商户号→租户：微信的 {@code feige.v2.payment.wechat.merchant-tenants} 与天阙 PaaS 的
     * {@code feige.v2.payment.tianque.merchant-tenants} 在这里合并成回调归属的唯一事实——同一
     * 商户号在两个渠道指向不同租户即启动失败（归属歧义不允许存在）。未登记时回调按
     * PAYMENT_CALLBACK_MERCHANT_MISMATCH 拒收——绝不猜测归属；正向是租户→下单商户号
     * （各自渠道的 {@code tenant-merchants}），未登记时该渠道充值/下单一律 503。
     * 两向必须互相印证，{@link MerchantRouting#forChannels} 在装配期就校验，
     * 半配置的环境起不来而不是等到第一笔钱对不上才发现。
     */
    @Bean
    MoneyConfiguration moneyConfiguration(V2WechatPayProperties props, V2TianquePayProperties tianqueProps) {
        if (tianqueProps.enabled() && !tianqueProps.isPaas()) {
            // legacy-md5：历史协议单商户，商户号必须钉进微信侧 merchant-tenants（既有口径）。
            if (!props.merchantTenants()
                    .containsKey(tianqueProps.merchantId() == null ? "" : tianqueProps.merchantId().trim())) {
                throw new IllegalStateException("feige.v2.payment.tianque.enabled=true 时，商户号 "
                        + (tianqueProps.merchantId() == null ? "(空)" : tianqueProps.merchantId().trim())
                        + " 必须登记进 feige.v2.payment.wechat.merchant-tenants 才能归属租户（fail-closed）");
            }
            if (!tianqueProps.merchantTenants().isEmpty() || !tianqueProps.tenantMerchants().isEmpty()) {
                throw new IllegalStateException("天阙 protocol=legacy-md5 不支持商户号双向映射："
                        + "feige.v2.payment.tianque.merchant-tenants/tenant-merchants 仅 PaaS 协议使用，"
                        + "配置了它们请把 feige.v2.payment.tianque.protocol 置为 paas");
            }
        }
        MerchantRouting routing = tianqueProps.isPaas()
                ? MerchantRouting.forChannels(props.merchantTenants(), props.tenantMerchants(),
                        tianqueProps.merchantTenants(), tianqueProps.tenantMerchants())
                : MerchantRouting.forWechatFamily(props.merchantTenants(), props.tenantMerchants());
        if (!routing.describe().isEmpty()) {
            log.info("收单商户号路由（租户/渠道=商户号）：{}", routing.describe());
        }
        return new MoneyConfiguration(MoneyPolicy.defaults(),
                mergedMerchantTenants(props.merchantTenants(), tianqueProps), routing);
    }

    /** 微信 + 天阙 PaaS 的商户号→租户合并：同一商户号指向不同租户即归属歧义，启动失败。 */
    private static Map<String, Long> mergedMerchantTenants(Map<String, Long> wechat, V2TianquePayProperties tianque) {
        if (!tianquePropsHasPaasTenants(tianque)) {
            return wechat;
        }
        Map<String, Long> merged = new java.util.LinkedHashMap<>(wechat);
        tianque.merchantTenants().forEach((merchant, tenant) -> {
            Long existing = merged.get(merchant);
            if (existing != null && !existing.equals(tenant)) {
                throw new IllegalStateException("商户号 " + merchant + " 在微信与天阙侧归属不同租户（"
                        + existing + " / " + tenant + "）：回调归属不允许歧义");
            }
            merged.put(merchant, tenant);
        });
        return Map.copyOf(merged);
    }

    private static boolean tianquePropsHasPaasTenants(V2TianquePayProperties tianque) {
        return tianque.isPaas() && !tianque.merchantTenants().isEmpty();
    }

    /**
     * 「租户 → 收单渠道」的部署期选择（{@code feige.v2.payment.tenant-channels.<租户ID>=TIANQUE}）：
     * 学校 B 的收款账号是天阙收单时，入口按租户把建议渠道改写成 TIANQUE，客户端无需感知。
     * 未配置时纯透传（行为与引入前一致）。
     */
    @Bean
    PaymentChannelSelection paymentChannelSelection(V2TenantChannelProperties props) {
        return new PaymentChannelSelection(props.tenantChannels());
    }

    /**
     * 只 compose 一次（V2IdentityConfiguration 同款理由）：分开各调一次会构造出互不共享
     * 状态的应用服务副本，行为差别要到并发时才暴露。
     *
     * <p>{@code unitOfWork} 注入的是 {@code V2InfrastructureConfiguration} 的
     * {@code JooqUnitOfWork}：资金的多步写（订单+任务+幂等+审计、回调收件+分录+事件）
     * 必须同提交同回滚，这里没有任何"退化成顺序写"的两参入口可走。
     *
     * <p>注入前统一包一层 {@link MoneyLockContentionGuard}：MySQL 1213/1205 的残余争用在
     * 资金事务边界被有界重试吸收，重试耗尽才以可重试 409 交还客户端——同键并发的死锁
     * 绝不能漏成 500（W2-E2E-P0-3）。只包资金上下文，其他上下文的争用语义归各自域。
     */
    @Bean
    MoneyConfiguration.MoneyServices moneyServices(MoneyConfiguration configuration,
                                                   MoneyConfiguration.PortBundle ports,
                                                   UnitOfWork unitOfWork,
                                                   ObjectProvider<V2Metrics> metrics) {
        return configuration.compose(ports, new MoneyLockContentionGuard(unitOfWork),
                metrics.getIfAvailable(V2Metrics::noop));
    }

    @Bean
    LedgerApplicationService ledgerApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.ledger();
    }

    /**
     * 交易资金模式（{@code feige.v2.trade.funds-mode}）：缺省 {@code PLATFORM_COLLECT}
     * （平台代收 → 买家确认收货后结算进卖家钱包 → 提现，本平台选定的业务口径）。
     *
     * <p>{@code MATCH_ONLY} 是切换项：平台只做信息撮合、不碰交易款，用于合规收紧或灰度停收。
     * 空值/无法识别一律落到 {@code MATCH_ONLY}（宁可少收，不可误开代收）。
     */
    @Bean
    PaymentApplicationService paymentApplicationService(MoneyConfiguration.MoneyServices services,
            org.springframework.core.env.Environment environment,
            com.feige.v2.contracts.access.ActionDecisionPort actions) {
        PaymentApplicationService payments = services.payments();
        payments.setActionDecisions(actions);
        payments.setTradeFundsMode(environment.getProperty("feige.v2.trade.funds-mode", "PLATFORM_COLLECT"));
        return payments;
    }

    @Bean
    RefundApplicationService refundApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.refunds();
    }

    /**
     * 售后冻结查询的接线位（V173）：钱包提现闸门要问"这个账户里有多少钱被售后冻着"。
     *
     * <p>用可变持有者而不是直接注入二手应用服务：钱模块的 Bean 早于交易组合器构造，
     * 直接互相依赖会成环。交易侧在 compose 之后 {@code bind} 一次，此后每次提现都读最新值。
     * 未绑定时恒为零——部署里没有二手交易就保持旧行为。
     */
    @Bean
    PayoutHoldLookup payoutHoldLookup() {
        return new PayoutHoldLookup();
    }

    /** V177 卖家售后欠款的可变接线位；{@code owed} 是提现闸门的第二个减项。 */
    @Bean
    SellerDebtLookup sellerDebtLookup() {
        return new SellerDebtLookup();
    }

    public static final class SellerDebtLookup {

        private volatile java.util.function.BiFunction<Long, com.feige.v2.kernel.id.PublicId,
                com.feige.v2.kernel.money.Money> lookup =
                (tenant, wallet) -> com.feige.v2.kernel.money.Money.ZERO_CNY;

        public void bind(java.util.function.BiFunction<Long, com.feige.v2.kernel.id.PublicId,
                com.feige.v2.kernel.money.Money> source) {
            this.lookup = java.util.Objects.requireNonNull(source, "source");
        }

        public com.feige.v2.kernel.money.Money owed(long tenantId, com.feige.v2.kernel.id.PublicId wallet) {
            return lookup.apply(tenantId, wallet);
        }
    }

    /** 售后冻结合计的可变接线位；{@code held} 是提现闸门唯一入口。 */
    public static final class PayoutHoldLookup {

        private volatile java.util.function.BiFunction<Long, com.feige.v2.kernel.id.PublicId,
                com.feige.v2.kernel.money.Money> lookup =
                (tenant, wallet) -> com.feige.v2.kernel.money.Money.ZERO_CNY;

        public void bind(java.util.function.BiFunction<Long, com.feige.v2.kernel.id.PublicId,
                com.feige.v2.kernel.money.Money> source) {
            this.lookup = java.util.Objects.requireNonNull(source, "source");
        }

        public com.feige.v2.kernel.money.Money held(long tenantId, com.feige.v2.kernel.id.PublicId wallet) {
            return lookup.apply(tenantId, wallet);
        }
    }

    @Bean
    WalletApplicationService walletApplicationService(MoneyConfiguration.MoneyServices services,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            PayoutHoldLookup payoutHolds, SellerDebtLookup sellerDebts) {
        WalletApplicationService wallets = services.wallets();
        // 提现总开关（money.withdrawalEnabled，fail-closed）：热读 forum_setting，0=关闭提现，
        // 在冻结分录/登记结算单之前拒绝，不冻结资金、不改账。
        wallets.setWithdrawalEnabled(() -> {
            Object value = forumSettings.current().values()
                    .get(com.feige.v2.platform.operation.ForumSettingRegistry.MONEY_WITHDRAWAL_ENABLED);
            return value == null || ((Number) value).intValue() != 0;
        });
        // 单笔提现最低金额（money.withdrawalMinAmountMinor）：热读 forum_setting，0=不限制。
        // 缺省 100（¥1）来自注册表默认值；低于门槛在冻结/落账前如实拒绝，不冻结资金、不改账。
        wallets.setWithdrawalMinAmountMinor(() -> {
            Object value = forumSettings.current().values()
                    .get(com.feige.v2.platform.operation.ForumSettingRegistry.MONEY_WITHDRAWAL_MIN_AMOUNT_MINOR);
            return value == null ? 100 : ((Number) value).intValue();
        });
        // 出款对账超时窗（money.payoutReconcileTimeoutMinutes，LED-02）：热读 forum_setting，
        // 值域 5~10080 由 ForumSettingRegistry 校验；受理排期与超时裁决每次执行都取当前值。
        wallets.setPayoutReconcileTimeoutMinutes(() -> {
            Object value = forumSettings.current().values()
                    .get(com.feige.v2.platform.operation.ForumSettingRegistry.MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES);
            return value == null ? 120 : ((Number) value).intValue();
        });
        // 售后冻结（V173）：可提现 = 账面可用 − 二手订单仍在售后窗口里的货款。
        wallets.setPayoutHolds(payoutHolds::held);
        // V177 售后欠款：可提现 = 可用 − 售后冻结 − 欠款（欠款偿还后才解除）。
        wallets.setSellerDebts(sellerDebts::owed);
        return wallets;
    }

    /**
     * 提现真实出款渠道（F）：微信网关启用时自动装配 {@link WechatPayoutGateway}（商家转账到
     * 零钱，复用收单侧商户材料与签名机制）；未启用时保持拒绝式实现——每笔出款 503，
     * 冻结资金保持冻结，不假装打款（替换指引见 docs/operations/V2-PAYOUT-INTEGRATION.md）。
     */
    @Bean
    com.feige.v2.money.port.PayoutGateway payoutGateway(
            org.springframework.beans.factory.ObjectProvider<WechatPayGateway> wechat) {
        WechatPayGateway wechatGateway = wechat.getIfAvailable();
        if (wechatGateway != null) {
            log.info("PayoutGateway 装配微信商家转账到零钱适配器（复用收单侧商户材料）");
            return new com.feige.v2.infrastructure.channel.WechatPayoutGateway(wechatGateway,
                    wechatGateway.appId());
        }
        log.warn("PayoutGateway 使用拒绝式实现：未配置真实出款渠道，提现出款请求一律 CAPABILITY_NOT_CONFIGURED(503)"
                + "（冻结资金保持冻结，不假装打款）。接入商户/银行转账后替换本 Bean。");
        return new com.feige.v2.money.port.UnconfiguredPayoutGateway();
    }

    @Bean
    SettlementApplicationService settlementApplicationService(MoneyConfiguration.MoneyServices services,
                                                              com.feige.v2.money.port.PayoutGateway payoutGateway) {
        SettlementApplicationService settlements = services.settlements();
        settlements.setPayoutGateway(payoutGateway);
        return settlements;
    }

    @Bean
    ReconciliationApplicationService reconciliationApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.reconciliations();
    }

    @Bean
    MerchantStatementCalendar.Repository merchantStatementCalendarRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.money.JooqMerchantStatementCalendar(dsl);
    }

    @Bean
    MerchantStatementCalendar merchantStatementCalendar(MoneyConfiguration configuration,
            MoneyConfiguration.PortBundle ports, MerchantStatementCalendar.Repository repository,
            UnitOfWork transactions, TimeProvider time,
            @Value("${feige.v2.events.jobs.statement-import:true}") boolean statementImport) {
        return new MerchantStatementCalendar(configuration.merchantRouting(), repository, ports.gateway(),
                statementImport, ports.audit(), transactions, time);
    }

    @Bean
    PaymentCallbackApplicationService paymentCallbackApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.callbacks();
    }

    // ---------------------------------------------------------------- 渠道调用 worker（durable job 的执行侧）

    /**
     * 资金任务执行器：把"必须外呼渠道"的动作从请求线程里拿出来。
     *
     * <p>端口清单里的 {@code jobs} 与用例服务必须来自同一次 compose，否则 worker 领到的任务
     * 会调用另一份应用服务副本（各自的幂等/账本判据不再共享同一份仓储）。
     */
    @Bean
    MoneyDurableJobWorker moneyDurableJobWorker(MoneyConfiguration.MoneyServices services,
                                                MoneyConfiguration.PortBundle ports,
                                                MoneyConfiguration configuration, TimeProvider time,
                                                MerchantStatementCalendar calendar,
                                                MerchantStatementCalendar.Repository repository) {
        services.statements().setStatementCalendar(calendar, repository);
        return new MoneyDurableJobWorker(ports.jobs(), services.payments(), services.refunds(),
                services.statements(), services.reconciliations(), services.wallets(),
                configuration.policy(), time);
    }

    /**
     * 分发循环：{@code feige.v2.events.jobs.*} 决定批次、租约与轮询间隔。
     *
     * <p>{@code worker-id} 与 outbox 同理——多副本靠它区分租约归属，留空时随机短后缀兜底
     * （单机起两个进程也不会互顶租约，代价是日志署名不可读，生产必须显式配置）。
     */
    @Bean
    MoneyJobDispatcher moneyJobDispatcher(MoneyDurableJobWorker worker,
                                          MoneyConfiguration configuration,
                                          MoneyConfiguration.PortBundle ports,
                                          MerchantStatementCalendar calendar,
                                          TimeProvider time,
                                          @Value("${feige.v2.events.jobs.batch-size:20}") int batchSize,
                                          @Value("${feige.v2.events.jobs.lease:60s}") Duration lease,
                                          @Value("${feige.v2.events.jobs.worker-id:}") String configuredWorkerId,
                                          @Value("${feige.v2.events.jobs.statement-import:true}") boolean statementImport) {
        String workerId = configuredWorkerId == null || configuredWorkerId.isBlank()
                ? "money-job-" + UUID.randomUUID().toString().substring(0, 8)
                : configuredWorkerId.trim();
        return new MoneyJobDispatcher(worker, workerId, batchSize, lease, configuration.merchantRouting(),
                ports.gateway(), ports.jobs(), statementImport, time, calendar);
    }

    // ---------------------------------------------------------------- 私有构造辅助

    private static byte[] deriveCursorSecret(V2Secrets secrets) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secrets.jwtRefreshKey(), "HmacSHA256"));
            return mac.doFinal(CURSOR_KEY_DOMAIN.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("游标签名密钥派生失败", ex);
        }
    }

    /**
     * 由内联 PEM 构造渠道密码学原语。解析规则与
     * {@code WechatPayV3CallbackVerifier.fromPem} 一致（仅支持 X.509 平台证书 + PKCS#8 商户私钥），
     * 后者不暴露内部 crypto 实例，此处只能平行解析同一批配置值。
     */
    private static WechatPayV3Crypto wechatCrypto(V2WechatPayProperties props) {
        try {
            PublicKey platformKey = CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(
                            Base64.getMimeDecoder().decode(pemBody(props.platformCertificate(), "CERTIFICATE"))))
                    .getPublicKey();
            PrivateKey merchantKey = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(
                            Base64.getMimeDecoder().decode(pemBody(props.merchantPrivateKey(), "PRIVATE KEY"))));
            byte[] apiV3Key = Base64.getDecoder().decode(props.apiV3Key().trim());
            return new WechatPayV3Crypto(platformKey, merchantKey, apiV3Key, props.merchantId().trim(),
                    props.certificateSerial().trim());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("微信支付网关初始化失败：证书或私钥无法解析", ex);
        }
    }

    private static String pemBody(String pem, String label) {
        if (pem == null || !pem.contains("BEGIN " + label)) {
            throw new IllegalStateException("PEM 缺少 " + label + " 段");
        }
        return pem.replaceAll("-----BEGIN [A-Z0-9 ]+-----", "")
                .replaceAll("-----END [A-Z0-9 ]+-----", "")
                .replaceAll("\\s", "");
    }

    /**
     * 微信支付装配参数（{@code feige.v2.payment.wechat.*}）。
     *
     * <p>证书五项（platform-certificate / merchant-private-key / api-v3-key / merchant-id /
     * certificate-serial，均内联 PEM/base64 值，不是文件路径）与
     * V2InfrastructureConfiguration 验签器 Bean 的 {@code @Value} 读的是同一批键，
     * 两处必须同值。{@code enabled=true} 时缺任何一项都在启动期失败
     * （fail-closed：回调验签与渠道密钥没有"缺了就跳过"的兜底）；
     * {@code enabled} 未开启时全部字段允许为空。
     */
    @ConfigurationProperties(prefix = "feige.v2.payment.wechat")
    public record V2WechatPayProperties(
            boolean enabled,
            String appId,
            String notifyUrl,
            String refundNotifyUrl,
            @DefaultValue("https://api.mch.weixin.qq.com") String baseUrl,
            @DefaultValue("2s") Duration connectTimeout,
            @DefaultValue("5s") Duration readTimeout,
            @DefaultValue("2") int maxRetries,
            String platformCertificate,
            String merchantPrivateKey,
            String apiV3Key,
            String merchantId,
            String certificateSerial,
            Map<String, Long> merchantTenants,
            Map<Long, String> tenantMerchants) {

        public V2WechatPayProperties {
            // 外层再包一次 Map.copyOf：sanitizeTenants 的返回类型只是 Map，赋值给分量时必须让
            // "这一步产出不可变集合"在构造器里就近可见（否则静态分析按可变集合处理这份商户映射）。
            merchantTenants = merchantTenants == null ? Map.of() : Map.copyOf(sanitizeTenants(merchantTenants));
            tenantMerchants = tenantMerchants == null ? Map.of() : Map.copyOf(sanitizeMerchants(tenantMerchants));
            if (connectTimeout == null || readTimeout == null) {
                // 防御性守卫：正常路径有 @DefaultValue 兜底；绑定异常在启动期暴露，
                // 而不是等到网关第一次发请求才由适配器构造器炸出来。
                throw new IllegalArgumentException("feige.v2.payment.wechat.connect/read-timeout 必须为正时长");
            }
            if (enabled) {
                requireText(appId, "app-id");
                requireText(notifyUrl, "notify-url");
                requireText(platformCertificate, "platform-certificate");
                requireText(merchantPrivateKey, "merchant-private-key");
                requireText(apiV3Key, "api-v3-key");
                requireText(merchantId, "merchant-id");
                requireText(certificateSerial, "certificate-serial");
            }
        }

        /** 商户号去空白（端口契约要求 key 为去空白后的商户号），租户 ID 必须为正。 */
        private static Map<String, Long> sanitizeTenants(Map<String, Long> raw) {
            Map<String, Long> cleaned = new java.util.LinkedHashMap<>();
            raw.forEach((merchant, tenant) -> {
                String key = merchant == null ? "" : merchant.trim();
                if (key.isEmpty()) {
                    throw new IllegalArgumentException("feige.v2.payment.wechat.merchant-tenants 存在空商户号");
                }
                if (tenant == null || tenant <= 0) {
                    throw new IllegalArgumentException("商户号 " + key + " 归属的租户 ID 必须为正");
                }
                cleaned.put(key, tenant);
            });
            return Map.copyOf(cleaned);
        }

        /** 正向路由（租户 → 下单商户号）：key 必须为正租户，value 去空白后不得为空。 */
        private static Map<Long, String> sanitizeMerchants(Map<Long, String> raw) {
            Map<Long, String> cleaned = new java.util.LinkedHashMap<>();
            raw.forEach((tenant, merchant) -> {
                if (tenant == null || tenant <= 0) {
                    throw new IllegalArgumentException("feige.v2.payment.wechat.tenant-merchants 的租户键必须为正");
                }
                String key = merchant == null ? "" : merchant.trim();
                if (key.isEmpty()) {
                    throw new IllegalArgumentException("租户 " + tenant + " 没有配上微信商户号");
                }
                cleaned.put(tenant, key);
            });
            return Map.copyOf(cleaned);
        }

        private static void requireText(String value, String key) {
            if (value == null || value.trim().isEmpty()) {
                throw new IllegalArgumentException(
                        "feige.v2.payment.wechat." + key + " 在 enabled=true 时必填（fail-closed，无默认值兜底）");
            }
        }
    }

    /**
     * 天阙渠道装配参数（{@code feige.v2.payment.tianque.*}）。
     *
     * <p>两套协议二选一（{@code protocol}）：
     * <ul>
     *   <li>{@code paas}（PaaS 开放平台，paas.tianquetech.com）：RSA 通用报文。必填
     *       org-id / gateway-url / appid（小程序 subAppid）/ notify-url / merchant-private-key
     *       （PKCS#8 PEM）/ platform-public-key（X.509 PEM，验渠道响应与回调签名）；
     *       商户号双向映射 merchant-tenants（mno→租户，回调归属）与 tenant-merchants
     *       （租户→mno，下单收单主体）按租户独立登记——一个学校一个天阙商户号。</li>
     *   <li>{@code legacy-md5}（历史聚合渠道，缺省，保持既有部署行为）：必填 merchant-id /
     *       merchant-key，只有回调半区，出站拒绝。</li>
     * </ul>
     * 凭据一律从环境变量注入（docker-v2/.env.example 是唯一模板），源码与测试不写可用凭据字面量。
     */
    @ConfigurationProperties(prefix = "feige.v2.payment.tianque")
    public record V2TianquePayProperties(
            boolean enabled,
            @DefaultValue("legacy-md5") String protocol,
            String merchantId,
            String merchantKey,
            String orgId,
            String gatewayUrl,
            String appid,
            String notifyUrl,
            @DefaultValue("127.0.0.1") String trmIp,
            String merchantPrivateKey,
            String platformPublicKey,
            @DefaultValue("2s") Duration connectTimeout,
            @DefaultValue("5s") Duration readTimeout,
            @DefaultValue("2") int maxRetries,
            Map<String, Long> merchantTenants,
            Map<Long, String> tenantMerchants) {

        public V2TianquePayProperties {
            protocol = protocol == null || protocol.isBlank() ? "legacy-md5" : protocol.trim();
            if (!"paas".equals(protocol) && !"legacy-md5".equals(protocol)) {
                throw new IllegalArgumentException("feige.v2.payment.tianque.protocol 仅支持 paas / legacy-md5，收到 "
                        + protocol);
            }
            merchantTenants = merchantTenants == null ? Map.of() : Map.copyOf(sanitizeTenants(merchantTenants));
            tenantMerchants = tenantMerchants == null ? Map.of() : Map.copyOf(sanitizeMerchants(tenantMerchants));
            if (connectTimeout == null || readTimeout == null) {
                throw new IllegalArgumentException("feige.v2.payment.tianque.connect/read-timeout 必须为正时长");
            }
            if (maxRetries < 0 || maxRetries > 5) {
                throw new IllegalArgumentException("feige.v2.payment.tianque.max-retries 必须在 0..5 之间");
            }
            if (enabled) {
                if (isPaas()) {
                    requireText(orgId, "org-id");
                    requireText(gatewayUrl, "gateway-url");
                    requireText(appid, "appid");
                    requireText(notifyUrl, "notify-url");
                    requireText(merchantPrivateKey, "merchant-private-key");
                    requireText(platformPublicKey, "platform-public-key");
                } else {
                    requireText(merchantId, "merchant-id");
                    requireText(merchantKey, "merchant-key");
                }
            }
        }

        public boolean isPaas() {
            return "paas".equals(protocol);
        }

        private static Map<String, Long> sanitizeTenants(Map<String, Long> raw) {
            Map<String, Long> cleaned = new java.util.LinkedHashMap<>();
            raw.forEach((merchant, tenant) -> {
                String key = merchant == null ? "" : merchant.trim();
                if (key.isEmpty()) {
                    throw new IllegalArgumentException("feige.v2.payment.tianque.merchant-tenants 存在空商户号");
                }
                if (tenant == null || tenant <= 0) {
                    throw new IllegalArgumentException("天阙商户号 " + key + " 归属的租户 ID 必须为正");
                }
                cleaned.put(key, tenant);
            });
            return Map.copyOf(cleaned);
        }

        private static Map<Long, String> sanitizeMerchants(Map<Long, String> raw) {
            Map<Long, String> cleaned = new java.util.LinkedHashMap<>();
            raw.forEach((tenant, merchant) -> {
                if (tenant == null || tenant <= 0) {
                    throw new IllegalArgumentException("feige.v2.payment.tianque.tenant-merchants 的租户键必须为正");
                }
                String key = merchant == null ? "" : merchant.trim();
                if (key.isEmpty()) {
                    throw new IllegalArgumentException("租户 " + tenant + " 没有配上天阙商户号");
                }
                cleaned.put(tenant, key);
            });
            return Map.copyOf(cleaned);
        }

        private static void requireText(String value, String key) {
            if (value == null || value.trim().isEmpty()) {
                throw new IllegalArgumentException(
                        "feige.v2.payment.tianque." + key + " 在 enabled=true 且 protocol 匹配时必填（fail-closed）");
            }
        }
    }

    /**
     * 「租户 → 收单渠道」选择（{@code feige.v2.payment.tenant-channels.<租户ID>=TIANQUE}）：
     * 学校的收款账号挂在天阙收单时，入口按租户把建议渠道改写为 TIANQUE；未配置时透传建议渠道。
     */
    @ConfigurationProperties(prefix = "feige.v2.payment")
    public record V2TenantChannelProperties(Map<Long, PaymentChannel> tenantChannels) {

        public V2TenantChannelProperties {
            tenantChannels = tenantChannels == null ? Map.of() : Map.copyOf(tenantChannels);
            tenantChannels.forEach((tenant, channel) -> {
                if (tenant == null || tenant <= 0) {
                    throw new IllegalArgumentException("feige.v2.payment.tenant-channels 的租户键必须为正");
                }
                if (channel == null) {
                    throw new IllegalArgumentException("租户 " + tenant + " 的收单渠道不能为空");
                }
            });
        }
    }
}

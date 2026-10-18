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
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyConfiguration;
import com.feige.v2.money.config.MoneyPolicy;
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
@EnableConfigurationProperties(V2MoneyConfiguration.V2WechatPayProperties.class)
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
                                           TimeProvider time) {
        return new JooqLedgerRepository(dsl, cursors, time);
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
            @Value("${feige.v2.money.idempotency.retention:7d}") Duration retention) {
        return new JooqIdempotentCommandRepository(dsl, cipher, retention);
    }

    @Bean
    DurableJobPort moneyDurableJobPort(DSLContext dsl, TimeProvider time) {
        return new JooqMoneyDurableJobRepository(dsl, time);
    }

    @Bean
    ReconciliationPort channelStatementRepository(DSLContext dsl,
                                                  @Qualifier("moneyCursorCodec") CursorCodec cursors,
                                                  TimeProvider time) {
        return new JooqChannelStatementRepository(dsl, cursors, time);
    }

    /** 账单导入写半区：幂等导入，同键不同内容 CONFLICT 转人工（对账可复核性的根基）。 */
    @Bean
    ChannelStatementStore channelStatementStore(DSLContext dsl) {
        return new JooqChannelStatementStore(dsl);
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
    WechatPayGateway wechatPayGateway(V2WechatPayProperties props, TimeProvider time) {
        WechatPayV3Crypto crypto = wechatCrypto(props);
        return new WechatPayGateway(crypto, WechatPayGateway.jdkTransport(props.connectTimeout()), time,
                props.appId().trim(), props.notifyUrl().trim(), props.refundNotifyUrl(), props.baseUrl(),
                props.connectTimeout(), props.readTimeout(), props.maxRetries());
    }

    /**
     * 天阙渠道网关：{@code feige.v2.payment.tianque.enabled=true} 时注册。
     * 只有回调半区（历史协议通知受理 + 网关二次确认核对验签钉扎标记）；出站方法显式拒绝，
     * 出站接入是独立交付面。同理按具体类型声明供路由收集。
     */
    @Bean
    @ConditionalOnProperty(prefix = "feige.v2.payment.tianque", name = "enabled", havingValue = "true")
    TianqueChannelGateway tianqueChannelGateway() {
        return new TianqueChannelGateway();
    }

    /**
     * 渠道路由组合器（装配期唯一对外端口）：按已启用的渠道把回调二次确认与出站调用路由到
     * 各渠道网关。全未启用时回落拒绝式桩——与拆掉的条件 Bean（{@code unconfiguredPaymentGateway}）
     * 同一语义，WARN 挪到这里打；只启用一个渠道时直接暴露该渠道网关，行为与单渠道装配完全一致。
     * {@code @Primary}：端口类型注入永远命中本组合器，具体类型的渠道 Bean 只作为它的装配素材。
     */
    @Bean
    @org.springframework.context.annotation.Primary
    PaymentGatewayPort paymentGatewayPort(org.springframework.beans.factory.ObjectProvider<WechatPayGateway> wechat,
                                          org.springframework.beans.factory.ObjectProvider<TianqueChannelGateway> tianque) {
        return assemblePaymentGateway(wechat.getIfAvailable(), tianque.getIfAvailable());
    }

    /** 装配决策（包内可见供装配测试直测）：见 {@link #paymentGatewayPort} 的语义说明。 */
    public static PaymentGatewayPort assemblePaymentGateway(WechatPayGateway wechatGateway,
                                                     TianqueChannelGateway tianqueGateway) {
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
     * 天阙回调验签器：{@code feige.v2.payment.tianque.enabled=true} 时注册。
     * 历史协议 MD5 验签（签名基于原文，{@code TianqueCodec} 同一套规范化）；
     * 商户号取配置值（单商户渠道），必须已登记进 merchant-tenants（装配期校验见
     * {@link #moneyConfiguration}）。缺参让上下文刷新失败（fail-closed，无默认密钥兜底）。
     * 微信真验签器在 V2InfrastructureConfiguration（同前缀互补条件），以具体类型声明供本类路由收集。
     */
    @Bean
    @ConditionalOnProperty(prefix = "feige.v2.payment.tianque", name = "enabled", havingValue = "true")
    TianqueCallbackVerifier tianqueCallbackSignatureVerifier(
            @Value("${feige.v2.payment.tianque.merchant-id}") String merchantId,
            @Value("${feige.v2.payment.tianque.merchant-key}") String merchantKey) {
        return new TianqueCallbackVerifier(merchantId, merchantKey);
    }

    /**
     * 回调验签路由（装配期唯一对外端口）：把按渠道启用的验签器交给
     * {@link ChannelRoutingCallbackVerifier}，报文按渠道找到自己的验签器。
     * 全未启用时回落拒绝式占位（原 {@code unconfiguredCallbackSignatureVerifier} 条件 Bean 的语义，
     * WARN 挪到这里打）——供应商回调在本层以 503 拒绝，报文不进收件箱、不产生任何资金事实；
     * 只启用一个渠道时直接暴露该验签器，行为与单渠道装配完全一致。
     */
    @Bean
    @org.springframework.context.annotation.Primary
    CallbackSignatureVerifier paymentCallbackSignatureVerifier(
            org.springframework.beans.factory.ObjectProvider<WechatPayV3CallbackVerifier> wechat,
            org.springframework.beans.factory.ObjectProvider<TianqueCallbackVerifier> tianque) {
        return assembleCallbackVerifier(wechat.getIfAvailable(), tianque.getIfAvailable());
    }

    /** 装配决策（包内可见供装配测试直测）：见 {@link #paymentCallbackSignatureVerifier} 的语义说明。 */
    public static CallbackSignatureVerifier assembleCallbackVerifier(WechatPayV3CallbackVerifier wechatVerifier,
                                                              TianqueCallbackVerifier tianqueVerifier) {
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
     * 生产默认值：{@code MoneyPolicy.defaults()} + 商户号的两向配置。
     *
     * <p>反向是商户号→租户（{@code merchant-tenants.<商户号>=<租户ID>}），未登记时回调按
     * PAYMENT_CALLBACK_MERCHANT_MISMATCH 拒收——绝不猜测归属；正向是租户→下单商户号
     * （{@code tenant-merchants.<租户ID>=<商户号>}），未登记时充值/下单一律 503。
     * 两向必须互相印证，{@link MerchantRouting#forWechatFamily} 在装配期就校验，
     * 半配置的环境起不来而不是等到第一笔钱对不上才发现。
     */
    @Bean
    MoneyConfiguration moneyConfiguration(V2WechatPayProperties props,
                                          @Value("${feige.v2.payment.tianque.enabled:false}") boolean tianqueEnabled,
                                          @Value("${feige.v2.payment.tianque.merchant-id:}") String tianqueMerchantId) {
        if (tianqueEnabled && !props.merchantTenants()
                .containsKey(tianqueMerchantId == null ? "" : tianqueMerchantId.trim())) {
            throw new IllegalStateException("feige.v2.payment.tianque.enabled=true 时，商户号 "
                    + (tianqueMerchantId == null ? "(空)" : tianqueMerchantId.trim())
                    + " 必须登记进 feige.v2.payment.wechat.merchant-tenants 才能归属租户（fail-closed）");
        }
        MerchantRouting routing = MerchantRouting.forWechatFamily(props.merchantTenants(), props.tenantMerchants());
        if (!routing.describe().isEmpty()) {
            log.info("微信收单商户号路由：{}", routing.describe());
        }
        return new MoneyConfiguration(MoneyPolicy.defaults(), props.merchantTenants(), routing);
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

    @Bean
    PaymentApplicationService paymentApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.payments();
    }

    @Bean
    RefundApplicationService refundApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.refunds();
    }

    @Bean
    WalletApplicationService walletApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.wallets();
    }

    @Bean
    SettlementApplicationService settlementApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.settlements();
    }

    @Bean
    ReconciliationApplicationService reconciliationApplicationService(MoneyConfiguration.MoneyServices services) {
        return services.reconciliations();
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
                                                MoneyConfiguration configuration, TimeProvider time) {
        return new MoneyDurableJobWorker(ports.jobs(), services.payments(), services.refunds(),
                services.statements(), services.reconciliations(), configuration.policy(), time);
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
                                          TimeProvider time,
                                          @Value("${feige.v2.events.jobs.batch-size:20}") int batchSize,
                                          @Value("${feige.v2.events.jobs.lease:60s}") Duration lease,
                                          @Value("${feige.v2.events.jobs.worker-id:}") String configuredWorkerId,
                                          @Value("${feige.v2.events.jobs.statement-import:true}") boolean statementImport) {
        String workerId = configuredWorkerId == null || configuredWorkerId.isBlank()
                ? "money-job-" + UUID.randomUUID().toString().substring(0, 8)
                : configuredWorkerId.trim();
        return new MoneyJobDispatcher(worker, workerId, batchSize, lease, configuration.merchantRouting(),
                ports.gateway(), ports.jobs(), statementImport, time);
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
}

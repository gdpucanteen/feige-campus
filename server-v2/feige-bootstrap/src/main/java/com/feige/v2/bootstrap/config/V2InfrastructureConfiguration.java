package com.feige.v2.bootstrap.config;

import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.function.UnaryOperator;

import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.identity.port.HmacIndexer;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.infrastructure.channel.WechatPayV3CallbackVerifier;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.JooqDeadLetterRepository;
import com.feige.v2.infrastructure.db.commerce.JooqTimeoutFailureLedger;
import com.feige.v2.infrastructure.db.JooqIdempotentRequestLog;
import com.feige.v2.infrastructure.db.JooqMfaTicketStore;
import com.feige.v2.infrastructure.db.JooqRateLimitStore;
import com.feige.v2.infrastructure.db.JooqTokenRevocationStore;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.OutboxRepositoryJooq;
import com.feige.v2.infrastructure.event.InMemoryEventTransport;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.event.OutboxAppenders;
import com.feige.v2.infrastructure.rabbit.RabbitEventPublisher;
import com.feige.v2.infrastructure.ratelimit.HmacPrincipalHasher;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.BcryptPasswordAdapter;
import com.feige.v2.infrastructure.security.JwtTokenAdapter;
import com.feige.v2.infrastructure.security.MfaTicketStore;
import com.feige.v2.infrastructure.security.StudentIdentifierIndex;
import com.feige.v2.infrastructure.security.TokenRevocationStore;
import com.feige.v2.infrastructure.security.TotpOtpAdapter;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.platform.port.OutboxRepository;
import com.feige.v2.platform.port.RateLimitStore;
import org.jooq.DSLContext;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * V2 基础设施装配：把端口接到 jOOQ / 密码学适配器上。
 *
 * <p>这里只允许出现"构造适配器"的代码。一旦出现查库、判角色、拼 where 条件，
 * 就说明业务规则漏到了装配层（ArchUnit 与 pom 边界拦不住装配层的越界，只能靠人的评审）。
 *
 * <p>密钥一律经 {@link V2Secrets} 在启动期校验后注入，不接受默认值兜底：
 * 空密钥能起服务，就意味着某个环境会静默用一把可预测的密钥给用户发令牌。
 */
@Configuration(proxyBeanMethods = false)
public class V2InfrastructureConfiguration {

    // ---------------------------------------------------------------- 时间与加密原语

    @Bean
    TimeProvider timeProvider() {
        return TimeProvider.system();
    }

    /**
     * 平台仓储的墙钟来源。部分适配器（租约、计数窗口、镜像游标）按 {@code Clock} 而不是
     * {@code TimeProvider} 取时间：租约比较发生在 SQL 侧，需要一个可对齐的 UTC 时钟，
     * 而单测通过替换本 Bean 冻结时间。集中在此声明，避免各上下文各造一个系统时钟。
     */
    @Bean
    java.time.Clock clock() {
        return java.time.Clock.systemUTC();
    }

    @Bean
    AesGcmCipher aesGcmCipher(V2Secrets secrets) {
        return new AesGcmCipher(secrets.aesKey());
    }

    @Bean
    HmacIndexer hmacIndexer(V2Secrets secrets) {
        return new StudentIdentifierIndex(secrets.phoneHmacKey());
    }

    /**
     * 密码学原语本体，与上面那个端口实现同名不同型（{@code infrastructure.security.HmacIndexer}）。
     *
     * <p>仓储直接用它而不是端口：端口描述的是"业务标识怎么索引"，原语描述的是"HMAC-SHA256 怎么算"，
     * 让仓储依赖端口会把归一化规则（大小写/全角）一起拽进基础设施层。
     */
    @Bean
    com.feige.v2.infrastructure.security.HmacIndexer hmacIndexerPrimitive(V2Secrets secrets) {
        return new com.feige.v2.infrastructure.security.HmacIndexer(secrets.phoneHmacKey());
    }

    // ---------------------------------------------------------------- 口令与二次因子

    @Bean
    BcryptPasswordAdapter passwordAdapter(
            @Value("${feige.v2.security.password-cost:12}") int passwordCost) {
        return new BcryptPasswordAdapter(passwordCost);
    }

    /**
     * 端口别名 Bean 的参数必须按 Bean 名（{@code @Qualifier}）钉住具体适配器：
     * 别名 Bean 本体的实例也是该具体类，按类型解析会同时命中"本体 + 其它别名"而歧义，
     * 上下文起不来（NoUniqueBeanDefinitionException）。
     */
    @Bean
    PasswordHasher passwordHasher(@Qualifier("passwordAdapter") BcryptPasswordAdapter adapter) {
        return adapter;
    }

    @Bean
    PasswordVerifier passwordVerifier(@Qualifier("passwordAdapter") BcryptPasswordAdapter adapter) {
        return adapter;
    }

    @Bean
    MfaTicketStore mfaTicketStore(DSLContext dsl) {
        return new JooqMfaTicketStore(dsl);
    }

    @Bean
    OtpPort otpPort(MfaTicketStore store, AesGcmCipher cipher) {
        return new TotpOtpAdapter(store, cipher);
    }

    // ---------------------------------------------------------------- 令牌

    @Bean
    TokenRevocationStore tokenRevocationStore(DSLContext dsl) {
        return new JooqTokenRevocationStore(dsl);
    }

    @Bean
    JwtTokenAdapter jwtTokenAdapter(V2Secrets secrets, TimeProvider time, TokenRevocationStore revocations) {
        return new JwtTokenAdapter(secrets.jwtAccessKey(), secrets.issuer().trim(), time, secrets.accessTtl(),
                revocations);
    }

    @Bean
    TokenIssuer tokenIssuer(@Qualifier("jwtTokenAdapter") JwtTokenAdapter adapter) {
        return adapter;
    }

    @Bean
    TokenVerifier tokenVerifier(@Qualifier("jwtTokenAdapter") JwtTokenAdapter adapter) {
        return adapter;
    }

    // ---------------------------------------------------------------- 事件与审计

    @Bean
    JacksonEventCodec eventCodec(AesGcmCipher cipher) {
        return new JacksonEventCodec(cipher);
    }

    @Bean
    OutboxRepository outboxRepository(DSLContext dsl, JacksonEventCodec codec,
                                      @Value("${feige.v2.events.outbox.max-attempts:8}") int maxAttempts) {
        return new OutboxRepositoryJooq(dsl, codec, maxAttempts);
    }

    @Bean
    com.feige.v2.bootstrap.event.OutboxPurgeWorker outboxPurgeWorker(
            OutboxRepository outbox, TimeProvider time,
            @Value("${feige.v2.events.outbox.purge.retention-days:14}") long retentionDays) {
        return new com.feige.v2.bootstrap.event.OutboxPurgeWorker(outbox, time, Duration.ofDays(retentionDays));
    }

    @Bean
    OutboxAppenders.Appender outboxAppender(OutboxRepository outbox, JacksonEventCodec codec, TimeProvider time) {
        return new OutboxAppenders.Appender(outbox, codec, time);
    }

    @Bean
    com.feige.v2.identity.port.DomainEventPublisher identityEvents(OutboxAppenders.Appender appender) {
        return new OutboxAppenders.ForIdentity(appender);
    }

    @Bean
    com.feige.v2.content.port.DomainEventPublisher contentEvents(OutboxAppenders.Appender appender) {
        return new OutboxAppenders.ForContent(appender);
    }

    @Bean
    com.feige.v2.social.port.DomainEventPublisher socialEvents(OutboxAppenders.Appender appender) {
        return new OutboxAppenders.ForSocial(appender);
    }

    @Bean
    com.feige.v2.commerce.port.DomainEventPublisher commerceEvents(OutboxAppenders.Appender appender) {
        return new OutboxAppenders.ForCommerce(appender);
    }

    @Bean
    com.feige.v2.money.port.DomainEventPublisher moneyEvents(OutboxAppenders.Appender appender) {
        return new OutboxAppenders.ForMoney(appender);
    }

    @Bean
    com.feige.v2.platform.port.DomainEventPublisher platformEvents(OutboxAppenders.Appender appender) {
        return new OutboxAppenders.ForPlatform(appender);
    }

    @Bean
    AuditTrailPort auditTrail(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqAuditTrail(dsl, cipher);
    }

    @Bean
    IdempotentRequestLog idempotentRequestLog(DSLContext dsl, AesGcmCipher cipher,
                                              @Value("${feige.v2.idempotency.retention:7d}") Duration retention,
                                              org.springframework.beans.factory.ObjectProvider<com.feige.v2.kernel.observability.V2Metrics> metrics) {
        JooqIdempotentRequestLog log = new JooqIdempotentRequestLog(dsl, cipher, retention);
        log.setMetrics(metrics.getIfAvailable(com.feige.v2.kernel.observability.V2Metrics::noop));
        return log;
    }

    /**
     * 应用层显式事务边界：register 的三步写（account → credential → membership）经它同事务提交，
     * 中间崩溃不再留下被 identifierTaken 永久占住登录名的死号（HANDOFF §2.2）。
     * 与各仓储共享同一 {@link DSLContext}，jOOQ 事务提供者把同线程语句绑进同一事务。
     */
    @Bean
    UnitOfWork unitOfWork(DSLContext dsl) {
        return new JooqUnitOfWork(dsl);
    }

    // ---------------------------------------------------------------- 限流令牌桶（Redis 热路径 / rate_limit_bucket 表兜底）

    /**
     * DB 令牌桶（{@code rate_limit_bucket} 表 CAS）：既作缺省热路径，也作 Redis 故障时的行为等价兜底。
     * 它是经过 E2E 验证的审计事实落点（桶行会落库，见 V2RateLimitE2EIT），因此默认后端仍是它。
     */
    @Bean
    com.feige.v2.infrastructure.db.JooqRateLimitStore jooqRateLimitStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.JooqRateLimitStore(dsl);
    }

    /**
     * Redis 热路径（{@code feige.v2.ratelimit.backend=redis}）：Lua 原子令牌桶，每请求少 1~2 次
     * MySQL 往返。Redis 不可用时回落 {@link com.feige.v2.infrastructure.db.JooqRateLimitStore}
     * （绝不 fail-open）。桶 key 与 DB 侧同形状，切换后端不换桶、不改档位语义。
     */
    @Bean
    @org.springframework.context.annotation.Primary
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.ratelimit", name = "backend", havingValue = "redis")
    RateLimitStore redisRateLimitStore(org.springframework.data.redis.core.StringRedisTemplate redis,
                                       com.feige.v2.infrastructure.db.JooqRateLimitStore fallback) {
        org.slf4j.LoggerFactory.getLogger(V2InfrastructureConfiguration.class)
                .info("RateLimitStore 使用 Redis 热路径令牌桶（DB 桶兜底，故障时不 fail-open）");
        return new com.feige.v2.infrastructure.ratelimit.RedisRateLimitStore(redis, fallback);
    }

    /** 缺省 / {@code backend=jooq}：直接用 DB 桶（行为与历史完全一致，E2E 断言桶行落库）。 */
    @Bean
    @org.springframework.context.annotation.Primary
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.ratelimit", name = "backend", havingValue = "jooq", matchIfMissing = true)
    RateLimitStore rateLimitStore(com.feige.v2.infrastructure.db.JooqRateLimitStore jooq) {
        return jooq;
    }

    /**
     * 桶 key 的主体摘要算子：web 过滤器只认 {@code UnaryOperator<String>}（web 不依赖本模块），
     * 这里把 HMAC 适配器接进去。与手机号索引共用 {@code PHONE_HMAC_SECRET}，
     * 消息侧已做域分隔（见 {@code HmacPrincipalHasher}）。
     */
    @Bean
    UnaryOperator<String> rateLimitPrincipalHasher(V2Secrets secrets) {
        return new HmacPrincipalHasher(secrets.phoneHmacKey());
    }

    // ---------------------------------------------------------------- 事件传输与死信

    @Bean
    DeadLetterRepository deadLetterRepository(DSLContext dsl) {
        return new JooqDeadLetterRepository(dsl);
    }

    /**
     * 超时任务失败账（P1-4）：与 {@code JooqErrandOrderRepository} 等共享同一 {@link DSLContext}
     * （同线程语句绑进同一事务），供调度器记失败/查退避/清账。
     */
    @Bean
    TimeoutFailureLedger timeoutFailureLedger(DSLContext dsl) {
        return new JooqTimeoutFailureLedger(dsl);
    }

    /**
     * 事件传输：{@code feige.v2.events.transport} 二选一。
     * {@code memory} 仅供本地/单机（投递即视为成功，重启即丢，见 {@link InMemoryEventTransport}；
     * 生产/多副本由 {@code V2ProductionCapabilityGuard} 拒绝）；
     * {@code rabbit} 走持久化 + mandatory + publisher confirm 的 {@link RabbitEventPublisher}，
     * 多副本/生产必选——confirm 超时/未确认按可重试失败交给 outbox 退避重投。
     * 未知取值直接让上下文刷新失败——静默落到 memory 会把生产事件悄悄吞掉。
     */
    @Bean
    EventTransport eventTransport(@Value("${feige.v2.events.transport:memory}") String transport,
                                  @Value("${feige.v2.events.rabbit.confirm-timeout:5s}") java.time.Duration confirmTimeout,
                                  ObjectProvider<RabbitTemplate> rabbitTemplate,
                                  JacksonEventCodec codec) {
        String mode = transport == null ? "" : transport.trim().toLowerCase(Locale.ROOT);
        return switch (mode) {
            case "memory" -> new InMemoryEventTransport();
            case "rabbit" -> new RabbitEventPublisher(rabbitTemplate.getObject(), codec, confirmTimeout);
            default -> throw new IllegalArgumentException(
                    "feige.v2.events.transport 只支持 memory|rabbit，实际: " + transport);
        };
    }

    // ---------------------------------------------------------------- 支付回调验签（Task 5 剩余）

    /**
     * 微信支付回调的验签与报文翻译（契约 {@code POST /api/v2/callbacks/wechat/pay}）。
     *
     * <p>默认关闭：未配置微信支付的环境照常启动。打开
     * {@code feige.v2.payment.wechat.enabled=true} 时五个参数全部必填、且没有默认值——
     * 回调验签密钥绝不允许"缺了就跳过验签"的兜底，缺参让上下文刷新失败，把故障压回发布窗口。
     *
     * <p>{@code PaymentCallbackApplicationService} 与回调 Controller 依赖的
     * {@code PaymentApplicationService} 尚无 jOOQ 仓储适配器（money 仓储 2/13），
     * 待适配器落地后由下一轮把这两个 Bean 一并装配（见 HANDOFF §1 建议步长 7）。
     */
    /** 以具体类型声明：V2MoneyConfiguration 的多渠道路由按具体类型收集各渠道验签器。 */
    @Bean
    @ConditionalOnProperty(prefix = "feige.v2.payment.wechat", name = "enabled", havingValue = "true")
    WechatPayV3CallbackVerifier wechatCallbackSignatureVerifier(
            @Value("${feige.v2.payment.wechat.platform-certificate}") String platformCertificatePem,
            @Value("${feige.v2.payment.wechat.merchant-private-key}") String merchantPrivateKeyPem,
            @Value("${feige.v2.payment.wechat.api-v3-key}") String apiV3KeyBase64,
            @Value("${feige.v2.payment.wechat.merchant-id}") String merchantId,
            @Value("${feige.v2.payment.wechat.certificate-serial}") String certificateSerial,
            TimeProvider time) {
        return WechatPayV3CallbackVerifier.fromPem(platformCertificatePem, merchantPrivateKeyPem,
                Base64.getDecoder().decode(apiV3KeyBase64.trim()), merchantId.trim(),
                certificateSerial.trim(), time);
    }
}

package com.feige.v2.bootstrap.config;

import java.time.Duration;

import com.feige.v2.identity.port.HmacIndexer;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.JooqIdempotentRequestLog;
import com.feige.v2.infrastructure.db.JooqMfaTicketStore;
import com.feige.v2.infrastructure.db.JooqTokenRevocationStore;
import com.feige.v2.infrastructure.db.OutboxRepositoryJooq;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.event.OutboxAppenders;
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
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.OutboxRepository;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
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

    @Bean
    PasswordHasher passwordHasher(BcryptPasswordAdapter adapter) {
        return adapter;
    }

    @Bean
    PasswordVerifier passwordVerifier(BcryptPasswordAdapter adapter) {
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
    TokenIssuer tokenIssuer(JwtTokenAdapter adapter) {
        return adapter;
    }

    @Bean
    TokenVerifier tokenVerifier(JwtTokenAdapter adapter) {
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
                                              @Value("${feige.v2.idempotency.retention:7d}") Duration retention) {
        return new JooqIdempotentRequestLog(dsl, cipher, retention);
    }
}

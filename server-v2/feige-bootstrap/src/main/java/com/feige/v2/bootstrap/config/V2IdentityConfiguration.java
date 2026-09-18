package com.feige.v2.bootstrap.config;

import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.config.IdentityConfiguration;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.DomainEventPublisher;
import com.feige.v2.identity.port.HmacIndexer;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.SchoolAccessPolicyRepository;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.StudentVerificationRepository;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.identity.port.UnitOfWork;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.identity.JooqCredentialRepository;
import com.feige.v2.infrastructure.db.identity.JooqDeviceSessionRepository;
import com.feige.v2.infrastructure.db.identity.JooqLoginStateRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolAccessPolicyRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolRepository;
import com.feige.v2.infrastructure.db.identity.JooqStudentVerificationRepository;
import com.feige.v2.infrastructure.db.identity.JooqTenantMembershipRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 身份竖切片的装配：七个 jOOQ 仓储 + {@link IdentityConfiguration#compose} 得到四个应用服务。
 *
 * <p>本文件是"端口→适配器"的唯一映射处。任何 if/else、任何查询条件、任何角色判断出现在这里，
 * 都说明业务规则漏到了装配层——装配层没有 ArchUnit 之外的护栏。
 */
@Configuration(proxyBeanMethods = false)
public class V2IdentityConfiguration {

    @Bean
    AccountRepository accountRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqAccountRepository(dsl, cipher);
    }

    /** 登录标识按 HMAC 精确查找、按密文还原，两件事都必须在仓储内完成，不上溢到应用层。 */
    @Bean
    CredentialRepository credentialRepository(DSLContext dsl, AesGcmCipher cipher,
                                             com.feige.v2.infrastructure.security.HmacIndexer identifierIndex) {
        return new JooqCredentialRepository(dsl, cipher, identifierIndex);
    }

    /** 登录失败计数与锁定的持久化事实表（principal_login_state，V8）：锁定判定只认这里的行。 */
    @Bean
    LoginStateRepository loginStateRepository(DSLContext dsl) {
        return new JooqLoginStateRepository(dsl);
    }

    @Bean
    DeviceSessionRepository deviceSessionRepository(DSLContext dsl) {
        return new JooqDeviceSessionRepository(dsl);
    }

    @Bean
    SchoolRepository schoolRepository(DSLContext dsl) {
        return new JooqSchoolRepository(dsl);
    }

    @Bean
    SchoolAccessPolicyRepository schoolAccessPolicyRepository(DSLContext dsl) {
        return new JooqSchoolAccessPolicyRepository(dsl);
    }

    @Bean
    TenantMembershipRepository tenantMembershipRepository(DSLContext dsl) {
        return new JooqTenantMembershipRepository(dsl);
    }

    @Bean
    StudentVerificationRepository studentVerificationRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqStudentVerificationRepository(dsl, cipher);
    }

    /**
     * 未接入对象存储时的默认实现：显式拒绝而不是静默受理。
     * 接入真实 OSS 后用 {@code @Primary} 适配器覆盖本 Bean，并把这里删掉。
     */
    @Bean
    VerificationEvidencePort verificationEvidencePort() {
        return new com.feige.v2.infrastructure.storage.UnconfiguredVerificationEvidenceAdapter();
    }

    @Bean
    IdentityConfiguration.PortBundle identityPorts(AccountRepository accounts,
                                                   CredentialRepository credentials,
                                                   DeviceSessionRepository deviceSessions,
                                                   StudentVerificationRepository studentVerifications,
                                                   SchoolRepository schools,
                                                   SchoolAccessPolicyRepository accessPolicies,
                                                   TenantMembershipRepository memberships,
                                                   PasswordHasher passwordHasher,
                                                   PasswordVerifier passwordVerifier,
                                                   TokenIssuer tokenIssuer,
                                                   TokenVerifier tokenVerifier,
                                                   HmacIndexer hmacIndexer,
                                                   VerificationEvidencePort evidence,
                                                   OtpPort otp,
                                                   AuditTrailPort audit,
                                                   IdempotentRequestLog idempotency,
                                                   DomainEventPublisher events,
                                                   TimeProvider time) {
        return new IdentityConfiguration.PortBundle(accounts, credentials, deviceSessions, studentVerifications,
                schools, accessPolicies, memberships, passwordHasher, passwordVerifier, tokenIssuer, tokenVerifier,
                hmacIndexer, evidence, otp, audit, idempotency, events, time);
    }

    @Bean
    IdentityConfiguration identityConfiguration() {
        return IdentityConfiguration.defaults();
    }

    /**
     * 只 compose 一次。四个服务分开各调一次会构造出四套互不相干的应用服务实例——
     * 它们各自握着同一批仓储却互不共享状态，行为差别要等并发时才会暴露。
     */
    @Bean
    IdentityConfiguration.IdentityServices identityServices(IdentityConfiguration configuration,
                                                            IdentityConfiguration.PortBundle ports,
                                                            LoginStateRepository loginStates,
                                                            UnitOfWork unitOfWork) {
        // 三参 compose：登录失败计数落 principal_login_state、注册三步写同事务——
        // 生产装配绝不走两参退化入口（内存计数 + 无事务）。
        return configuration.compose(ports, loginStates, unitOfWork);
    }

    @Bean
    IdentityApplicationService identityApplicationService(IdentityConfiguration.IdentityServices services) {
        return services.identity();
    }

    @Bean
    TenantApplicationService tenantApplicationService(IdentityConfiguration.IdentityServices services) {
        return services.tenants();
    }

    @Bean
    StudentVerificationApplicationService studentVerificationApplicationService(
            IdentityConfiguration.IdentityServices services) {
        return services.verifications();
    }

    @Bean
    com.feige.v2.identity.application.AdminMfaService adminMfaService(
            IdentityConfiguration.IdentityServices services) {
        return services.adminMfa();
    }
}

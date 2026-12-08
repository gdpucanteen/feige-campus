package com.feige.v2.identity.config;

import java.time.Duration;
import java.util.Objects;

import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.application.DomainEventFactory;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.SessionTokenIssuer;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.ConsentRepository;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.DomainEventPublisher;
import com.feige.v2.identity.port.HmacIndexer;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.PublishedAgreementQueryPort;
import com.feige.v2.identity.port.SchoolAccessPolicyRepository;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.StudentVerificationRepository;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 身份上下文的组装根。
 *
 * <p>这里刻意不出现任何 Spring 注解：{@code feige-identity} 的编译期依赖只有 kernel 与 contracts，
 * 一旦在本模块写 {@code @Service/@Bean}，ArchUnit 门禁与 pom 都会立刻失败。
 * 交付层（feige-web）用 {@code @Bean + 本类} 把端口实现注入即可，构造顺序与不变量校验留在这里，
 * 使"接线"这件事在纯单测里就能被跑起来（见 test 里的 in-memory 组装）。
 */
public record IdentityConfiguration(IdentityPolicy policy, Duration mfaEnrollmentTtl) {

    public IdentityConfiguration {
        Objects.requireNonNull(policy, "policy");
        CredentialLockSanity.check(policy);
        if (mfaEnrollmentTtl == null || mfaEnrollmentTtl.isZero() || mfaEnrollmentTtl.isNegative()) {
            throw new IllegalArgumentException("MFA 绑定票据有效期必须为正");
        }
    }

    /** 生产默认值：Access 15 分钟、锁定阈值 5 次、绑定票据 15 分钟。 */
    public static IdentityConfiguration defaults() {
        return new IdentityConfiguration(IdentityPolicy.standard(), Duration.ofMinutes(15));
    }

    /** 收紧版锁定策略（例如灰度期防撞库）：换的是策略，不是代码路径。 */
    public IdentityConfiguration withLoginLock(LoginLockPolicy lockPolicy) {
        return new IdentityConfiguration(
                new IdentityPolicy(policy.accessTokenTtl(), policy.refreshTokenTtl(), policy.sessionAbsoluteTtl(),
                        policy.evidenceUploadWindow(), policy.studentVerificationValidFor(),
                        policy.pendingReviewWindow(), policy.accountDataRetention(), lockPolicy,
                        policy.minPasswordLength(), policy.maxPasswordLength()),
                mfaEnrollmentTtl);
    }

    public IdentityServices compose(PortBundle ports) {
        // 迁移期兼容入口：仅供未接新端口的既有装配（真库竖切片 IT / 内存测试台）使用。
        // 这里的登录失败计数不落库、注册三步写没有事务边界——生产装配必须走三参 compose，
        // 显式给出 JooqLoginStateRepository 与 JooqUnitOfWork，否则等于把
        // HANDOFF §2.1/§2.2 的两个缺陷重新接回系统。
        return compose(ports, LoginStateRepository.inMemory(), UnitOfWork.passthrough());
    }

    public IdentityServices compose(PortBundle ports, LoginStateRepository loginStates, UnitOfWork unitOfWork) {
        Objects.requireNonNull(ports, "ports");
        Objects.requireNonNull(loginStates, "loginStates");
        Objects.requireNonNull(unitOfWork, "unitOfWork");
        DomainEventFactory envelopes = new DomainEventFactory(ports.time());
        SessionTokenIssuer tokenIssuer = new SessionTokenIssuer(ports.deviceSessions(), ports.tokenIssuer(),
                ports.tokenVerifier(), policy, ports.time(), envelopes);
        AdminMfaService adminMfa = new AdminMfaService(ports.accounts(), ports.credentials(), ports.passwordVerifier(),
                ports.otp(), ports.audit(), ports.time(), mfaEnrollmentTtl, loginStates, policy.loginLockPolicy());
        IdentityApplicationService identity = new IdentityApplicationService(ports.accounts(), ports.credentials(),
                ports.memberships(), ports.schools(), ports.deviceSessions(), loginStates, unitOfWork,
                ports.passwordHasher(),
                ports.passwordVerifier(), ports.tokenIssuer(), tokenIssuer, ports.audit(), ports.idempotency(),
                adminMfa, envelopes, policy, ports.time(), ports.publishedAgreements(), ports.consents());
        TenantApplicationService tenants = new TenantApplicationService(ports.tokenVerifier(), ports.accounts(),
                ports.credentials(), ports.deviceSessions(), ports.memberships(), ports.schools(), ports.audit(),
                adminMfa, tokenIssuer, envelopes, ports.time());
        StudentVerificationApplicationService verifications = new StudentVerificationApplicationService(
                ports.studentVerifications(), ports.accounts(), ports.schools(), ports.accessPolicies(),
                ports.hmacIndexer(), ports.evidence(), ports.audit(), ports.idempotency(), ports.events(),
                envelopes, adminMfa, policy, ports.time(), unitOfWork);
        return new IdentityServices(identity, tenants, verifications, adminMfa);
    }

    /** 端口清单：由基础设施层提供实现。 */
    public record PortBundle(AccountRepository accounts,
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
                             TimeProvider time,
                             PublishedAgreementQueryPort publishedAgreements,
                             ConsentRepository consents) {

        public PortBundle {
            Objects.requireNonNull(accounts, "accounts");
            Objects.requireNonNull(credentials, "credentials");
            Objects.requireNonNull(deviceSessions, "deviceSessions");
            Objects.requireNonNull(studentVerifications, "studentVerifications");
            Objects.requireNonNull(schools, "schools");
            Objects.requireNonNull(accessPolicies, "accessPolicies");
            Objects.requireNonNull(memberships, "memberships");
            Objects.requireNonNull(passwordHasher, "passwordHasher");
            Objects.requireNonNull(passwordVerifier, "passwordVerifier");
            Objects.requireNonNull(tokenIssuer, "tokenIssuer");
            Objects.requireNonNull(tokenVerifier, "tokenVerifier");
            Objects.requireNonNull(hmacIndexer, "hmacIndexer");
            Objects.requireNonNull(evidence, "evidence");
            Objects.requireNonNull(otp, "otp");
            Objects.requireNonNull(audit, "audit");
            Objects.requireNonNull(idempotency, "idempotency");
            Objects.requireNonNull(events, "events");
            Objects.requireNonNull(time, "time");
            // V-20 同意闭环（PIPL 13/14）：注册必须同事务落同意事实，两个端口缺一即组装失败。
            Objects.requireNonNull(publishedAgreements, "publishedAgreements");
            Objects.requireNonNull(consents, "consents");
        }
    }

    /** 四个用例入口：交付层只允许依赖本记录，不得自行 new 应用服务。 */
    public record IdentityServices(IdentityApplicationService identity,
                                   TenantApplicationService tenants,
                                   StudentVerificationApplicationService verifications,
                                   AdminMfaService adminMfa) {

        public IdentityServices {
            Objects.requireNonNull(identity, "identity");
            Objects.requireNonNull(tenants, "tenants");
            Objects.requireNonNull(verifications, "verifications");
            Objects.requireNonNull(adminMfa, "adminMfa");
        }
    }

    /** 组装期就把"锁定阈值过松 + 密码上限超过 BCrypt 截断长度"这类配置错误挡住。 */
    private static final class CredentialLockSanity {

        private CredentialLockSanity() {
        }

        private static void check(IdentityPolicy policy) {
            if (policy.maxPasswordLength() > 64) {
                throw new IllegalArgumentException("BCrypt 只处理前 72 字节，密码上限设到 64 以上会给出虚假强度");
            }
            if (policy.loginLockPolicy().lockDuration().compareTo(policy.refreshTokenTtl()) > 0) {
                throw new IllegalArgumentException("锁定时间不得超过 refresh 有效期，否则锁定形同虚设");
            }
        }
    }
}

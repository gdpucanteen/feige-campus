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
import com.feige.v2.kernel.tx.UnitOfWork;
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
import org.springframework.beans.factory.ObjectProvider;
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
    com.feige.v2.identity.application.SchoolPolicyWorkflow schoolPolicyWorkflow(DSLContext db,
            StudentVerificationApplicationService identity, com.feige.v2.identity.application.AdminMfaService mfa,
            TimeProvider time, UnitOfWork tx, java.util.List<com.feige.v2.contracts.access.ActionDecisionPort.Restriction> restrictions) {
        return new com.feige.v2.identity.application.SchoolPolicyWorkflow(
                new com.feige.v2.infrastructure.db.identity.JooqSchoolPolicyWorkflowRepository(db), identity, mfa, time, tx, restrictions);
    }

    @Bean
    com.feige.v2.identity.port.SchoolUserSanctionRepository schoolUserSanctionRepository(DSLContext db, AesGcmCipher cipher) {
        return new com.feige.v2.infrastructure.db.identity.JooqSchoolUserSanctionRepository(db, cipher);
    }

    @Bean
    com.feige.v2.identity.application.SchoolUserSanctionService schoolUserSanctionService(
            com.feige.v2.identity.port.SchoolUserSanctionRepository repository, TimeProvider time) {
        return new com.feige.v2.identity.application.SchoolUserSanctionService(repository, time);
    }

    @Bean
    com.feige.v2.identity.port.SchoolUserSanctionNoticeRepository schoolUserSanctionNoticeRepository(
            DSLContext db, AesGcmCipher cipher) {
        return new com.feige.v2.infrastructure.db.identity.JooqSchoolUserSanctionNoticeRepository(db, cipher);
    }

    @Bean
    com.feige.v2.bootstrap.event.SchoolUserSanctionNoticeDispatcher schoolUserSanctionNoticeDispatcher(
            com.feige.v2.identity.port.SchoolUserSanctionNoticeRepository outbox,
            com.feige.v2.platform.notification.NotificationApplicationService notifications,
            TimeProvider time) {
        return new com.feige.v2.bootstrap.event.SchoolUserSanctionNoticeDispatcher(outbox, notifications, time);
    }

    @Bean
    com.feige.v2.identity.application.SchoolUserSanctionWorkflow schoolUserSanctionWorkflow(
            com.feige.v2.identity.port.SchoolUserSanctionRepository repository,
            com.feige.v2.identity.application.AdminMfaService mfa,
            com.feige.v2.identity.application.AdminPermissionService permissions,
            TimeProvider time, UnitOfWork tx) {
        return new com.feige.v2.identity.application.SchoolUserSanctionWorkflow(repository, mfa, permissions, time, tx);
    }

    @Bean
    SchoolPolicyScheduler schoolPolicyScheduler(com.feige.v2.identity.application.SchoolPolicyWorkflow workflow) {
        return new SchoolPolicyScheduler(workflow);
    }

    record SchoolPolicyScheduler(com.feige.v2.identity.application.SchoolPolicyWorkflow workflow) {
        @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${feige.school-policy.interval-ms:15000}")
        public void publishDue() { workflow.dispatchDue(); }
    }

    @Bean
    AccountRepository accountRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqAccountRepository(dsl, cipher);
    }

    @Bean
    com.feige.v2.identity.application.PublicProfileApplicationService publicProfileApplicationService(
            AccountRepository accounts, IdempotentRequestLog idempotency,
            com.feige.v2.contracts.access.ActionDecisionPort actions, TimeProvider time, UnitOfWork tx) {
        return new com.feige.v2.identity.application.PublicProfileApplicationService(
                accounts, idempotency, actions, time, tx);
    }

    /** 登录标识按 HMAC 精确查找、按密文还原，两件事都必须在仓储内完成，不上溢到应用层。 */
    @Bean
    CredentialRepository credentialRepository(DSLContext dsl, AesGcmCipher cipher,
                                             com.feige.v2.infrastructure.security.HmacIndexer identifierIndex) {
        return new JooqCredentialRepository(dsl, cipher, identifierIndex);
    }

    /**
     * 注销账号保留期到期后的匿名化（CP-03）：worker 在 bootstrap/event
     * （{@code AccountAnonymizationWorker}），扫表与多表同事务写在本适配器。
     */
    @Bean
    com.feige.v2.identity.port.AccountAnonymizationPort accountAnonymizationPort(DSLContext dsl,
                                                                                 AesGcmCipher cipher) {
        return new com.feige.v2.infrastructure.db.identity.JooqAccountAnonymizationAdapter(dsl, cipher);
    }

    /**
     * 「到期未匿名化」积压 Gauge（OBSERVABILITY §3.3）：worker 停摆或跳过堆积时读数不降，
     * 「保留期承诺已兑现」由此可证伪。独立 Bean 承载 @Scheduled，便于单测直接调 refresh
     * 而不起调度（同 EventBacklogRefresher）。
     */
    @Bean
    com.feige.v2.bootstrap.event.AccountAnonymizationGauges accountAnonymizationGauges(
            com.feige.v2.identity.port.AccountAnonymizationPort anonymization,
            TimeProvider time,
            io.micrometer.core.instrument.MeterRegistry registry) {
        return new com.feige.v2.bootstrap.event.AccountAnonymizationGauges(anonymization, time, registry);
    }

    @Bean
    AccountAnonymizationBacklogRefresher accountAnonymizationBacklogRefresher(
            com.feige.v2.bootstrap.event.AccountAnonymizationGauges gauges) {
        return new AccountAnonymizationBacklogRefresher(gauges);
    }

    static final class AccountAnonymizationBacklogRefresher {

        private final com.feige.v2.bootstrap.event.AccountAnonymizationGauges gauges;

        AccountAnonymizationBacklogRefresher(
                com.feige.v2.bootstrap.event.AccountAnonymizationGauges gauges) {
            this.gauges = java.util.Objects.requireNonNull(gauges, "gauges");
        }

        @org.springframework.scheduling.annotation.Scheduled(
                fixedDelayString = "${feige.v2.identity.account-anonymize.gauge-poll-interval:15s}")
        public void refresh() {
            gauges.refresh();
        }
    }

    /** 登录失败计数与锁定的持久化事实表（principal_login_state，V8）：锁定判定只认这里的行。 */
    @Bean
    LoginStateRepository loginStateRepository(DSLContext dsl) {
        return new JooqLoginStateRepository(dsl);
    }

    /** 登录安全审计表（login_audit，V86）：每次登录成功/失败的结构化事实，异常登录标记。 */
    @Bean
    com.feige.v2.identity.port.LoginAuditPort loginAuditPort(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqLoginAuditRepository(dsl);
    }

    /** 可配置安全策略表（security_policy，V88）：登录锁定阈值/密码强度/告警开关的唯一读写方。 */
    @Bean
    com.feige.v2.identity.port.SecurityPolicyPort securityPolicyPort(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqSecurityPolicyRepository(dsl);
    }

    /** 管理后台 IP 白名单表（admin_ip_whitelist，V88）：从 application.yml 迁到数据库。 */
    @Bean
    com.feige.v2.identity.port.AdminIpWhitelistPort adminIpWhitelistPort(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqAdminIpWhitelistRepository(dsl);
    }

    /**
     * R-13：管理后台 IP 白名单空表的启动校验（prod profile 默认
     * {@code feige.v2.admin.require-configured=true}）。
     *
     * <p>注册成 {@code InitializingBean}：装配期 {@code afterPropertiesSet} 执行，空表/读库失败
     * 直接抛异常让进程起不来——把"白名单漏配"从运行期裸奔变成发布期阻断。
     */
    @Bean
    com.feige.v2.bootstrap.security.AdminIpWhitelistStartupCheck adminIpWhitelistStartupCheck(
            com.feige.v2.identity.port.AdminIpWhitelistPort adminIpWhitelistPort,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.admin.require-configured:false}") boolean requireConfigured) {
        return new com.feige.v2.bootstrap.security.AdminIpWhitelistStartupCheck(
                adminIpWhitelistPort, requireConfigured);
    }

    /**
     * 登录锁定策略动态源（V88）：5s 短缓存读库，库缺行/解析失败回落 IdentityPolicy 固定值。
     * 注入登录、改密、MFA、找回四条失败计数路径，保证同一把失败预算。
     */
    @Bean
    com.feige.v2.identity.domain.LoginLockPolicySource loginLockPolicySource(
            com.feige.v2.identity.port.SecurityPolicyPort securityPolicyPort,
            IdentityConfiguration identityConfiguration) {
        return new com.feige.v2.identity.application.CachingLoginLockPolicySource(
                securityPolicyPort, identityConfiguration.policy().loginLockPolicy());
    }

    @Bean
    DeviceSessionRepository deviceSessionRepository(DSLContext dsl) {
        return new JooqDeviceSessionRepository(dsl);
    }

    @Bean
    SchoolRepository schoolRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqSchoolRepository(dsl, cipher);
    }

    @Bean
    SchoolAccessPolicyRepository schoolAccessPolicyRepository(DSLContext dsl, UnitOfWork tx) {
        return new JooqSchoolAccessPolicyRepository(dsl, tx);
    }

    @Bean
    TenantMembershipRepository tenantMembershipRepository(DSLContext dsl) {
        return new JooqTenantMembershipRepository(dsl);
    }

    @Bean
    StudentVerificationRepository studentVerificationRepository(DSLContext dsl, AesGcmCipher cipher) {
        return new JooqStudentVerificationRepository(dsl, cipher);
    }

    /** 图形验证码一次性事实表（V71）：登录与忘记密码挑战共用，多实例共享同一张表。 */
    @Bean
    com.feige.v2.identity.port.CaptchaStore captchaStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqCaptchaStore(dsl);
    }

    /** 账号密保问答（V71）：整体替换写，事务边界由应用层的 UnitOfWork 决定。 */
    @Bean
    com.feige.v2.identity.port.SecurityQuestionRepository securityQuestionRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqSecurityQuestionRepository(dsl);
    }

    /** 忘记密码挑战（V71）：状态迁移按期望态 CAS。 */
    @Bean
    com.feige.v2.identity.port.PasswordResetChallengeStore passwordResetChallengeStore(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqPasswordResetChallengeStore(dsl);
    }

    /** 自定义角色与指派（V72）：CAS 更新 + 权限集整组替换。 */
    @Bean
    com.feige.v2.identity.port.AdminRoleRepository adminRoleRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqAdminRoleRepository(dsl);
    }

    /**
     * 细粒度 RBAC 服务（V72）：有效权限解析（30s 本机缓存）+ 角色 CRUD + 指派。
     * 管理端拦截器与 GET /auth/permissions 共用这一个实例，解析口径只有一份。
     */
    @Bean
    com.feige.v2.identity.application.AdminPermissionService adminPermissionService(
            com.feige.v2.identity.port.AdminRoleRepository adminRoles,
            AccountRepository accounts,
            AuditTrailPort audit,
            TimeProvider time,
            UnitOfWork unitOfWork) {
        return new com.feige.v2.identity.application.AdminPermissionService(
                adminRoles, accounts, audit, time, unitOfWork);
    }

    /**
     * 图形验证码服务（V71）：交付面匿名自动化门禁（与限流同类）。BCrypt 摘要落库、
     * 明文只在签发瞬间存在；一次校验尝试即作废。
     */
    @Bean
    com.feige.v2.identity.application.CaptchaService captchaService(
            com.feige.v2.identity.port.CaptchaStore captchaStore,
            PasswordHasher passwordHasher,
            PasswordVerifier passwordVerifier,
            TimeProvider time) {
        return new com.feige.v2.identity.application.CaptchaService(captchaStore, passwordHasher,
                passwordVerifier, time, new java.security.SecureRandom());
    }

    /**
     * 账号找回服务（V71）：密保登记与忘记密码挑战/确认。口令策略取自
     * {@link IdentityConfiguration} 的同一份 {@code IdentityPolicy}——找回通道与登录通道
     * 不允许出现两套口令边界。
     */
    @Bean
    com.feige.v2.identity.application.AccountRecoveryService accountRecoveryService(
            AccountRepository accounts,
            CredentialRepository credentials,
            com.feige.v2.identity.port.SecurityQuestionRepository securityQuestions,
            com.feige.v2.identity.port.PasswordResetChallengeStore resetChallenges,
            com.feige.v2.identity.application.CaptchaService captchaService,
            PasswordHasher passwordHasher,
            PasswordVerifier passwordVerifier,
            DeviceSessionRepository deviceSessions,
            LoginStateRepository loginStates,
            AuditTrailPort audit,
            IdentityConfiguration identityConfiguration,
            com.feige.v2.identity.domain.LoginLockPolicySource lockPolicySource,
            TimeProvider time,
            UnitOfWork unitOfWork) {
        com.feige.v2.identity.application.AccountRecoveryService recovery =
                new com.feige.v2.identity.application.AccountRecoveryService(accounts, credentials,
                        securityQuestions, resetChallenges, captchaService, passwordHasher, passwordVerifier,
                        deviceSessions, loginStates, audit, identityConfiguration.policy(), time, unitOfWork);
        recovery.setLockPolicySource(lockPolicySource);
        if (lockPolicySource instanceof com.feige.v2.identity.application.CachingLoginLockPolicySource caching) {
            // 找回入口也必须吃同一份动态口令策略：否则管理员调高的长度/组成要求在重置密码通道上形同虚设。
            recovery.setPasswordPolicySources(caching::passwordMinLength, caching::passwordComposition);
        }
        return recovery;
    }

    /**
     * 认证材料端口：对象存储已接入（{@code feige.v2.storage.enabled=true}）时注册 S3 真实现
     * ——stage=预签名 PUT、seal=封存标记、signForRead 要求已封存且 ACL 版本随封存变化；
     * 未接入时注册拒绝式桩（显式 503 而不是静默受理）。任何环境恰好一个 Bean。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.storage", name = "enabled", havingValue = "true")
    VerificationEvidencePort s3VerificationEvidencePort(
            com.feige.v2.platform.port.BlobStorageGateway blobStorageGateway) {
        if (!(blobStorageGateway instanceof com.feige.v2.infrastructure.storage.S3BlobStorageAdapter s3)) {
            throw new IllegalStateException(
                    "认证材料存储依赖 S3 兼容对象存储，当前 BlobStorageGateway 是: "
                            + blobStorageGateway.getClass().getName());
        }
        return new com.feige.v2.infrastructure.storage.S3VerificationEvidenceAdapter(s3);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "feige.v2.storage", name = "enabled", havingValue = "false", matchIfMissing = true)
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
                                                   TimeProvider time,
                                                   com.feige.v2.identity.port.PublishedAgreementQueryPort publishedAgreements,
                                                   com.feige.v2.identity.port.ConsentRepository consents) {
        return new IdentityConfiguration.PortBundle(accounts, credentials, deviceSessions, studentVerifications,
                schools, accessPolicies, memberships, passwordHasher, passwordVerifier, tokenIssuer, tokenVerifier,
                hmacIndexer, evidence, otp, audit, idempotency, events, time, publishedAgreements, consents);
    }

    /**
     * 协议「当前已发布版本」只读适配器（V-20 同意闭环）：identity 侧端口的跨上下文实现
     * （读 platform 的 agreement_document，只回 PUBLISHED；先例 JooqAuthorQueryAdapter）。
     */
    @Bean
    com.feige.v2.identity.port.PublishedAgreementQueryPort publishedAgreementQueryPort(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqPublishedAgreementAdapter(dsl);
    }

    /** 用户同意事实仓储（V-20，user_consent）：注册三步写同事务内落 consent，幂等靠 uk_user_consent。 */
    @Bean
    com.feige.v2.identity.port.ConsentRepository consentRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqConsentRepository(dsl);
    }

    /**
     * 用户协议同意用例（V-20）：登录态再同意（POST /consents）与我的同意记录（GET /account/consents）。
     * 注册链路的同意校验/落库不经过本服务开边界（见 ConsentApplicationService 类注释）。
     */
    @Bean
    com.feige.v2.identity.application.ConsentApplicationService consentApplicationService(
            com.feige.v2.identity.port.ConsentRepository consents,
            com.feige.v2.identity.port.PublishedAgreementQueryPort publishedAgreements,
            UnitOfWork unitOfWork,
            TimeProvider time) {
        return new com.feige.v2.identity.application.ConsentApplicationService(consents, publishedAgreements,
                unitOfWork, time);
    }

    @Bean
    IdentityConfiguration identityConfiguration() {
        return IdentityConfiguration.defaults();
    }

    /** 校区（租户）管理用例（V69）：管理端"校区管理"页与右上角学校切换器的后端。 */
    @Bean
    com.feige.v2.identity.application.CampusAdminService campusAdminService(
            SchoolRepository schools,
            TenantMembershipRepository memberships,
            AuditTrailPort audit,
            TimeProvider time,
            com.feige.v2.identity.port.TenantAccountProvisioningPort tenantAccounts,
            com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        // DomainEventFactory 只是"时间源 + UUIDv7 生成器"的薄壳，与 compose 内那份互不共享状态没有语义。
        return new com.feige.v2.identity.application.CampusAdminService(schools, memberships, audit,
                new com.feige.v2.identity.application.DomainEventFactory(time), time, tenantAccounts, unitOfWork);
    }

    /**
     * 新建校区时给资金侧备好平台收入户（V97 只覆盖存量学校）：建校与开户同一事务，
     * 开户失败即建校失败——见 {@code CampusAdminService#create}。
     */
    @Bean
    com.feige.v2.identity.port.TenantAccountProvisioningPort tenantAccountProvisioning(
            org.jooq.DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.money.JooqTenantAccountProvisioning(dsl);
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

    /** 微信登陆渠道网关（V56）：appid/secret 缺失时网关自身 fail-closed（每次调用 503）。 */
    @Bean
    com.feige.v2.identity.port.WechatGateway wechatGateway(
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.identity.wechat.app-id:}") String appId,
            @org.springframework.beans.factory.annotation.Value(
                    "${feige.v2.identity.wechat.app-secret:}") String appSecret) {
        return new com.feige.v2.infrastructure.identity.WxOfficialWechatGateway(
                new com.feige.v2.infrastructure.http.JdkHttpTransport(java.time.Duration.ofSeconds(5), false),
                appId, appSecret);
    }

    @Bean
    com.feige.v2.identity.port.WechatBindingRepository wechatBindingRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqWechatBindingRepository(dsl);
    }

    /**
     * 用户成长体系（V111）：积分 / 积分流水 / 信用分 / 每日签到。
     *
     * <p>仓储跨表写（汇总 upsert + 流水追加）由 {@link UnitOfWork} 包成单事务；
     * {@link com.feige.v2.identity.application.GrowthApplicationService} 同时暴露给
     * C 端 {@code /api/v2/me/*} 与内容/订单业务点的积分/信用分接线。
     */
    @Bean
    com.feige.v2.identity.port.GrowthRepository growthRepository(DSLContext dsl, UnitOfWork unitOfWork) {
        return new com.feige.v2.infrastructure.db.identity.JooqGrowthRepository(dsl, unitOfWork);
    }

    @Bean
    com.feige.v2.identity.application.GrowthApplicationService growthApplicationService(
            com.feige.v2.identity.port.GrowthRepository growthRepository,
            com.feige.v2.platform.operation.ForumSettingsService forumSettings,
            com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        com.feige.v2.identity.application.GrowthApplicationService growth =
                new com.feige.v2.identity.application.GrowthApplicationService(growthRepository);
        growth.setActionDecisions(actionDecisions);
        // 签到总开关（reward.checkinEnabled）：热读 forum_setting，0=关闭签到。
        growth.setCheckinEnabled(() -> intFlagOn(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.REWARD_CHECKIN_ENABLED));
        // 签到积分与 UGC 日封顶（growth.*）：热读 forum_setting，缺省走注册表默认值。
        growth.setSignInBasePoints(() -> intValueOf(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.GROWTH_SIGN_IN_BASE_POINTS, 3));
        growth.setSignInMaxPoints(() -> intValueOf(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.GROWTH_SIGN_IN_MAX_POINTS, 10));
        growth.setUgcPostDailyCap(() -> intValueOf(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.GROWTH_UGC_POST_DAILY_CAP, 5));
        growth.setUgcCommentDailyCap(() -> intValueOf(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.GROWTH_UGC_COMMENT_DAILY_CAP, 10));
        growth.setUgcLikeGivenDailyCap(() -> intValueOf(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.GROWTH_UGC_LIKE_GIVEN_DAILY_CAP, 20));
        growth.setUgcLikeReceivedDailyCap(() -> intValueOf(forumSettings,
                com.feige.v2.platform.operation.ForumSettingRegistry.GROWTH_UGC_LIKE_RECEIVED_DAILY_CAP, 20));
        return growth;
    }

    /**
     * 邀请码（V133）：邀请是增长体系的入口动作，仓储与用例都落在 identity。
     * 兑换与建码都包在 {@link UnitOfWork} 内；积分奖励与兑换行同事务。
     */
    @Bean
    com.feige.v2.identity.port.InviteRepository inviteRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqInviteRepository(dsl);
    }

    @Bean
    com.feige.v2.identity.application.InviteApplicationService inviteApplicationService(
            com.feige.v2.identity.port.InviteRepository inviteRepository,
            com.feige.v2.identity.application.GrowthApplicationService growth,
            AccountRepository accountRepository,
            com.feige.v2.identity.application.GrowthTaskApplicationService growthTaskApplicationService,
            UnitOfWork unitOfWork,
            TimeProvider time) {
        // V137 被邀请人进度视图：昵称掩码读账号聚合，任务进度直接复用每日任务用例（口径同源）。
        return new com.feige.v2.identity.application.InviteApplicationService(inviteRepository, growth,
                accountRepository, growthTaskApplicationService, unitOfWork, time);
    }

    /** 每日任务（V134）：进度取当日积分流水；领取行按自然日唯一，奖励与领取同事务。 */
    @Bean
    com.feige.v2.identity.port.GrowthTaskRepository growthTaskRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqGrowthTaskRepository(dsl);
    }

    @Bean
    com.feige.v2.identity.application.GrowthTaskApplicationService growthTaskApplicationService(
            com.feige.v2.identity.port.GrowthTaskRepository growthTaskRepository,
            com.feige.v2.identity.application.GrowthApplicationService growth,
            UnitOfWork unitOfWork,
            TimeProvider time) {
        return new com.feige.v2.identity.application.GrowthTaskApplicationService(growthTaskRepository, growth,
                unitOfWork, time);
    }

    /**
     * 积分兑换商城（V135）：目录是校内配置、兑换是账号事实，两侧共用 identity 的增长体系。
     * 扣分/占库存/落凭证包在同一 {@link UnitOfWork} 里，任一步失败整体回滚。
     */
    @Bean
    com.feige.v2.identity.port.RewardRepository rewardRepository(DSLContext dsl) {
        return new com.feige.v2.infrastructure.db.identity.JooqRewardRepository(dsl);
    }

    @Bean
    com.feige.v2.identity.application.RewardApplicationService rewardApplicationService(
            com.feige.v2.identity.port.RewardRepository rewardRepository,
            com.feige.v2.identity.application.GrowthApplicationService growth,
            UnitOfWork unitOfWork,
            TimeProvider time) {
        return new com.feige.v2.identity.application.RewardApplicationService(rewardRepository, growth,
                unitOfWork, time);
    }

    /** 读 forum_setting 0/1 开关键并归一为 boolean（缺省/解析失败 = true=开，不阻断业务）。 */
    private static int intValueOf(com.feige.v2.platform.operation.ForumSettingsService settings, String key, int fallback) {
        Object value = settings.current().values().get(key);
        return value == null ? fallback : ((Number) value).intValue();
    }

    private static boolean intFlagOn(com.feige.v2.platform.operation.ForumSettingsService settings, String key) {
        Object value = settings.current().values().get(key);
        return value == null || ((Number) value).intValue() != 0;
    }

    /**
     * 跨模块成长体系接线端口：内容/社交/订单模块不直接依赖 feige-identity。
     *
     * <p>适配器把字符串 reason 解析成 {@code PointReason} 枚举并委派给
     * {@link com.feige.v2.identity.application.GrowthApplicationService}。所有 {@link RuntimeException}
     * 在这里吞掉——积分是主业务的附属动作，失败绝不回滚发帖/评论/下单/完结主事务；
     * 解析失败（枚举名漂移）也只丢一条积分，不影响主业务回执。
     *
     * <p>注：原 {@code adjustCredit}（信用分）随 V115 整体下线，本适配器只保留积分接线。
     */
    @Bean
    com.feige.v2.kernel.growth.GrowthEventPort growthEventPort(
            com.feige.v2.identity.application.GrowthApplicationService growth) {
        return new com.feige.v2.kernel.growth.GrowthEventPort() {
            @Override
            public void awardPoints(com.feige.v2.kernel.id.PublicId accountId, String reason, String refType) {
                try {
                    growth.awardPoints(accountId,
                            com.feige.v2.identity.application.GrowthApplicationService.PointReason.valueOf(reason),
                            refType);
                } catch (RuntimeException ignored) {
                    // 积分失败不影响主业务：吞掉。
                }
            }

            @Override
            public boolean hasAwardedPoints(com.feige.v2.kernel.id.PublicId accountId, String reason, String refType) {
                try {
                    return growth.hasAwardedPoints(accountId,
                            com.feige.v2.identity.application.GrowthApplicationService.PointReason.valueOf(reason),
                            refType);
                } catch (RuntimeException ignored) {
                    return false;
                }
            }

            @Override
            public void revokeAwardedPoints(com.feige.v2.kernel.id.PublicId accountId, String reason, String refType) {
                try {
                    growth.revokeAwardedPoints(accountId,
                            com.feige.v2.identity.application.GrowthApplicationService.PointReason.valueOf(reason),
                            refType);
                } catch (RuntimeException ignored) {
                    // 回收失败不影响删除主业务：吞掉（差一笔对冲流水可由审计对账补）。
                }
            }
        };
    }

    /**
     * 付款人渠道标识查询（微信 openid）：资金下单入口（充值/二手/跑腿/会员）解析
     * {@code payment_order.payer_channel_id} 的唯一出口。独立于微信登录通道装配——
     * 支付需要 openid 与"无感登录是否启用"无关。
     */
    @Bean
    com.feige.v2.identity.application.WechatPayerQueryService wechatPayerQueryService(
            com.feige.v2.identity.port.WechatBindingRepository bindings) {
        return new com.feige.v2.identity.application.WechatPayerQueryService(bindings);
    }

    @Bean
    IdentityApplicationService identityApplicationService(IdentityConfiguration.IdentityServices services,
                                                          com.feige.v2.identity.port.WechatGateway wechatGateway,
                                                          com.feige.v2.identity.port.WechatBindingRepository wechatBindings,
                                                          com.feige.v2.identity.port.LoginAuditPort loginAudit,
                                                          com.feige.v2.identity.domain.LoginLockPolicySource lockPolicySource,
                                                          com.feige.v2.identity.port.SecurityPolicyPort securityPolicy,
                                                           com.feige.v2.identity.port.TenantMembershipRepository memberships,
                                                           com.feige.v2.platform.notification.NotificationApplicationService notifications,
                                                           com.feige.v2.platform.port.NotificationChannelConfigPort notificationChannelConfig,
                                                           com.feige.v2.kernel.observability.V2Metrics metrics,
                                                          com.feige.v2.platform.operation.ForumSettingsService forumSettings,
                                                          @org.springframework.beans.factory.annotation.Value(
                                                                  "${feige.v2.identity.wechat.default-school-id:1}") long defaultSchoolId) {
        IdentityApplicationService identity = services.identity();
        identity.setWechatLoginChannel(wechatGateway, wechatBindings, defaultSchoolId);
        identity.setLoginAuditSink(loginAudit);
        identity.setLoginLockPolicySource(lockPolicySource);
        // 注册/登录总开关（2026-10-28 backlog）：热读 forum_setting。registrationEnabled=false 关注册；
        // loginEnabled=false 停服（拒绝新会话、提示系统维护中，安全校验不绕过）。
        identity.setFeatureFlags(
                () -> intFlagOn(forumSettings,
                        com.feige.v2.platform.operation.ForumSettingRegistry.IDENTITY_REGISTRATION_ENABLED),
                () -> intFlagOn(forumSettings,
                        com.feige.v2.platform.operation.ForumSettingRegistry.IDENTITY_LOGIN_ENABLED));
        // V91：新设备/新 IP 登录告警——sink 把异常登录转成租户管理员的站内通知；
        // 开关直接读 security_policy（与 V88 同一 key，缺行/解析失败回落 true，不阻断登录）。
        identity.setSecurityAlertSink(new com.feige.v2.bootstrap.event.AdminSecurityAlertNotifier(
                notifications, memberships, notificationChannelConfig));
        identity.setAlertSwitchSources(
                () -> readBool(securityPolicy,
                        com.feige.v2.identity.domain.SecurityPolicyDefaults.ALERT_ON_NEW_DEVICE, true),
                () -> readBool(securityPolicy,
                        com.feige.v2.identity.domain.SecurityPolicyDefaults.ALERT_ON_NEW_IP, true));
        identity.setMetrics(metrics);
        if (lockPolicySource instanceof com.feige.v2.identity.application.CachingLoginLockPolicySource caching) {
            identity.setPasswordMinLengthSource(caching::passwordMinLength);
            // V88 四个 password_require_* 开关此前只落库、无读者：注册/改密/重置都不执行组成要求。
            // 现在把同一份 5s 缓存快照解析成组成策略注入，改库后最迟 5 秒生效。
            identity.setPasswordCompositionSource(caching::passwordComposition);
        }
        return identity;
    }

    /** 读 security_policy 布尔开关；缺行/解析失败回落默认值（配置表是可调参数，不是登录前置依赖）。 */
    private static boolean readBool(com.feige.v2.identity.port.SecurityPolicyPort policy, String key,
                                    boolean fallback) {
        String raw = policy.value(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return Boolean.parseBoolean(raw.trim());
    }

    @Bean
    TenantApplicationService tenantApplicationService(IdentityConfiguration.IdentityServices services) {
        return services.tenants();
    }

    @Bean
    StudentVerificationApplicationService studentVerificationApplicationService(
            IdentityConfiguration.IdentityServices services,
            ObjectProvider<com.feige.v2.content.application.ContentAccessPolicy> accessPolicy) {
        StudentVerificationApplicationService verifications = services.verifications();
        // 同 JVM 的策略读者有快照缓存：策略提交后立刻失效，不能等 outbox 事件转一圈
        // （事件链路正常时它是秒级，异常时是 5s TTL 兜底——而"改完仍放行"一次都不能有）。
        verifications.setPolicyChangeListener(
                schoolId -> accessPolicy.ifAvailable(policy -> policy.invalidatePolicy(schoolId)));
        return verifications;
    }

    @Bean
    com.feige.v2.identity.application.AdminMfaService adminMfaService(
            IdentityConfiguration.IdentityServices services,
            com.feige.v2.identity.domain.LoginLockPolicySource lockPolicySource) {
        com.feige.v2.identity.application.AdminMfaService mfa = services.adminMfa();
        mfa.setLockPolicySource(lockPolicySource);
        return mfa;
    }
}

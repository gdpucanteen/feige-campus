package com.feige.v2.identity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.config.IdentityConfiguration;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.fakes.ConsentFakes;
import com.feige.v2.identity.fakes.InMemoryRepositories;
import com.feige.v2.identity.fakes.RecordingPorts;
import com.feige.v2.identity.fakes.StubSecurityPorts;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.feige.v2.identity.IdentityHarness.PASSWORD;
import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.IdentityHarness.T0;
import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 注册原子性（HANDOFF §2.2）在应用层的收口断言：
 * account → credential → membership 三步写与幂等记录必须在<b>同一个</b> UnitOfWork 内提交；
 * 第二步失败时对外没有任何"部分成功"结果（无 RegistrationResult、无幂等记录、无注册审计），
 * 异常原样穿透；并发注册的落败方靠唯一索引兜底得到明确的 CONFLICT。
 *
 * <p>内存替身不模拟物理回滚（表内行残留归零由真库 IT 断言）；本类锁的是工作单元边界与异常契约。
 */
class RegistrationAtomicityTest {

    /** 记录边界次数、并在"仍处于事务边界内"时执行探针的 UnitOfWork 替身。 */
    static final class RecordingUnitOfWork implements UnitOfWork {

        private final List<Runnable> probes = new ArrayList<>();
        int begun;
        int committed;
        int failed;
        boolean active;

        /** 注册一个在动作成功返回后（提交前、边界内）执行的探针。 */
        void onBeforeCommit(Runnable probe) {
            probes.add(probe);
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            begun++;
            active = true;
            try {
                T result = action.get();
                probes.forEach(Runnable::run);
                committed++;
                return result;
            } catch (RuntimeException failure) {
                failed++;
                throw failure;
            } finally {
                active = false;
            }
        }
    }

    /**
     * "identifierTaken 探测通过、insert 必败"的凭据仓储：精确模拟预检查与唯一键之间
     * 被并发抢先的窗口。InMemoryRepositories.Credentials 是 final 的，走委托包装而不是子类化。
     */
    private static CredentialRepository credentialsWithFailingInsert() {
        InMemoryRepositories.Credentials delegate = new InMemoryRepositories.Credentials();
        return new CredentialRepository() {
            @Override
            public Optional<Credential> findByIdentifier(String identifier) {
                return delegate.findByIdentifier(identifier);
            }

            @Override
            public Optional<Credential> findByAccountId(PublicId accountId) {
                return delegate.findByAccountId(accountId);
            }

            @Override
            public Optional<Credential> findById(PublicId credentialId) {
                return delegate.findById(credentialId);
            }

            @Override
            public boolean identifierTaken(String identifier) {
                // 预检查刻意放行：冲突必须由唯一键兜底路径（insert）暴露。
                return false;
            }

            @Override
            public Credential insert(Credential credential) {
                throw ErrorCode.CONFLICT.of("登录名已被占用（uk_credential_identifier 冲突）");
            }

            @Override
            public Credential update(Credential next, long expectedVersion) {
                return delegate.update(next, expectedVersion);
            }

            @Override
            public void markUsed(PublicId credentialId, Instant usedAt) {
                delegate.markUsed(credentialId, usedAt);
            }
        };
    }

    /** 独立组装的内存栈：与 IdentityHarness 同构，但允许注入失败的凭据仓储与探测用 UnitOfWork。 */
    private static final class Stack {

        final InMemoryRepositories.Accounts accounts = new InMemoryRepositories.Accounts();
        final InMemoryRepositories.Credentials credentials = new InMemoryRepositories.Credentials();
        final InMemoryRepositories.Schools schools = new InMemoryRepositories.Schools();
        final InMemoryRepositories.Memberships memberships = new InMemoryRepositories.Memberships();
        final InMemoryRepositories.IdempotencyLog idempotency = new InMemoryRepositories.IdempotencyLog();
        final RecordingPorts.Audits audit = new RecordingPorts.Audits();
        final RecordingUnitOfWork unitOfWork = new RecordingUnitOfWork();
        final ConsentFakes.InMemoryConsents consents = new ConsentFakes.InMemoryConsents();
        final IdentityConfiguration.IdentityServices services;

        Stack(CredentialRepository credentialsOverride) {
            StubSecurityPorts.PasswordHashers hasher = new StubSecurityPorts.PasswordHashers();
            StubSecurityPorts.PasswordVerifiers verifier = new StubSecurityPorts.PasswordVerifiers();
            StubSecurityPorts.TokenIssuers tokenIssuer = new StubSecurityPorts.TokenIssuers();
            StubSecurityPorts.TokenVerifiers tokenVerifier =
                    new StubSecurityPorts.TokenVerifiers(tokenIssuer.issued());
            TimeProvider clock = TimeProvider.mutable(T0);
            this.services = IdentityConfiguration.defaults().compose(
                    new IdentityConfiguration.PortBundle(
                            accounts, credentialsOverride != null ? credentialsOverride : credentials,
                            new InMemoryRepositories.DeviceSessions(),
                            new InMemoryRepositories.StudentVerifications(),
                            schools, new InMemoryRepositories.AccessPolicies(), memberships,
                            hasher, verifier, tokenIssuer, tokenVerifier,
                            new StubSecurityPorts.HmacIndexers(), new RecordingPorts.Evidences(),
                            new StubSecurityPorts.Otps(), audit, idempotency,
                            new RecordingPorts.Events(), clock,
                            new ConsentFakes.StubPublishedAgreements(), consents),
                    LoginStateRepository.inMemory(), unitOfWork);
        }

        void seedSchool() {
            schools.insert(School.open(SCHOOL_A, PublicId.random(), "学校-" + SCHOOL_A, null, T0));
        }
    }

    @Test
    @DisplayName("注册三步写在同一个工作单元内完成，正常路径恰好提交一次")
    void registerRunsAllThreeWritesInOneUnitOfWork() {
        Stack stack = new Stack(null);
        stack.seedSchool();
        List<String> stateBeforeCommit = new ArrayList<>();
        stack.unitOfWork.onBeforeCommit(() -> stateBeforeCommit.add(
                "account=" + stack.accounts.size()
                        + ",credential=" + stack.credentials.findByIdentifier("atomic").isPresent()
                        + ",membership=" + stack.memberships.size()));

        IdentityApplicationService.RegistrationResult result = stack.services.identity().register(
                new RegisterCommand("atomic", PASSWORD, "原子注册", SCHOOL_A, ConsentFakes.registrationConsents()),
                RequestContext.of("trace-register"));

        assertThat(stack.unitOfWork.begun).as("整个注册只开一个工作单元").isEqualTo(1);
        assertThat(stack.unitOfWork.committed).as("正常路径恰好提交一次").isEqualTo(1);
        assertThat(stateBeforeCommit).hasSize(1);
        assertThat(stateBeforeCommit.get(0))
                .as("提交前 account / credential / membership 三步写必须全部可见")
                .isEqualTo("account=1,credential=true,membership=1");
        assertThat(stack.unitOfWork.active).isFalse();
        assertThat(result.accountId()).isNotNull();
        assertThat(stack.idempotency.size()).as("无幂等键则不落幂等记录").isZero();
    }

    @Test
    @DisplayName("第二步（credential 插入唯一键）失败：异常原样穿透 CONFLICT，无部分成功的对外结果")
    void credentialInsertFailureLeavesNoPartialSuccess() {
        // identifierTaken 探测通过（返回 false），insert 必败：精确模拟"预检查与唯一键之间
        // 被并发抢先"的唯一键兜底分支，同时证明事务边界不吞异常、不改写错误码。
        Stack stack = new Stack(credentialsWithFailingInsert());
        stack.seedSchool();

        assertRejected(ErrorCode.CONFLICT, () -> stack.services.identity().register(
                new RegisterCommand("dupe", PASSWORD, "重复注册", SCHOOL_A, ConsentFakes.registrationConsents()),
                RequestContext.of("trace-dupe")));

        assertThat(stack.unitOfWork.begun).isEqualTo(1);
        assertThat(stack.unitOfWork.failed).as("失败必须发生在工作单元边界内并原样穿透").isEqualTo(1);
        assertThat(stack.unitOfWork.committed).isZero();
        assertThat(stack.idempotency.size())
                .as("回滚后不得留下指向不存在账号的幂等记录（否则重放时 INTERNAL_ERROR）")
                .isZero();
        assertThat(stack.audit.withAction("identity.register"))
                .as("失败的注册不得留下 ALLOWED 注册审计")
                .isEmpty();
    }

    @Test
    @DisplayName("并发注册同一登录名：胜出方成功、落败方得到 CONFLICT，账号恰好一个")
    void duplicateIdentifierResolvesToExactlyOneWinner() {
        // 常规时序：先注册者成功；后注册者被 identifierTaken 预检查以同一稳定错误码拒绝。
        Stack stack = new Stack(null);
        stack.seedSchool();

        var winner = stack.services.identity().register(
                new RegisterCommand("raced", PASSWORD, "竞态胜出方", SCHOOL_A, ConsentFakes.registrationConsents()),
                RequestContext.of("trace-race-1"));
        assertRejected(ErrorCode.CONFLICT, () -> stack.services.identity().register(
                new RegisterCommand("raced", PASSWORD, "竞态落败方", SCHOOL_A, ConsentFakes.registrationConsents()),
                RequestContext.of("trace-race-2")));

        assertThat(stack.accounts.size()).as("恰好一个账号存在").isEqualTo(1);
        assertThat(stack.memberships.findAllByAccountAndTenant(winner.accountId(), SCHOOL_A))
                .as("胜出方恰好一条 STUDENT 关系").hasSize(1);
    }
}

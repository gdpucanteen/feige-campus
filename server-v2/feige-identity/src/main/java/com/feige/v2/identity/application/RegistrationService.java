package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RegistrationResult;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 自注册写路径（R-14 第五刀：从 {@link IdentityApplicationService} 抽出）。
 *
 * <p><b>边界</b>：本类只承载"已经在工作单元里"的注册三步步写与幂等记录（原
 * {@code unitOfWork.inTransaction} 的 lambda 体）；**事务边界仍在门面 public 方法的
 * {@code unitOfWork.inTransaction} 上**，本类不持有 {@code UnitOfWork}。入参校验、幂等重放判定、
 * 学校可写判定仍留在门面（顺序与异常码逐字未变）。
 */
final class RegistrationService {

    private final IdentityServiceSupport support;

    RegistrationService(IdentityServiceSupport support) {
        this.support = Objects.requireNonNull(support, "support");
    }

    /**
     * 注册三步写（account → credential → membership）+ 协议同意落库 + 幂等记录 + 审计，同一工作单元：
     * 账号必须先落（credential 有 fk_credential_account 指向 account(id)）；两个 id 在事务内预取号，
     * 调换插入次序不影响任何聚合不变量。
     *
     * <p><b>V-20 同意闭环</b>：三步写之前先按 {@link ConsentRules} 逐条校验同意清单
     * （docKey 词表、版本=当前 PUBLISHED 版本、必须覆盖 USER_AGREEMENT 与 PRIVACY_POLICY），
     * 校验通过后同意事实与三步写、幂等记录同事务落 {@code user_consent}——校验失败 400
     * （明细到条目）时整个注册回滚，不存在"账号建了但同意没落"的中间态。
     */
    RegistrationResult registerInTx(RegisterCommand cmd, RequestContext ctx, String identifier,
                                    String displayName, School school, String scopedKey, Instant now) {
        // 账号 id 在校验前预取（事务内取号，回滚即弃）：同意校验构建落库行时就有真 id，
        // 校验失败 400（明细到 consents[下标]）发生在写任何行之前。
        PublicId accountId = support.ids.nextId();
        List<ConsentRecord> consentRecords = ConsentRules.validateRegistration(cmd.consents(),
                school.schoolId(), accountId, support.publishedAgreements, now);
        PublicId credentialId = support.ids.nextId();
        String passwordDigest = support.hasher.hash(cmd.password());
        Account account = support.accounts.insert(Account.register(accountId, credentialId, school.schoolId(),
                displayName, now));
        Credential credential = support.credentials.insert(Credential.issue(credentialId, accountId, identifier,
                passwordDigest, now));
        TenantMembership membership = support.memberships.insert(TenantMembership.grant(support.ids.nextId(),
                accountId, school.schoolId(), ActorRole.STUDENT, accountId, now));
        for (ConsentRecord record : consentRecords) {
            support.consents.insert(record);
        }
        if (scopedKey != null) {
            support.idempotency.record(scopedKey, cmd.fingerprint(), accountId.value(), now);
        }
        support.audit.record(new AuditTrailPort.AuditFact(accountId, ActorRole.ANONYMOUS, school.schoolId(),
                "identity.register", "account", accountId.value(), "自注册", now, ctx.traceId(),
                AuditTrailPort.Outcome.ALLOWED));
        return new RegistrationResult(account.accountId(), credential.credentialId(), membership.membershipId(),
                account.tenantId(), account.displayName(), false);
    }

    /** 幂等重放：指纹不一致按 IDEMPOTENT_KEY_REUSED 拒绝；一致则返回首次注册结果（replayed=true）。 */
    RegistrationResult replayedRegistration(RegisterCommand cmd, IdempotentRequestLog.RecordedResult recorded) {
        if (!recorded.requestFingerprint().equals(cmd.fingerprint())) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键已被不同的注册请求体使用");
        }
        PublicId accountId = PublicId.parse(recorded.resultRef());
        Account account = support.accounts.findById(accountId)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("幂等记录指向的账号不存在"));
        return new RegistrationResult(account.accountId(), account.credentialId(), null, account.tenantId(),
                account.displayName(), true);
    }
}

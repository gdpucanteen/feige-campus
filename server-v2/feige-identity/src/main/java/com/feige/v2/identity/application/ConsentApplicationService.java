package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.identity.port.ConsentRepository;
import com.feige.v2.identity.port.PublishedAgreementQueryPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 用户协议同意用例（V-20 同意闭环）：版本升级后再同意、我的同意记录；
 * 注册链路的校验规则经 {@link ConsentRules} 与 {@code RegistrationService} 共用。
 *
 * <p>读侧：{@code GET /api/v2/account/consents} 按 account_id 取全部同意事实——同意是
 * 账号级事实（uk_user_consent 不含 tenant_id），不随当前租户收窄，注销与合规举证都以
 * 账号为单位。写侧：{@code POST /api/v2/consents} 供版本升级后再同意；幂等由
 * {@code uk_user_consent (account_id, doc_key, doc_version)} 裁决，撞键回读既有行
 * （首次同意时刻原样保留，不刷新——刷新时刻会让举证链失真）。
 *
 * <p>注册链路的同意落库不经过本服务开边界：{@code RegistrationService#registerInTx} 在
 * 门面已开的注册事务内调用 {@link ConsentRules#validateRegistration} 校验并经
 * {@link ConsentRepository} 落库（三步写 + 同意事实 + 幂等记录同一工作单元提交）。
 * 本服务的 {@link #record} 只为登录态再同意这一独立用例开边界。
 */
public class ConsentApplicationService {

    private final ConsentRepository consents;
    private final PublishedAgreementQueryPort agreements;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public ConsentApplicationService(ConsentRepository consents, PublishedAgreementQueryPort agreements,
                                     UnitOfWork unitOfWork, TimeProvider time) {
        this.consents = Objects.requireNonNull(consents, "consents");
        this.agreements = Objects.requireNonNull(agreements, "agreements");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 版本升级后再同意（登录态）：校验（docKey 词表 + 版本必须 = 当前 PUBLISHED 版本，否则
     * 400 明细到条目）→ 同事务落库；撞唯一键回读既有行，返回值即服务端生效的那一条
     * （重复提交不刷新 consentedAt）。
     */
    public ConsentRecord record(ActiveTenant actor, ConsentInput input) {
        Objects.requireNonNull(actor, "actor");
        PublicId accountId = Objects.requireNonNull(actor.actorId(), "actor.actorId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            ConsentRecord candidate = ConsentRules.validateSingle(input, actor.tenantId(),
                    accountId, agreements, now, "consent");
            if (consents.insert(candidate)) {
                return candidate;
            }
            // 幂等重放：同账号同协议同版本已同意——回读已落的那一行，首次同意时刻不刷新。
            return consents.find(accountId, input.docKey(), input.version())
                    .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of(
                            "同意记录撞唯一键但回读不到既有行: " + input.docKey() + "@" + input.version()));
        });
    }

    /** 我的同意记录（账号级，同意时间倒序）。 */
    public List<ConsentRecord> mine(PublicId accountId) {
        return consents.listByAccount(accountId);
    }
}

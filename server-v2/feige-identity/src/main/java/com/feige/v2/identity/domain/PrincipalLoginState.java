package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 登录失败计数与锁定的持久化事实（对应 {@code principal_login_state}，V8）。
 *
 * <p>为什么独立成聚合而不是挂在 {@link Credential} 上：锁定是"账号 × 学校"维度的事实
 * （V9 迁移第三条设计选择——两处真源必然漂移），且失败计数必须落库共享，
 * 否则多实例部署下攻击者在每台实例上都能拿到一份全新的尝试预算。
 * {@code Credential} 上的 {@code failedAttempts}/{@code lockedUntil} 只是仓储 LEFT JOIN 出来的
 * 读模型快照，<b>不参与</b>本聚合的写路径。
 *
 * <p>本类是纯函数域模型：不知道 jOOQ 与 Spring，条件更新与影响行数检查由适配器完成
 * （见 {@code port.LoginStateRepository} 的实现方契约）。
 *
 * @param accountId      主体：表的主键是 account_id，一个账号一行
 * @param tenantId       归属学校，仅供 idx_login_lock (tenant_id, locked_until) 收窄，不参与判定
 * @param failedAttempts 当前连续失败次数；锁定生效时清零（解锁后重新获得完整预算）
 * @param firstFailureAt 本轮连续失败的第一次；清零/首次落库前为 NULL
 * @param lastFailureAt  最近一次失败时刻；成功清零后保留，作为历史事实
 * @param lockedUntil    锁定截止时刻；NULL 表示未锁定
 * @param version        行乐观锁版本，条件更新（CAS）的谓词依据
 */
public record PrincipalLoginState(
        PublicId accountId,
        long tenantId,
        int failedAttempts,
        Instant firstFailureAt,
        Instant lastFailureAt,
        Instant lockedUntil,
        long version) {

    public PrincipalLoginState {
        Objects.requireNonNull(accountId, "accountId");
        if (tenantId <= 0) {
            throw new IllegalArgumentException("登录状态必须归属学校，tenantId=" + tenantId);
        }
        if (failedAttempts < 0) {
            throw new IllegalStateException("失败次数不得为负");
        }
        if (version < 1) {
            throw new IllegalStateException("PrincipalLoginState version 必须 >= 1");
        }
    }

    /** 首次失败：插入新行，version 从 1 开始。 */
    public static PrincipalLoginState firstFailure(PublicId accountId, long tenantId, Instant now) {
        Objects.requireNonNull(now, "now");
        return new PrincipalLoginState(accountId, tenantId, 1, now, now, null, 1L);
    }

    /**
     * 记录一次失败后的状态（纯函数，落库由仓储的条件更新完成）。
     *
     * <p>锁定依据：连续失败达到 {@code policy.maxFailedAttempts()} 即锁定
     * {@code policy.lockDuration()}，计数同时清零——这样解锁后攻击者重新获得完整的尝试预算，
     * 而不是"解锁即再试一次"。锁定期内不累计：调用方必须在锁定窗口内先拒绝登录
     * （计数照涨会让"锁定期"名存实亡，也让攻击者能用失败请求不断顺延锁定）。
     */
    public PrincipalLoginState afterFailure(Instant now, LoginLockPolicy policy) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(policy, "policy");
        if (isLockedAt(now)) {
            return this;
        }
        int attempts = failedAttempts + 1;
        Instant nextLockedUntil = lockedUntil;
        if (attempts >= policy.maxFailedAttempts()) {
            nextLockedUntil = now.plus(policy.lockDuration());
            attempts = 0;
        }
        return new PrincipalLoginState(accountId, tenantId, attempts,
                failedAttempts == 0 ? now : firstFailureAt, now, nextLockedUntil, version + 1);
    }

    /** 成功登录清零：计数与锁定一并清除，last_failure_at 保留为历史事实。 */
    public PrincipalLoginState cleared() {
        return new PrincipalLoginState(accountId, tenantId, 0, null, lastFailureAt, null, version + 1);
    }

    public boolean isLockedAt(Instant now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    @Override
    public String toString() {
        // 与 Credential 同一纪律：不出现任何可用于枚举或定位攻击面的细节。
        return "PrincipalLoginState{" + accountId + ", tenant=" + tenantId
                + ", failedAttempts=" + failedAttempts + ", v" + version + '}';
    }
}

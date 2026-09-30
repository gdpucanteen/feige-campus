package com.feige.v2.commerce.port;

import java.util.Objects;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;

/**
 * 学生认证快照端口：二手准入策略读取认证状态的唯一通道。
 *
 * <p>与 {@code AuthorQueryPort} 同一口径——交易域只依赖端口，不注入身份模块实现类；
 * 实现侧（装配层）把身份上下文的"认证状态快照"翻译过来。快照必须是<b>生效口径</b>
 * （VERIFIED 过期视作 EXPIRED），否则掉认证的用户还能继续发布。
 *
 * <p>这里不允许出现"请求体传入认证状态"的分支：准入只信服务端事实。
 */
public interface StudentVerificationSnapshotPort {

    /** @param tenantId 学校租户：认证是 (账号, 学校) 二元组事实，跨校认证不算数 */
    Snapshot snapshot(PublicId accountId, long tenantId);

    /**
     * @param status               生效状态（已认证但过期 → EXPIRED）
     * @param verificationSchoolId 仅已认证时非空且等于查询学校
     * @param verificationRequired 学校准入策略是否要求认证（OFF = 不强制；此时认证不构成准入门槛）
     */
    record Snapshot(VerificationStatus status, Long verificationSchoolId, boolean verificationRequired) {

        public Snapshot {
            Objects.requireNonNull(status, "status");
        }

        /** 准入判据：学校要求认证时必须本校内生效认证；不要求时不构成门槛。 */
        public boolean certifiedAt(long tenantId) {
            if (!verificationRequired) {
                return true;
            }
            return status.verified() && verificationSchoolId != null && verificationSchoolId == tenantId;
        }
    }
}

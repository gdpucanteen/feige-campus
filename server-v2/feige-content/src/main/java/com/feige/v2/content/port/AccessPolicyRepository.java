package com.feige.v2.content.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.content.domain.SchoolAccessPolicy;

/**
 * 学校访问策略读取端口。
 *
 * <p>判定使用的必须是<b>当前</b>策略：学校在内容发布后才开启认证闸门，读取仍要受新规则约束；
 * 快照里的 {@code policyVersion} 只用于缓存 key 与"是否需要重算"，不作为判定依据。
 */
public interface AccessPolicyRepository {

    Optional<SchoolAccessPolicy> findPolicy(long tenantId);

    /** 无记录时返回 OFF 版本 0，缺配置不得变成全站拒绝。 */
    default SchoolAccessPolicy currentPolicy(long tenantId, Instant now) {
        return findPolicy(tenantId).orElseGet(() -> SchoolAccessPolicy.off(tenantId, now));
    }

    /** 供策略变更事件消费方使用：读取当前版本以判断消息是否已过期。 */
    default long currentPolicyVersion(long tenantId, Instant now) {
        return currentPolicy(tenantId, now).policyVersion();
    }
}

package com.feige.v2.identity.application;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.id.PublicId;

/**
 * 同校多角色时的确定性关系选择（纯函数，便于单测钉死次序）。
 *
 * <p>背景：{@code uk_membership (tenant_id, account_id, role)} 把 role 收进了唯一键，
 * 同一账号在同一学校允许并存多条不同角色的关系（例如既是 STUDENT 又是 MODERATOR）。
 * 旧端口 {@code find(accountId, schoolId)} 只能返回一条，靠"最早 id"tie-break——行为未定义
 * （HANDOFF §2.3）。本类把选择规则显式化，登录解析 home 租户角色、refresh 校验、
 * authenticate 组装、切校与回收定位统一走这一个次序，任何两条路径都不会再各选各的。
 *
 * <p>选择次序（前者优先，同层内最早创建优先）：
 * <ol>
 *   <li>仍生效的关系（{@code status} 为 ACTIVE；SUSPENDED/REVOKED 不参与）；</li>
 *   <li>角色 STUDENT 优先——自注册授的默认关系，代表"普通用户"语义，管理角色属于附加授权；</li>
 *   <li>最早创建（{@code membershipId} 为 UUIDv7，时间序即字典序，与仓储
 *       {@code ORDER BY id ASC} 的读出次序同源）。</li>
 * </ol>
 */
public final class MembershipSelection {

    private MembershipSelection() {
    }

    private static final Comparator<TenantMembership> DETERMINISTIC_ORDER =
            Comparator.comparing((TenantMembership membership) -> membership.role() == ActorRole.STUDENT ? 0 : 1)
                    .thenComparing(TenantMembership::membershipId, PublicId::compare);

    /**
     * 从候选关系中选择生效的一条；空入参或没有仍生效的关系时返回 empty，
     * 由调用方决定对应的安全错误（登录 ACCESS_DENIED、切校 TENANT_SWITCH_NOT_ALLOWED 等）。
     */
    public static Optional<TenantMembership> select(List<TenantMembership> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        return candidates.stream()
                .filter(membership -> membership.status().grantsAccess() && !membership.platformWide())
                .min(DETERMINISTIC_ORDER);
    }
}

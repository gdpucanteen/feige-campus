package com.feige.v2.identity.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.id.PublicId;

/**
 * 账号-学校关系仓储端口：切校授权与 viewScope 的事实来源。
 *
 * <p>安全含义：任何"用户属于哪个学校"的判断都必须来自这里，而不是请求体里的 {@code schoolId}。
 *
 * <p><b>同校多角色是合法事实</b>：V1 的唯一键是 {@code uk_membership (tenant_id, account_id, role)}，
 * role 在键内，同一账号在同一学校允许并存多条不同角色的关系。因此本端口只提供
 * <b>列表</b>读取；"哪一条生效"由 {@code MembershipSelection} 的确定性次序统一回答
 * （HANDOFF §2.3 的收口方式——不新增迁移，把 tie-break 规则从仓储搬进应用层显式化）。
 */
public interface TenantMembershipRepository {

    /**
     * 账号在某学校的全部关系，按 {@code id} 升序（UUIDv7 时间序）返回，
     * 给 {@code MembershipSelection} 稳定的输入次序。
     */
    List<TenantMembership> findAllByAccountAndTenant(PublicId accountId, long schoolId);

    /** 组装 ActiveTenant 的 viewScope 与角色；含平台级哨兵关系。 */
    List<TenantMembership> listByAccount(PublicId accountId);

    List<TenantMembership> listBySchool(long schoolId, int limit);

    /** 本校生效中的关系条数（含同校多角色的重复账号）：校区管理列表的规模一格，非精确活跃数。 */
    long countActiveBySchool(long schoolId);

    TenantMembership insert(TenantMembership membership);

    TenantMembership update(TenantMembership next, long expectedVersion);
}

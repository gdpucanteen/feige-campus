package com.feige.v2.identity.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.id.PublicId;

/**
 * 账号-学校关系仓储端口：切校授权与 viewScope 的事实来源。
 *
 * <p>安全含义：任何"用户属于哪个学校"的判断都必须来自这里，而不是请求体里的 {@code schoolId}。
 * 实现方必须为 {@code (account_id, school_id)} 建唯一索引，并让 tenantVersion 与关系同事务更新。
 */
public interface TenantMembershipRepository {

    Optional<TenantMembership> find(PublicId accountId, long schoolId);

    /** 组装 ActiveTenant 的 viewScope 与角色；含平台级哨兵关系。 */
    List<TenantMembership> listByAccount(PublicId accountId);

    List<TenantMembership> listBySchool(long schoolId, int limit);

    TenantMembership insert(TenantMembership membership);

    TenantMembership update(TenantMembership next, long expectedVersion);
}

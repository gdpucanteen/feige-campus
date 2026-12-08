package com.feige.v2.identity.port;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.SchoolAccessPolicy;

/**
 * 学校访问策略仓储端口。
 *
 * <p>CAS 版本就是 {@code policyVersion} 本身（不是单独的 row version）：
 * 缓存 key 里的版本号与乐观锁必须同源，否则"缓存已换代"和"写冲突"会各自演进。
 */
public interface SchoolAccessPolicyRepository {

    /** 没有显式策略时返回空，由应用层以 {@link SchoolAccessPolicy#initial} 落一条，避免读到别人的默认值。 */
    Optional<SchoolAccessPolicy> findBySchoolId(long schoolId);

    /** 新认证最终落库前锁住本校当前策略，与策略发布构成同一写入顺序。 */
    SchoolAccessPolicy lockForIntake(long schoolId);

    /** 列表/搜索批量取策略；未落策略的学校不出现在结果里，调用方按缺省 OFF 处理。 */
    List<SchoolAccessPolicy> findBySchoolIds(Collection<Long> schoolIds);

    SchoolAccessPolicy insert(SchoolAccessPolicy policy);

    SchoolAccessPolicy update(SchoolAccessPolicy next, long expectedPolicyVersion);
}

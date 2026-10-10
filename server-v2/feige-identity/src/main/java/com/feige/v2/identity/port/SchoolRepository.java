package com.feige.v2.identity.port;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.School;
import com.feige.v2.kernel.id.PublicId;

/** 学校（租户）仓储端口。 */
public interface SchoolRepository {

    Optional<School> findBySchoolId(long schoolId);

    /** 跨校读取前先按 viewScope 过滤，再批量取名字，避免逐校 N+1。 */
    List<School> findBySchoolIds(Collection<Long> schoolIds);

    /** 管理端校区列表：全量按 ID 升序（学校是 GLOBAL 表，行数以个位数计）。 */
    List<School> findAll();

    /** 新建校区的 ID 槽位：MAX(id)+1（数字租户 ID 由本系统分配，只保证递增不保证连续）。 */
    long nextSchoolId();

    School insert(School school);

    School update(School next, long expectedVersion);

    boolean exists(PublicId aggregateId);
}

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

    School insert(School school);

    School update(School next, long expectedVersion);

    boolean exists(PublicId aggregateId);
}

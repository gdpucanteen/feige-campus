package com.feige.v2.platform.port;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.platform.jobs.DurableJob;

public interface DurableJobRepository {

    /** @return false 表示 (jobType, businessKey) 已存在，调用方应把这次视为重复提交 */
    boolean appendIfAbsent(DurableJob job);

    List<DurableJob> claimDue(String jobType, String workerId, Instant now, int limit, Duration lease);

    boolean update(DurableJob job, long expectedVersion);

    Optional<DurableJob> findByBusinessKey(String jobType, String businessKey);

    long countStalled(Instant now);
}

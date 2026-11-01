package com.feige.v2.identity.port;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.TaskClaim;
import com.feige.v2.kernel.id.PublicId;

/**
 * 每日任务领取事实端口（V134，USER_OWNED append-only）。
 *
 * <p>一天一次由 {@code uk_task_claim(account_id, task_code, claim_date)} 裁决：
 * {@link #insert} 撞唯一键返回 false，调用方回读首次领取并幂等返回，不重复加分。
 */
public interface GrowthTaskRepository {

    /** 某账号在某个自然日的全部领取行（一次查询喂满今日任务列表）。 */
    List<TaskClaim> claimsOn(PublicId accountId, LocalDate claimDate);

    Optional<TaskClaim> findClaim(PublicId accountId, String taskCode, LocalDate claimDate);

    /** 落领取行；撞 {@code uk_task_claim} 返回 false（并发双击/重复领取）。 */
    boolean insert(TaskClaim claim);
}

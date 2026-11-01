package com.feige.v2.identity.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 每日任务领取事实（V134，append-only）。
 *
 * <p>一个账号对一个任务在同一个自然日（Asia/Shanghai）只有一行：
 * {@code uk_task_claim(account_id, task_code, claim_date)} 兜底。重复领取幂等返回首次奖励值，
 * 不重复加分；领取事实不撤销、不改写。
 */
public record TaskClaim(
        PublicId id,
        PublicId accountId,
        String taskCode,
        LocalDate claimDate,
        int rewardPoints,
        Instant createdAt) {

    public TaskClaim {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(taskCode, "taskCode");
        Objects.requireNonNull(claimDate, "claimDate");
        Objects.requireNonNull(createdAt, "createdAt");
        if (!taskCode.matches("[A-Z_]{2,32}")) {
            throw ErrorCode.VALIDATION_FAILED.of("任务码格式不正确: " + taskCode);
        }
        if (rewardPoints <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("任务奖励积分必须为正");
        }
    }
}

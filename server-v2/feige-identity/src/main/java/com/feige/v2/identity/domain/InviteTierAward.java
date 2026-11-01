package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 邀请阶梯达成事实（V136，append-only）：某账号在某校内第 N 档已发放。
 *
 * <p>行的存在性就是"发过没发过"的唯一答案——{@code uk_tier_award(tenant_id, account_id, tier)}
 * 由仓储转成布尔返回，应用层不靠"先查后插"判重。threshold/bonusPoints/invitedCount 都是
 * 达成时刻的快照，之后改档位分值不影响历史凭证。
 */
public record InviteTierAward(
        PublicId id,
        long tenantId,
        PublicId accountId,
        int tier,
        int threshold,
        int bonusPoints,
        long invitedCount,
        Instant createdAt) {

    public InviteTierAward {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("阶梯奖励缺少租户归属");
        }
        if (tier <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("阶梯档位编号必须为正: " + tier);
        }
        if (threshold <= 0 || bonusPoints <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("阶梯门槛与加分必须为正: " + threshold + "/" + bonusPoints);
        }
        if (invitedCount < threshold) {
            throw ErrorCode.VALIDATION_FAILED.of("邀请人数未达门槛却记了达成: " + invitedCount + "<" + threshold);
        }
    }

    /** 由档位与当时人数构造一行。 */
    public static InviteTierAward of(InviteTier tier, PublicId id, long tenantId, PublicId accountId,
                                     long invitedCount, Instant now) {
        Objects.requireNonNull(tier, "tier");
        return new InviteTierAward(id, tenantId, accountId, tier.tier(), tier.threshold(), tier.bonusPoints(),
                invitedCount, now);
    }
}

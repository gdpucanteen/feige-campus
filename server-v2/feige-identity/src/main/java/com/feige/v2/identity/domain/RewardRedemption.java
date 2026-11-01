package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import com.feige.v2.kernel.id.PublicId;

/**
 * 积分兑换事实行（V135，TENANT_OWNED）：一次扣分换一件奖励，同时是到店核销凭证。
 *
 * <p>三条口径：
 * <ol>
 *   <li><b>快照优先</b>：{@code rewardCode/rewardName/costPoints} 在兑换当时定格，目录后续改名、
 *       调价、下架都不改写历史凭证——用户看到的就是他当时兑到的。</li>
 *   <li><b>状态是单向的</b>：REDEEMED → FULFILLED（核销）或 REDEEMED → CANCELLED（撤销并还库存/退分）；
 *       已核销不可撤销（东西已经给出去了）。</li>
 *   <li><b>占额度的是未撤销行</b>：限购计数只认 REDEEMED/FULFILLED，CANCELLED 把额度还给用户。</li>
 * </ol>
 */
public record RewardRedemption(
        PublicId id,
        long tenantId,
        PublicId accountId,
        PublicId rewardId,
        String rewardCode,
        String rewardName,
        int costPoints,
        String claimCode,
        String idemKey,
        String state,
        Instant createdAt,
        Instant fulfilledAt,
        PublicId fulfilledBy,
        long version) {

    public static final String REDEEMED = "REDEEMED";
    public static final String FULFILLED = "FULFILLED";
    public static final String CANCELLED = "CANCELLED";
    public static final Set<String> STATES = Set.of(REDEEMED, FULFILLED, CANCELLED);

    /** 核销码形态与邀请码同源：8 位 Crockford Base32（无 I/L/O/U）。 */
    public static final Pattern CLAIM_SHAPE = Pattern.compile("[0-9A-HJKMNP-TV-Z]{8}");

    public RewardRedemption {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(rewardId, "rewardId");
        Objects.requireNonNull(rewardCode, "rewardCode");
        Objects.requireNonNull(rewardName, "rewardName");
        Objects.requireNonNull(claimCode, "claimCode");
        Objects.requireNonNull(idemKey, "idemKey");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId <= 0) {
            throw new IllegalArgumentException("兑换记录租户必须为正: " + tenantId);
        }
        if (!STATES.contains(state)) {
            throw new IllegalArgumentException("兑换状态非法: " + state);
        }
        if (!CLAIM_SHAPE.matcher(claimCode).matches()) {
            throw new IllegalArgumentException("核销码必须是 8 位 Crockford Base32: " + claimCode);
        }
        if (costPoints < 1) {
            throw new IllegalArgumentException("兑换扣分必须为正: " + costPoints);
        }
        if (FULFILLED.equals(state) && (fulfilledAt == null || fulfilledBy == null)) {
            throw new IllegalArgumentException("已核销必须带核销时刻与操作人");
        }
        if (!FULFILLED.equals(state) && fulfilledBy != null) {
            throw new IllegalArgumentException("未核销不能带操作人");
        }
    }

    /** 兑换成功时的首行。 */
    public static RewardRedemption open(PublicId id, long tenantId, PublicId accountId, GrowthReward reward,
                                        String claimCode, String idemKey, Instant now) {
        return new RewardRedemption(id, tenantId, accountId, reward.id(), reward.code(), reward.name(),
                reward.costPoints(), claimCode, idemKey, REDEEMED, now, null, null, 1L);
    }

    /** 未撤销的行占用户在该奖励上的兑换额度。 */
    public boolean occupiesQuota() {
        return !CANCELLED.equals(state);
    }

    public boolean fulfillable() {
        return REDEEMED.equals(state);
    }

    public RewardRedemption fulfilled(PublicId operatorId, Instant now) {
        return new RewardRedemption(id, tenantId, accountId, rewardId, rewardCode, rewardName, costPoints,
                claimCode, idemKey, FULFILLED, createdAt, now, operatorId, version + 1);
    }

    public RewardRedemption cancelled(Instant now) {
        return new RewardRedemption(id, tenantId, accountId, rewardId, rewardCode, rewardName, costPoints,
                claimCode, idemKey, CANCELLED, createdAt, null, null, version + 1);
    }
}

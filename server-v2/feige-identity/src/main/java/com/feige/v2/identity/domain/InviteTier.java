package com.feige.v2.identity.domain;

import java.util.List;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 邀请阶梯档位（V136）。
 *
 * <p><b>分值为什么写在代码里</b>：与 V134 的每日任务同口径——固定策略，不建运营配置表。
 * 配置表要配套的管理端面、校验与历史快照，否则只会得到"表建好了但没人配"的孤儿能力；
 * 真要按校配置时，替换的是本枚举的读取来源，档位事实仍落在 {@code invite_tier_award}。
 *
 * <p>{@code tier} 是入库的稳定编号（{@code invite_tier_award.tier}，也是
 * {@code uk_tier_award} 的一部分），因此只能追加新档，不能复用或重排已有编号。
 */
public enum InviteTier {

    /** 邀请满 3 人：+30。 */
    TIER_1(1, 3, 30),
    /** 邀请满 5 人：+60。 */
    TIER_2(2, 5, 60),
    /** 邀请满 10 人：+150。 */
    TIER_3(3, 10, 150),
    /** 邀请满 20 人：+300（等于一张码的默认上限，再往上的档需要先放开 maxUses）。 */
    TIER_4(4, 20, 300);

    private static final List<InviteTier> ASCENDING = List.of(values());

    private final int tier;
    private final int threshold;
    private final int bonusPoints;

    InviteTier(int tier, int threshold, int bonusPoints) {
        this.tier = tier;
        this.threshold = threshold;
        this.bonusPoints = bonusPoints;
    }

    /** 入库的稳定档位编号（从 1 起）。 */
    public int tier() {
        return tier;
    }

    /** 达成本档所需的校内累计成功邀请人数。 */
    public int threshold() {
        return threshold;
    }

    /** 本档一次性额外积分。 */
    public int bonusPoints() {
        return bonusPoints;
    }

    /** 所有"人数已经够了"的档，按档位升序。空集 = 一个人还没邀请到。 */
    public static List<InviteTier> achievedBy(long invitedCount) {
        if (invitedCount < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("邀请人数不得为负: " + invitedCount);
        }
        return ASCENDING.stream().filter(row -> invitedCount >= row.threshold).toList();
    }

    /** 下一个还没达成的档；全部达成返回 null（前端据此显示"已达成全部档位"）。 */
    public static InviteTier next(long invitedCount) {
        return ASCENDING.stream().filter(row -> invitedCount < row.threshold).findFirst().orElse(null);
    }
}

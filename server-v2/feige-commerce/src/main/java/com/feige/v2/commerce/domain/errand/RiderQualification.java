package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.time.LocalTime;

import com.feige.v2.kernel.id.PublicId;

/**
 * 骑手档案的<b>平台半区</b>：资质等级、服务校园、可服务时段、审批与停用事实。
 *
 * <p>这些事实只能由平台侧管理动作写入。之所以单独成一个记录而不是和自助字段挤在一条记录里：
 * V1 的越权面就是"骑手自助更新接口把 qualification_level 一起收下来写回"——
 * 一旦两半区共用一个可写字段集合，任何新增的自助入口都会顺手把它带上，
 * 而 reviewer 看不出少了哪一行守卫。拆成两个类型后，自助写路径的入参类型里<b>没有</b>这些字段可传。
 *
 * <p>本记录在 V2 只读（{@code RiderProfileRepository} 不提供写它的方法）。
 */
public record RiderQualification(
        Level level,
        String allowedZone,
        LocalTime activeFrom,
        LocalTime activeTo,
        Instant approvedAt,
        PublicId approvedBy,
        Instant suspendedUntil,
        Instant deniedAt,
        PublicId deniedBy,
        String deniedReason) {

    /** 生产 / 测试用例的便捷构造：不含驳回事实（历史调用点沿用）。 */
    public RiderQualification(Level level, String allowedZone, LocalTime activeFrom, LocalTime activeTo,
                             Instant approvedAt, PublicId approvedBy, Instant suspendedUntil) {
        this(level, allowedZone, activeFrom, activeTo, approvedAt, approvedBy, suspendedUntil, null, null, null);
    }

    public RiderQualification {
        level = level == null ? Level.BASIC : level;
    }

    /** 审批事实：{@code approved_at} 非空才算通过——V1/V2 都用它做"待审"的唯一判据，没有独立状态列。 */
    public boolean approved() {
        return approvedAt != null;
    }

    /** 停用是有截止时刻的临时事实，因此必须按"判定的那一刻"来问，而不是存一个布尔位。 */
    public boolean suspendedAt(Instant at) {
        return suspendedUntil != null && at != null && at.isBefore(suspendedUntil);
    }

    /** 驳回事实：{@code denied_at} 非空即"当前被平台驳回"（与 approved_at 互斥——驳回只对未审批档案）。 */
    public boolean denied() {
        return deniedAt != null;
    }

    /** 资质等级（列 {@code qualification_level} 的取值集合）。 */
    public enum Level {
        BASIC, VERIFIED, PRO;

        /** 与 {@code RiderEligibility.Request#requiredTier} 同尺度的整数档位。 */
        public int tier() {
            return switch (this) {
                case BASIC -> 1;
                case VERIFIED -> 2;
                case PRO -> 3;
            };
        }
    }
}
